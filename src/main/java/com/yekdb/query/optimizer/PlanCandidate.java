package com.yekdb.query.optimizer;

/** One costed access-path alternative considered by the planner. */
public record PlanCandidate(
        QueryPlanType planType,
        String indexName,
        long estimatedRows,
        double selectivity,
        double estimatedCost,
        boolean selected
) {
    public PlanCandidate {
        if (planType == null) {
            throw new IllegalArgumentException("Plan type cannot be null.");
        }
        if (estimatedRows < 0
                || !Double.isFinite(selectivity)
                || selectivity < 0.0 || selectivity > 1.0
                || !Double.isFinite(estimatedCost)
                || estimatedCost < 0.0) {
            throw new IllegalArgumentException("Invalid plan candidate estimate.");
        }
        indexName = indexName == null || indexName.isBlank()
                ? null : indexName.trim();
    }
}
