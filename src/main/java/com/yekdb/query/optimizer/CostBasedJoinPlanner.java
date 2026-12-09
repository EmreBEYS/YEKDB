package com.yekdb.query.optimizer;

import com.yekdb.index.Index;
import com.yekdb.query.expression.ColumnExpression;
import com.yekdb.query.expression.ComparisonExpression;
import com.yekdb.query.expression.ComparisonOperator;
import com.yekdb.query.statement.JoinClause;
import com.yekdb.query.statement.JoinType;
import com.yekdb.query.statement.TableReference;
import com.yekdb.statistics.ColumnStatistics;
import com.yekdb.statistics.TableStatistics;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Left-deep cost-based JOIN planner. Equality JOINs compare nested-loop,
 * index nested-loop and hash JOIN costs. Unsupported or unsafe shapes retain
 * SQL order and use the existing nested-loop implementation.
 */
public final class CostBasedJoinPlanner {
    private static final double COMPARISON_CPU_COST = 0.01;
    private static final double HASH_BUILD_COST = 1.0;
    private static final double HASH_PROBE_COST = 0.25;
    private static final double INDEX_PROBE_COST = 2.0;

    public JoinPlan plan(
            TableReference baseTable,
            List<JoinClause> joins,
            Map<String, Long> actualRowCounts,
            Map<String, TableStatistics> statistics,
            Map<String, List<Index<?>>> indexes
    ) {
        Objects.requireNonNull(baseTable, "Base table cannot be null.");
        Objects.requireNonNull(joins, "JOIN list cannot be null.");
        Objects.requireNonNull(actualRowCounts, "Row counts cannot be null.");
        statistics = statistics == null ? Map.of() : statistics;
        indexes = indexes == null ? Map.of() : indexes;
        if (joins.isEmpty()) {
            throw new IllegalArgumentException("JOIN list cannot be empty.");
        }

        Map<String, TableStatistics> normalizedStatistics = normalizeStatistics(statistics);
        Map<String, List<Index<?>>> normalizedIndexes = normalizeIndexes(indexes);
        List<Integer> order = chooseOrder(baseTable, joins, actualRowCounts,
                normalizedStatistics);
        boolean orderChanged = false;
        for (int position = 0; position < order.size(); position++) {
            orderChanged |= order.get(position) != position;
        }

        long leftRows = rowCount(baseTable.getTableName(), actualRowCounts,
                normalizedStatistics);
        boolean usedStatistics = normalizedStatistics.containsKey(normalize(baseTable.getTableName()));
        double totalCost = 0.0;
        List<JoinPlanStep> steps = new ArrayList<>();

        for (int originalIndex : order) {
            JoinClause join = joins.get(originalIndex);
            String rightName = normalize(join.getTableName());
            long rightRows = rowCount(join.getTableName(), actualRowCounts, normalizedStatistics);
            usedStatistics |= normalizedStatistics.containsKey(rightName);

            AlgorithmChoice choice = chooseAlgorithm(join, leftRows, rightRows,
                    normalizedStatistics.get(rightName), normalizedIndexes.getOrDefault(rightName, List.of()));
            long outputRows = estimateOutputRows(join, leftRows, rightRows,
                    normalizedStatistics.get(rightName));
            steps.add(new JoinPlanStep(originalIndex, join, choice.algorithm(), leftRows,
                    rightRows, outputRows, choice.cost(), choice.indexName(), choice.fallbackReason()));
            totalCost += choice.cost();
            leftRows = outputRows;
        }

        return new JoinPlan(steps, orderChanged, usedStatistics, totalCost, leftRows);
    }

    private List<Integer> chooseOrder(TableReference baseTable, List<JoinClause> joins,
                                      Map<String, Long> actualRowCounts,
                                      Map<String, TableStatistics> statistics) {
        List<Integer> original = new ArrayList<>();
        for (int index = 0; index < joins.size(); index++) {
            original.add(index);
        }
        if (joins.size() < 2 || joins.stream().anyMatch(value -> value.getJoinType() != JoinType.INNER)
                || joins.stream().anyMatch(value -> !isIndependentBaseJoin(baseTable, value))) {
            return original;
        }
        return original.stream()
                .sorted(Comparator.comparingLong(index -> rowCount(
                        joins.get(index).getTableName(), actualRowCounts, statistics)))
                .toList();
    }

    private boolean isIndependentBaseJoin(TableReference baseTable, JoinClause join) {
        if (!(join.getCondition() instanceof ComparisonExpression comparison)
                || !comparison.isColumnToColumnComparison()) {
            return false;
        }
        String leftQualifier = normalize(comparison.getLeftColumnExpression().getQualifier());
        String rightQualifier = normalize(comparison.getRightColumnExpression().getQualifier());
        return (isBaseQualifier(baseTable, leftQualifier) && isRightQualifier(join, rightQualifier))
                || (isBaseQualifier(baseTable, rightQualifier) && isRightQualifier(join, leftQualifier));
    }

    private AlgorithmChoice chooseAlgorithm(JoinClause join, long leftRows, long rightRows,
                                            TableStatistics rightStatistics,
                                            List<Index<?>> rightIndexes) {
        double nestedCost = Math.max(1L, leftRows) * Math.max(1L, rightRows) * COMPARISON_CPU_COST;
        if (!(join.getCondition() instanceof ComparisonExpression comparison)
                || !comparison.isColumnToColumnComparison()
                || comparison.operator() != ComparisonOperator.EQUALS) {
            return new AlgorithmChoice(JoinAlgorithm.NESTED_LOOP, nestedCost, null,
                    "Only equality column JOINs support hash or index nested-loop execution.");
        }

        ColumnExpression rightColumn = rightColumn(join, comparison);
        if (rightColumn == null) {
            return new AlgorithmChoice(JoinAlgorithm.NESTED_LOOP, nestedCost, null,
                    "JOIN key orientation could not be resolved safely.");
        }

        Index<?> eligibleIndex = rightIndexes.stream()
                .filter(Objects::nonNull)
                .filter(index -> index.getMetadata().belongsToColumn(rightColumn.getColumnName()))
                .findFirst().orElse(null);
        double hashCost = rightRows * HASH_BUILD_COST + leftRows * HASH_PROBE_COST;
        double indexCost = eligibleIndex == null ? Double.POSITIVE_INFINITY
                : leftRows * (INDEX_PROBE_COST + expectedMatches(rightRows, rightStatistics,
                rightColumn.getColumnName()));

        if (indexCost <= hashCost && indexCost <= nestedCost) {
            return new AlgorithmChoice(JoinAlgorithm.INDEX_NESTED_LOOP, indexCost,
                    eligibleIndex.getMetadata().getIndexName(), null);
        }
        if (hashCost <= nestedCost) {
            return new AlgorithmChoice(JoinAlgorithm.HASH_JOIN, hashCost, null, null);
        }
        return new AlgorithmChoice(JoinAlgorithm.NESTED_LOOP, nestedCost, null, null);
    }

    private long estimateOutputRows(JoinClause join, long leftRows, long rightRows,
                                    TableStatistics rightStatistics) {
        long matches;
        if (join.getCondition() instanceof ComparisonExpression comparison
                && comparison.operator() == ComparisonOperator.EQUALS) {
            ColumnExpression column = rightColumn(join, comparison);
            double perProbe = column == null ? Math.max(1.0, rightRows * 0.1)
                    : expectedMatches(rightRows, rightStatistics, column.getColumnName());
            matches = Math.round(leftRows * perProbe);
        } else {
            matches = Math.round(leftRows * rightRows * 0.25);
        }
        return switch (join.getJoinType()) {
            case INNER -> Math.max(0L, matches);
            case LEFT -> Math.max(leftRows, matches);
            case RIGHT -> Math.max(rightRows, matches);
            case FULL -> Math.max(Math.max(leftRows, rightRows), matches);
        };
    }

    private double expectedMatches(long rightRows, TableStatistics statistics, String columnName) {
        if (rightRows == 0) {
            return 0.0;
        }
        if (statistics != null) {
            ColumnStatistics column = statistics.columns().stream()
                    .filter(value -> value.columnName().equalsIgnoreCase(columnName))
                    .findFirst().orElse(null);
            if (column != null && column.distinctCount() > 0) {
                return Math.max(1.0, rightRows * (1.0 - column.nullFraction()) / column.distinctCount());
            }
        }
        return Math.max(1.0, rightRows * 0.1);
    }

    private ColumnExpression rightColumn(JoinClause join, ComparisonExpression comparison) {
        ColumnExpression left = comparison.getLeftColumnExpression();
        ColumnExpression right = comparison.getRightColumnExpression();
        if (isRightQualifier(join, normalize(left.getQualifier()))) {
            return left;
        }
        return isRightQualifier(join, normalize(right.getQualifier())) ? right : null;
    }

    private boolean isRightQualifier(JoinClause join, String qualifier) {
        return normalize(join.getTableName()).equals(qualifier)
                || (join.getAlias() != null
                && normalize(join.getAlias()).equals(qualifier));
    }

    private boolean isBaseQualifier(TableReference table, String qualifier) {
        return normalize(table.getTableName()).equals(qualifier)
                || (table.hasAlias() && normalize(table.getAlias()).equals(qualifier));
    }

    private long rowCount(String tableName, Map<String, Long> actual,
                          Map<String, TableStatistics> statistics) {
        String key = normalize(tableName);
        TableStatistics snapshot = statistics.get(key);
        if (snapshot != null) {
            return snapshot.rowCount();
        }
        Long value = actual.get(key);
        if (value == null) {
            value = actual.entrySet().stream()
                    .filter(entry -> normalize(entry.getKey()).equals(key))
                    .map(Map.Entry::getValue).findFirst().orElse(0L);
        }
        return Math.max(0L, value);
    }

    private Map<String, TableStatistics> normalizeStatistics(Map<String, TableStatistics> source) {
        Map<String, TableStatistics> result = new HashMap<>();
        source.forEach((key, value) -> {
            if (key != null && value != null) result.put(normalize(key), value);
        });
        return result;
    }

    private Map<String, List<Index<?>>> normalizeIndexes(Map<String, List<Index<?>>> source) {
        Map<String, List<Index<?>>> result = new LinkedHashMap<>();
        source.forEach((key, value) -> {
            if (key != null && value != null) result.put(normalize(key), List.copyOf(value));
        });
        return result;
    }

    private String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private record AlgorithmChoice(JoinAlgorithm algorithm, double cost,
                                   String indexName, String fallbackReason) {
    }
}
