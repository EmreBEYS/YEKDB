package com.yekdb.query.optimizer;

import com.yekdb.index.Index;
import com.yekdb.index.IndexManager;
import com.yekdb.index.IndexType;
import com.yekdb.query.expression.ComparisonExpression;
import com.yekdb.query.expression.ComparisonOperator;
import com.yekdb.statistics.ColumnStatistics;
import com.yekdb.statistics.TableStatistics;
import com.yekdb.storage.table.Column;
import com.yekdb.storage.table.DataType;
import com.yekdb.storage.table.Table;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CostBasedQueryOptimizerTest {
    private final Table table = new Table("events", List.of(
            new Column("category", DataType.STRING)));
    private final Index<?> index = new IndexManager().createIndex(
            "idx_events_category", "analytics", "events", "category",
            IndexType.NON_UNIQUE);
    private final ComparisonExpression predicate = new ComparisonExpression(
            "category", ComparisonOperator.EQUALS, "rare");

    @Test
    void shouldChooseIndexForSelectivePredicate() {
        OptimizedQuery result = optimize(statistics(10_000, 10_000));

        assertEquals(QueryPlanType.INDEX_SCAN, result.getQueryPlan().getPlanType());
        assertEquals(PlannerMode.COST_BASED, result.getQueryPlan().getPlannerMode());
        assertEquals(1L, result.getQueryPlan().getEstimatedRows().orElseThrow());
        assertEquals(2, result.getQueryPlan().getCandidates().size());
        assertTrue(result.getQueryPlan().getCandidates().stream()
                .anyMatch(candidate -> candidate.selected()
                        && candidate.planType() == QueryPlanType.INDEX_SCAN));
    }

    @Test
    void shouldChooseFullScanWhenIndexWouldReadHalfTheTable() {
        OptimizedQuery result = optimize(statistics(10_000, 2));

        assertEquals(QueryPlanType.FULL_TABLE_SCAN, result.getQueryPlan().getPlanType());
        assertTrue(result.getQueryPlan().getEstimatedCost().orElseThrow()
                < result.getQueryPlan().getCandidates().stream()
                .filter(candidate -> candidate.planType() == QueryPlanType.INDEX_SCAN)
                .findFirst().orElseThrow().estimatedCost());
    }

    @Test
    void shouldFallBackToV1WhenStatisticsAreMissing() {
        OptimizedQuery result = new QueryOptimizer().optimizeQuery(
                new OptimizationContext(table, predicate, List.of(index)));

        assertEquals(PlannerMode.RULE_BASED_V1, result.getQueryPlan().getPlannerMode());
        assertTrue(result.getQueryPlan().getFallbackReason().isPresent());
        assertFalse(result.getQueryPlan().getEstimatedCost().isPresent());
    }

    @Test
    void explainShouldShowCostsAndAllCandidates() {
        List<String> lines = optimize(statistics(10_000, 10_000)).getExplainLines();

        assertTrue(lines.contains("PLANNER: COST_BASED"));
        assertTrue(lines.stream().anyMatch(line -> line.startsWith("ESTIMATED_COST: ")));
        assertEquals(2, lines.stream().filter(line -> line.startsWith("CANDIDATE: ")).count());
    }

    private OptimizedQuery optimize(TableStatistics statistics) {
        return new QueryOptimizer().optimizeQuery(
                new OptimizationContext(table, predicate, List.of(index), statistics));
    }

    private TableStatistics statistics(long rows, long distinct) {
        return new TableStatistics("events", rows, Instant.parse("2026-12-08T00:00:00Z"),
                List.of(new ColumnStatistics("category", DataType.STRING, 0, 0.0,
                        distinct, "a", "z", List.of())),
                List.of());
    }
}
