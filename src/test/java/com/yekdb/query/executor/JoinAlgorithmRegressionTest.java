package com.yekdb.query.executor;

import com.yekdb.query.expression.ColumnExpression;
import com.yekdb.query.expression.ComparisonExpression;
import com.yekdb.query.expression.ComparisonOperator;
import com.yekdb.query.optimizer.JoinAlgorithm;
import com.yekdb.query.statement.JoinClause;
import com.yekdb.query.statement.JoinType;
import com.yekdb.query.statement.TableReference;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class JoinAlgorithmRegressionTest {
    private final JoinExecutor executor = new JoinExecutor();
    private final TableReference left = new TableReference("left_table", "l");

    @Test
    void hashJoinDoesNotMatchNullKeysAndPreservesDuplicates() {
        List<Map<String, Object>> result = executor.execute(left,
                List.of(row("id", 1), row("id", null)),
                join(JoinType.INNER),
                List.of(row("left_id", 1), row("left_id", 1), row("left_id", null)),
                JoinAlgorithm.HASH_JOIN);

        assertEquals(2, result.size());
        assertEquals(1, result.get(0).get("l.id"));
        assertEquals(1, result.get(1).get("r.left_id"));
    }

    @Test
    void indexNestedLoopPreservesLeftOuterJoinSemantics() {
        List<Map<String, Object>> result = executor.execute(left,
                List.of(row("id", 1), row("id", 2)),
                join(JoinType.LEFT), List.of(row("left_id", 1)),
                JoinAlgorithm.INDEX_NESTED_LOOP);

        assertEquals(2, result.size());
        assertEquals(1, result.get(0).get("r.left_id"));
        assertNull(result.get(1).get("r.left_id"));
        assertEquals(2, result.get(1).get("l.id"));
    }

    @Test
    void hashFullJoinEmitsUnmatchedRowsFromBothSides() {
        List<Map<String, Object>> result = executor.execute(left,
                List.of(row("id", 1), row("id", 2)), join(JoinType.FULL),
                List.of(row("left_id", 1), row("left_id", 3)), JoinAlgorithm.HASH_JOIN);

        assertEquals(3, result.size());
        assertEquals(2, result.get(1).get("l.id"));
        assertEquals(3, result.get(2).get("r.left_id"));
    }

    private JoinClause join(JoinType type) {
        return new JoinClause(type, "right_table", "r",
                new ComparisonExpression(ColumnExpression.parse("l.id"),
                        ComparisonOperator.EQUALS, ColumnExpression.parse("r.left_id")));
    }

    private Map<String, Object> row(String key, Object value) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put(key, value);
        return row;
    }
}
