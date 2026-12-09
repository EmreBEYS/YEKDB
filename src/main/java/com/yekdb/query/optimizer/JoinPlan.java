package com.yekdb.query.optimizer;

import java.util.List;
import java.util.Objects;

/** Costed physical plan for all JOIN clauses in a SELECT. */
public record JoinPlan(
        List<JoinPlanStep> steps,
        boolean orderChanged,
        boolean usedStatistics,
        double estimatedCost,
        long estimatedRows
) {
    public JoinPlan {
        steps = List.copyOf(Objects.requireNonNull(steps, "JOIN steps cannot be null."));
        if (steps.isEmpty()) {
            throw new IllegalArgumentException("JOIN plan must contain at least one step.");
        }
        if (!Double.isFinite(estimatedCost) || estimatedCost < 0.0 || estimatedRows < 0) {
            throw new IllegalArgumentException("Invalid JOIN plan totals.");
        }
    }
}
