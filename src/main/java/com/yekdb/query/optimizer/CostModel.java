package com.yekdb.query.optimizer;

import com.yekdb.query.expression.BetweenExpression;
import com.yekdb.query.expression.BooleanConstantExpression;
import com.yekdb.query.expression.ColumnExpression;
import com.yekdb.query.expression.ComparisonExpression;
import com.yekdb.query.expression.ComparisonOperator;
import com.yekdb.query.expression.Expression;
import com.yekdb.query.expression.LogicalExpression;
import com.yekdb.query.expression.LogicalOperator;
import com.yekdb.statistics.ColumnStatistics;
import com.yekdb.statistics.TableStatistics;

import java.util.Locale;

/** Small, deterministic access-path cost model backed by ANALYZE snapshots. */
public final class CostModel {
    static final double SEQUENTIAL_ROW_COST = 1.0;
    static final double PREDICATE_CPU_COST = 0.01;
    static final double RANDOM_ROW_COST = 4.0;
    static final double INDEX_LEVEL_COST = 2.0;

    public double estimateSelectivity(Expression expression, TableStatistics statistics) {
        if (expression == null) {
            return 1.0;
        }
        if (expression instanceof BooleanConstantExpression constant) {
            return constant.value() ? 1.0 : 0.0;
        }
        if (expression instanceof LogicalExpression logical) {
            double left = estimateSelectivity(logical.leftExpression(), statistics);
            double right = estimateSelectivity(logical.rightExpression(), statistics);
            return logical.operator() == LogicalOperator.AND
                    ? clamp(left * right)
                    : clamp(left + right - left * right);
        }
        if (expression instanceof ComparisonExpression comparison
                && comparison.isColumnToValueComparison()) {
            ColumnStatistics column = findColumn(
                    comparison.getLeftColumnExpression().getColumnName(), statistics);
            if (column == null) {
                return defaultSelectivity(comparison.operator());
            }
            double nonNull = 1.0 - column.nullFraction();
            if (comparison.operator() == ComparisonOperator.EQUALS) {
                return column.distinctCount() == 0 ? 0.0
                        : clamp(nonNull / column.distinctCount());
            }
            if (comparison.operator() == ComparisonOperator.NOT_EQUALS) {
                return clamp(nonNull - (column.distinctCount() == 0
                        ? 0.0 : nonNull / column.distinctCount()));
            }
            return clamp(nonNull * estimateRangeFraction(
                    comparison.expectedValue(), column,
                    comparison.operator() == ComparisonOperator.LESS_THAN
                            || comparison.operator() == ComparisonOperator.LESS_THAN_OR_EQUALS));
        }
        if (expression instanceof BetweenExpression between && !between.isNegated()) {
            ColumnStatistics column = findColumn(
                    ColumnExpression.parse(between.getColumnName()).getColumnName(), statistics);
            if (column == null) {
                return 0.25;
            }
            double lower = estimateRangeFraction(between.getLowerBound(), column, false);
            double upper = estimateRangeFraction(between.getUpperBound(), column, true);
            return clamp((1.0 - column.nullFraction()) * Math.max(0.0, upper - (1.0 - lower)));
        }
        return 0.25;
    }

    public long estimateRows(Expression expression, TableStatistics statistics) {
        if (statistics.rowCount() == 0) {
            return 0;
        }
        double selectivity = estimateSelectivity(expression, statistics);
        if (selectivity == 0.0) {
            return 0;
        }
        return Math.min(statistics.rowCount(), Math.max(1L,
                Math.round(statistics.rowCount() * selectivity)));
    }

    public double fullScanCost(Expression expression, TableStatistics statistics) {
        return statistics.rowCount() * (SEQUENTIAL_ROW_COST
                + (expression == null ? 0.0 : PREDICATE_CPU_COST));
    }

    public double indexScanCost(Expression accessPredicate, Expression fullPredicate,
                                TableStatistics statistics) {
        long accessRows = estimateRows(accessPredicate, statistics);
        long outputRows = estimateRows(fullPredicate, statistics);
        double levels = Math.max(1.0, Math.ceil(log2(Math.max(2L, statistics.rowCount()))));
        return levels * INDEX_LEVEL_COST
                + accessRows * RANDOM_ROW_COST
                + outputRows * PREDICATE_CPU_COST;
    }

    private ColumnStatistics findColumn(String columnName, TableStatistics statistics) {
        String normalized = columnName.toLowerCase(Locale.ROOT);
        return statistics.columns().stream()
                .filter(value -> value.columnName().toLowerCase(Locale.ROOT).equals(normalized))
                .findFirst().orElse(null);
    }

    private double defaultSelectivity(ComparisonOperator operator) {
        return switch (operator) {
            case EQUALS -> 0.10;
            case NOT_EQUALS -> 0.90;
            default -> 0.33;
        };
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private double estimateRangeFraction(Object value, ColumnStatistics column, boolean lowerSide) {
        if (!(value instanceof Comparable comparable)
                || !(column.minimum() instanceof Comparable minimum)
                || !(column.maximum() instanceof Comparable maximum)) {
            return 0.33;
        }
        try {
            if (comparable.compareTo(minimum) <= 0) {
                return lowerSide ? 0.0 : 1.0;
            }
            if (comparable.compareTo(maximum) >= 0) {
                return lowerSide ? 1.0 : 0.0;
            }
            if (value instanceof Number number
                    && column.minimum() instanceof Number min
                    && column.maximum() instanceof Number max
                    && max.doubleValue() > min.doubleValue()) {
                double position = (number.doubleValue() - min.doubleValue())
                        / (max.doubleValue() - min.doubleValue());
                return lowerSide ? position : 1.0 - position;
            }
            return 0.5;
        } catch (ClassCastException exception) {
            return 0.33;
        }
    }

    private double log2(long value) {
        return Math.log(value) / Math.log(2.0);
    }

    private double clamp(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }
}
