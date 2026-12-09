package com.yekdb.query.optimizer;

import com.yekdb.query.statement.JoinClause;

import java.util.Objects;
import java.util.Optional;

/** One executable step in a left-deep multi-JOIN plan. */
public record JoinPlanStep(
        int originalIndex,
        JoinClause joinClause,
        JoinAlgorithm algorithm,
        long estimatedLeftRows,
        long estimatedRightRows,
        long estimatedOutputRows,
        double estimatedCost,
        String indexName,
        String fallbackReason
) {
    public JoinPlanStep {
        if (originalIndex < 0 || estimatedLeftRows < 0 || estimatedRightRows < 0
                || estimatedOutputRows < 0 || !Double.isFinite(estimatedCost)
                || estimatedCost < 0.0) {
            throw new IllegalArgumentException("Invalid JOIN plan estimates.");
        }
        Objects.requireNonNull(joinClause, "JOIN clause cannot be null.");
        Objects.requireNonNull(algorithm, "JOIN algorithm cannot be null.");
        indexName = normalize(indexName);
        fallbackReason = normalize(fallbackReason);
        if (algorithm == JoinAlgorithm.INDEX_NESTED_LOOP && indexName == null) {
            throw new IllegalArgumentException("Index nested-loop requires an index name.");
        }
    }

    public Optional<String> selectedIndexName() {
        return Optional.ofNullable(indexName);
    }

    public Optional<String> safeFallbackReason() {
        return Optional.ofNullable(fallbackReason);
    }

    private static String normalize(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
