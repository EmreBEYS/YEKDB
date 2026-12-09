package com.yekdb.query.optimizer;

import com.yekdb.index.Index;
import com.yekdb.index.IndexMetadata;
import com.yekdb.index.IndexType;
import com.yekdb.query.expression.ColumnExpression;
import com.yekdb.query.expression.ComparisonExpression;
import com.yekdb.query.expression.ComparisonOperator;
import com.yekdb.query.statement.JoinClause;
import com.yekdb.query.statement.JoinType;
import com.yekdb.query.statement.TableReference;
import com.yekdb.statistics.ColumnStatistics;
import com.yekdb.statistics.TableStatistics;
import com.yekdb.storage.table.DataType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CostBasedJoinPlannerTest {
    private final CostBasedJoinPlanner planner = new CostBasedJoinPlanner();

    @Test
    void choosesIndexNestedLoopOnlyForEligibleRightIndex() {
        JoinClause join = equalityJoin(JoinType.INNER, "orders", "o", "u.id", "o.user_id");
        Index<Integer> index = new Index<>(new IndexMetadata(
                1, "idx_orders_user", "db", "orders", "user_id", IndexType.NON_UNIQUE));
        TableStatistics orders = statistics("orders", 100_000, "user_id", 100_000);

        JoinPlan plan = planner.plan(new TableReference("users", "u"), List.of(join),
                Map.of("users", 1L, "orders", 100_000L),
                Map.of("orders", orders), Map.of("orders", List.of(index)));

        assertEquals(JoinAlgorithm.INDEX_NESTED_LOOP, plan.steps().get(0).algorithm());
        assertEquals("idx_orders_user", plan.steps().get(0).selectedIndexName().orElseThrow());
    }

    @Test
    void choosesHashJoinForLargeEqualityJoinWithoutIndex() {
        JoinPlan plan = planner.plan(new TableReference("users", "u"),
                List.of(equalityJoin(JoinType.INNER, "orders", "o", "u.id", "o.user_id")),
                Map.of("users", 10_000L, "orders", 20_000L), Map.of(), Map.of());

        assertEquals(JoinAlgorithm.HASH_JOIN, plan.steps().get(0).algorithm());
    }

    @Test
    void fallsBackToNestedLoopForNonEqualityJoin() {
        JoinClause join = new JoinClause(JoinType.INNER, "orders", "o",
                new ComparisonExpression(ColumnExpression.parse("u.id"),
                        ComparisonOperator.LESS_THAN, ColumnExpression.parse("o.user_id")));

        JoinPlan plan = planner.plan(new TableReference("users", "u"), List.of(join),
                Map.of("users", 10L, "orders", 20L), Map.of(), Map.of());

        assertEquals(JoinAlgorithm.NESTED_LOOP, plan.steps().get(0).algorithm());
        assertTrue(plan.steps().get(0).safeFallbackReason().isPresent());
    }

    @Test
    void reordersIndependentInnerBranchesButPreservesOuterJoinOrder() {
        JoinClause large = equalityJoin(JoinType.INNER, "large", "l", "b.id", "l.base_id");
        JoinClause small = equalityJoin(JoinType.INNER, "small", "s", "b.id", "s.base_id");
        JoinPlan reordered = planner.plan(new TableReference("base", "b"), List.of(large, small),
                Map.of("base", 10L, "large", 1_000L, "small", 2L), Map.of(), Map.of());
        assertTrue(reordered.orderChanged());
        assertEquals("small", reordered.steps().get(0).joinClause().getTableName());

        JoinClause outer = equalityJoin(JoinType.LEFT, "large", "l", "b.id", "l.base_id");
        JoinPlan preserved = planner.plan(new TableReference("base", "b"), List.of(outer, small),
                Map.of("base", 10L, "large", 1_000L, "small", 2L), Map.of(), Map.of());
        assertFalse(preserved.orderChanged());
        assertEquals("large", preserved.steps().get(0).joinClause().getTableName());
    }

    private JoinClause equalityJoin(JoinType type, String table, String alias,
                                    String left, String right) {
        return new JoinClause(type, table, alias,
                new ComparisonExpression(ColumnExpression.parse(left),
                        ComparisonOperator.EQUALS, ColumnExpression.parse(right)));
    }

    private TableStatistics statistics(String table, long rows, String column, long distinct) {
        return new TableStatistics(table, rows, Instant.now(),
                List.of(new ColumnStatistics(column, DataType.INT, 0, 0.0,
                        distinct, 1, (int) rows, List.of())), List.of());
    }
}
