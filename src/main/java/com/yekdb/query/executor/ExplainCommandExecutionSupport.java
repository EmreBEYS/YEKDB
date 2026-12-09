package com.yekdb.query.executor;

import com.yekdb.index.Index;
import com.yekdb.query.command.ExplainCommand;
import com.yekdb.query.datasource.QueryDataSource;
import com.yekdb.query.optimizer.OptimizationContext;
import com.yekdb.query.optimizer.OptimizedQuery;
import com.yekdb.query.optimizer.QueryOptimizer;
import com.yekdb.query.optimizer.CostBasedJoinPlanner;
import com.yekdb.query.optimizer.JoinPlan;
import com.yekdb.query.optimizer.JoinPlanStep;
import com.yekdb.storage.record.Row;
import com.yekdb.storage.table.Column;
import com.yekdb.storage.table.DataType;
import com.yekdb.storage.table.Table;
import com.yekdb.statistics.TableStatistics;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Objects;

/**
 * EXPLAIN SELECT komutlari icin optimizer plan satirlarini uretir.
 */
final class ExplainCommandExecutionSupport {

    private final QueryOptimizer queryOptimizer;

    ExplainCommandExecutionSupport() {
        this(
                new QueryOptimizer()
        );
    }

    ExplainCommandExecutionSupport(
            QueryOptimizer queryOptimizer
    ) {

        this.queryOptimizer =
                Objects.requireNonNull(
                        queryOptimizer,
                        "QueryOptimizer cannot be null."
                );
    }

    ExecuteResult execute(
            ExplainCommand command,
            QueryDataSource dataSource,
            List<Index<?>> availableIndexes
    ) {
        return execute(command, dataSource, availableIndexes, null);
    }

    ExecuteResult execute(
            ExplainCommand command,
            QueryDataSource dataSource,
            Map<String, List<Index<?>>> indexesByTable,
            Map<String, TableStatistics> statisticsByTable
    ) {
        Objects.requireNonNull(command, "ExplainCommand cannot be null.");
        Objects.requireNonNull(dataSource, "QueryDataSource cannot be null.");
        if (!command.getSelectStatement().hasJoins()) {
            String tableName = command.getSelectStatement().getTableName();
            return execute(command, dataSource,
                    indexesByTable == null ? List.of()
                            : indexesByTable.getOrDefault(tableName, List.of()),
                    statisticsByTable == null ? null : statisticsByTable.get(tableName));
        }

        Map<String, Long> rowCounts = new LinkedHashMap<>();
        String baseName = command.getSelectStatement().getTableName();
        rowCounts.put(baseName, (long) requireRows(dataSource, baseName).size());
        command.getSelectStatement().getJoins().forEach(join ->
                rowCounts.put(join.getTableName(),
                        (long) requireRows(dataSource, join.getTableName()).size()));

        JoinPlan plan = new CostBasedJoinPlanner().plan(
                command.getSelectStatement().getTable(),
                command.getSelectStatement().getJoins(), rowCounts,
                statisticsByTable, indexesByTable);
        List<Row> rows = new ArrayList<>();
        rows.add(planRow("PLAN: MULTI_JOIN"));
        rows.add(planRow("PLANNER: COST_BASED_JOIN"));
        rows.add(planRow("JOIN_ORDER_CHANGED: " + plan.orderChanged()));
        rows.add(planRow("STATISTICS_USED: " + plan.usedStatistics()));
        rows.add(planRow("ESTIMATED_ROWS: " + plan.estimatedRows()));
        rows.add(planRow("ESTIMATED_COST: " + String.format(java.util.Locale.ROOT,
                "%.4f", plan.estimatedCost())));
        int ordinal = 1;
        for (JoinPlanStep step : plan.steps()) {
            rows.add(planRow("JOIN_STEP: " + ordinal++
                    + ", TABLE=" + step.joinClause().getTableName()
                    + ", TYPE=" + step.joinClause().getJoinType()
                    + ", ALGORITHM=" + step.algorithm()
                    + ", INDEX=" + step.selectedIndexName().orElse("NONE")
                    + ", LEFT_ROWS=" + step.estimatedLeftRows()
                    + ", RIGHT_ROWS=" + step.estimatedRightRows()
                    + ", ESTIMATED_ROWS=" + step.estimatedOutputRows()
                    + ", COST=" + String.format(java.util.Locale.ROOT,
                    "%.4f", step.estimatedCost())));
            step.safeFallbackReason().ifPresent(reason ->
                    rows.add(planRow("JOIN_FALLBACK: " + reason)));
        }
        return ExecuteResult.selectSuccess(
                "EXPLAIN JOIN query executed successfully.",
                List.of(new Column("plan_step", DataType.STRING)), rows);
    }

    ExecuteResult execute(
            ExplainCommand command,
            QueryDataSource dataSource,
            List<Index<?>> availableIndexes,
            TableStatistics tableStatistics
    ) {

        Objects.requireNonNull(
                command,
                "ExplainCommand cannot be null."
        );

        Objects.requireNonNull(
                dataSource,
                "QueryDataSource cannot be null."
        );

        List<Index<?>> indexes =
                availableIndexes == null
                        ? List.of()
                        : List.copyOf(
                                availableIndexes
                        );

        Table table =
                dataSource.getTable(
                        command.getSelectStatement()
                                .getTableName()
                );

        if (table == null) {
            throw new QueryExecutionException(
                    "QueryDataSource returned null table for EXPLAIN: "
                            + command.getSelectStatement()
                            .getTableName()
            );
        }

        OptimizedQuery optimizedQuery =
                queryOptimizer.optimizeQuery(
                        new OptimizationContext(
                                table,
                                command.getSelectStatement()
                                        .getWhereExpression(),
                                indexes,
                                tableStatistics
                        )
                );

        List<Row> rows =
                optimizedQuery.getExplainLines()
                        .stream()
                        .map(line ->
                                new Row(
                                        List.of(
                                                line
                                        )
                                )
                        )
                        .toList();

        return ExecuteResult.selectSuccess(
                "EXPLAIN query executed successfully.",
                List.of(
                        new Column(
                                "plan_step",
                                DataType.STRING
                        )
                ),
                rows
        );
    }

    ExecuteResult attachAnalysis(
            ExecuteResult planResult,
            ExecuteResult queryResult,
            long executionTimeNanos
    ) {

        Objects.requireNonNull(
                planResult,
                "Plan result cannot be null."
        );

        Objects.requireNonNull(
                queryResult,
                "Query result cannot be null."
        );

        if (executionTimeNanos < 0) {
            throw new IllegalArgumentException(
                    "Execution time cannot be negative."
            );
        }

        List<Row> rows =
                new ArrayList<>(
                        planResult.getRows()
                );

        rows.add(
                new Row(
                        List.of(
                                "ANALYZE: TRUE"
                        )
                )
        );

        Long estimatedRows = findLongPlanValue(planResult, "ESTIMATED_ROWS: ");
        if (estimatedRows != null) {
            rows.add(planRow("ESTIMATE_ERROR_ROWS: "
                    + Math.abs(estimatedRows - queryResult.getRowCount())));
        }
        String estimatedCost = findPlanValue(planResult, "ESTIMATED_COST: ");
        if (estimatedCost != null) {
            rows.add(planRow("COST_TIME_COMPARISON: ESTIMATED_COST=" + estimatedCost
                    + ", ACTUAL_TIME_NANOS=" + executionTimeNanos));
        }

        rows.add(
                new Row(
                        List.of(
                                "ACTUAL_ROWS: "
                                        + queryResult.getRowCount()
                        )
                )
        );

        rows.add(
                new Row(
                        List.of(
                                "EXECUTION_TIME_NANOS: "
                                        + executionTimeNanos
                        )
                )
        );

        return ExecuteResult.selectSuccess(
                "EXPLAIN ANALYZE query executed successfully.",
                planResult.getColumns(),
                rows
        );
    }

    private List<Row> requireRows(QueryDataSource dataSource, String tableName) {
        List<Row> rows = dataSource.getRows(tableName);
        if (rows == null) {
            throw new QueryExecutionException(
                    "QueryDataSource returned null rows for EXPLAIN JOIN table: " + tableName);
        }
        return rows;
    }

    private Row planRow(String value) {
        return new Row(List.of(value));
    }

    private Long findLongPlanValue(ExecuteResult result, String prefix) {
        String value = findPlanValue(result, prefix);
        if (value == null) return null;
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private String findPlanValue(ExecuteResult result, String prefix) {
        for (Row row : result.getRows()) {
            if (row.getValues().isEmpty()) continue;
            String value = String.valueOf(row.getValue(0));
            if (value.startsWith(prefix)) return value.substring(prefix.length()).trim();
        }
        return null;
    }
}
