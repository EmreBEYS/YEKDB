package com.yekdb.query.optimizer;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.Locale;

/**
 * Optimizer kararini insan tarafindan okunabilir plan satirlarina donusturur.
 */
public final class QueryPlanExplainer {

    private QueryPlanExplainer() {
    }

    public static List<String> formatLines(
            OptimizedQuery optimizedQuery
    ) {

        Objects.requireNonNull(
                optimizedQuery,
                "OptimizedQuery cannot be null."
        );

        QueryPlan queryPlan =
                optimizedQuery.getQueryPlan();

        List<String> lines =
                new ArrayList<>();

        lines.add(
                "PLAN: "
                        + queryPlan.getPlanType()
        );

        lines.add(
                "INDEX: "
                        + queryPlan.getIndexName()
                        .orElse(
                                "NONE"
                        )
        );

        lines.add("PLANNER: " + queryPlan.getPlannerMode());

        queryPlan.getEstimatedRows().ifPresent(value ->
                lines.add("ESTIMATED_ROWS: " + value));
        queryPlan.getSelectivity().ifPresent(value ->
                lines.add("ESTIMATED_SELECTIVITY: " + formatNumber(value)));
        queryPlan.getEstimatedCost().ifPresent(value ->
                lines.add("ESTIMATED_COST: " + formatNumber(value)));
        queryPlan.getFallbackReason().ifPresent(value ->
                lines.add("FALLBACK_REASON: " + value));

        for (PlanCandidate candidate : queryPlan.getCandidates()) {
            lines.add("CANDIDATE: " + candidate.planType()
                    + ", INDEX=" + (candidate.indexName() == null ? "NONE" : candidate.indexName())
                    + ", ROWS=" + candidate.estimatedRows()
                    + ", SELECTIVITY=" + formatNumber(candidate.selectivity())
                    + ", COST=" + formatNumber(candidate.estimatedCost())
                    + ", SELECTED=" + candidate.selected());
        }

        lines.add(
                "ORIGINAL_WHERE: "
                        + formatExpression(
                                optimizedQuery.getOriginalWhereExpression()
                        )
        );

        lines.add(
                "OPTIMIZED_WHERE: "
                        + formatExpression(
                                optimizedQuery.getOptimizedWhereExpression()
                        )
        );

        lines.add(
                "ACCESS_PREDICATE: "
                        + optimizedQuery.getAccessPredicate()
                        .map(Object::toString)
                        .orElse(
                                "NONE"
                        )
        );

        lines.add(
                "RESIDUAL_PREDICATE: "
                        + optimizedQuery.getResidualPredicate()
                        .map(Object::toString)
                        .orElse(
                                "NONE"
                        )
        );

        lines.add(
                "RULES: "
                        + formatRules(
                                optimizedQuery
                        )
        );

        for (String explanation
                : optimizedQuery.getExplanations()) {

            lines.add(
                    "DETAIL: "
                            + explanation
            );
        }

        return List.copyOf(
                lines
        );
    }

    private static String formatNumber(double value) {
        return String.format(Locale.ROOT, "%.4f", value);
    }

    public static String format(
            OptimizedQuery optimizedQuery
    ) {

        return String.join(
                System.lineSeparator(),
                formatLines(
                        optimizedQuery
                )
        );
    }

    private static String formatRules(
            OptimizedQuery optimizedQuery
    ) {

        if (optimizedQuery.getAppliedRules()
                .isEmpty()) {

            return "NONE";
        }

        return optimizedQuery.getAppliedRules()
                .stream()
                .map(Enum::name)
                .sorted()
                .collect(
                        Collectors.joining(
                                ", "
                        )
                );
    }

    private static String formatExpression(
            Object expression
    ) {

        if (expression == null) {
            return "NONE";
        }

        return expression.toString();
    }
}
