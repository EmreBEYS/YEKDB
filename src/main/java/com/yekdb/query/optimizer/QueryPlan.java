package com.yekdb.query.optimizer;

import com.yekdb.query.expression.Expression;

import java.util.Objects;
import java.util.Optional;
import java.util.List;

/**
 * QueryOptimizer tarafından oluşturulan sorgu yürütme planıdır.
 */
public final class QueryPlan {

    private final QueryPlanType planType;
    private final Expression whereExpression;
    private final String indexName;
    private final String explanation;
    private final PlannerMode plannerMode;
    private final long estimatedRows;
    private final double estimatedCost;
    private final double selectivity;
    private final List<PlanCandidate> candidates;
    private final String fallbackReason;

    public QueryPlan(
            QueryPlanType planType,
            Expression whereExpression,
            String indexName,
            String explanation
    ) {
        this(planType, whereExpression, indexName, explanation,
                PlannerMode.RULE_BASED_V1, -1L, Double.NaN, Double.NaN,
                List.of(), null);
    }

    public QueryPlan(
            QueryPlanType planType,
            Expression whereExpression,
            String indexName,
            String explanation,
            PlannerMode plannerMode,
            long estimatedRows,
            double estimatedCost,
            double selectivity,
            List<PlanCandidate> candidates,
            String fallbackReason
    ) {
        this.planType = Objects.requireNonNull(
                planType,
                "Plan türü null olamaz."
        );

        this.whereExpression = whereExpression;
        this.indexName = normalizeNullable(indexName);

        if (explanation == null || explanation.isBlank()) {
            throw new IllegalArgumentException(
                    "Plan açıklaması boş olamaz."
            );
        }

        this.explanation = explanation.trim();
        this.plannerMode = Objects.requireNonNull(plannerMode, "Planner mode cannot be null.");
        this.estimatedRows = estimatedRows;
        this.estimatedCost = estimatedCost;
        this.selectivity = selectivity;
        this.candidates = List.copyOf(Objects.requireNonNull(candidates,
                "Plan candidates cannot be null."));
        this.fallbackReason = normalizeNullable(fallbackReason);

        if (plannerMode == PlannerMode.COST_BASED
                && (estimatedRows < 0 || !Double.isFinite(estimatedCost)
                || estimatedCost < 0.0 || !Double.isFinite(selectivity)
                || selectivity < 0.0 || selectivity > 1.0)) {
            throw new IllegalArgumentException("Cost-based plan estimates are invalid.");
        }

        if (planType == QueryPlanType.INDEX_SCAN
                && this.indexName == null) {
            throw new IllegalArgumentException(
                    "INDEX_SCAN planı için index adı gereklidir."
            );
        }
    }

    private static String normalizeNullable(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }

        return value.trim();
    }

    public QueryPlanType getPlanType() {
        return planType;
    }

    public Expression getWhereExpression() {
        return whereExpression;
    }

    public Optional<String> getIndexName() {
        return Optional.ofNullable(indexName);
    }

    public String getExplanation() {
        return explanation;
    }

    public PlannerMode getPlannerMode() {
        return plannerMode;
    }

    public Optional<Long> getEstimatedRows() {
        return estimatedRows < 0 ? Optional.empty() : Optional.of(estimatedRows);
    }

    public Optional<Double> getEstimatedCost() {
        return Double.isFinite(estimatedCost) ? Optional.of(estimatedCost) : Optional.empty();
    }

    public Optional<Double> getSelectivity() {
        return Double.isFinite(selectivity) ? Optional.of(selectivity) : Optional.empty();
    }

    public List<PlanCandidate> getCandidates() {
        return candidates;
    }

    public Optional<String> getFallbackReason() {
        return Optional.ofNullable(fallbackReason);
    }

    public boolean usesIndex() {
        return planType == QueryPlanType.INDEX_SCAN;
    }

    @Override
    public String toString() {
        return "QueryPlan{" +
                "planType=" + planType +
                ", indexName='" + indexName + '\'' +
                ", explanation='" + explanation + '\'' +
                '}';
    }
}
