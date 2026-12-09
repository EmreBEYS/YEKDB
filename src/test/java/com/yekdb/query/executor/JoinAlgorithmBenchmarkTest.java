package com.yekdb.query.executor;

import com.yekdb.query.expression.ColumnExpression;
import com.yekdb.query.expression.ComparisonExpression;
import com.yekdb.query.expression.ComparisonOperator;
import com.yekdb.query.optimizer.JoinAlgorithm;
import com.yekdb.query.statement.JoinClause;
import com.yekdb.query.statement.JoinType;
import com.yekdb.query.statement.TableReference;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Small repeatable smoke benchmark; medians are documented for the release host. */
class JoinAlgorithmBenchmarkTest {
    @Test
    void comparePhysicalJoinAlgorithms() {
        JoinExecutor executor = new JoinExecutor();
        TableReference leftTable = new TableReference("left_table", "l");
        JoinClause join = new JoinClause(JoinType.INNER, "right_table", "r",
                new ComparisonExpression(ColumnExpression.parse("l.key"),
                        ComparisonOperator.EQUALS, ColumnExpression.parse("r.key")));
        List<Map<String, Object>> leftRows = rows(500, "key");
        List<Map<String, Object>> rightRows = rows(500, "key");

        for (JoinAlgorithm algorithm : JoinAlgorithm.values()) {
            List<Long> samples = new ArrayList<>();
            int outputRows = 0;
            for (int iteration = 0; iteration < 8; iteration++) {
                long started = System.nanoTime();
                outputRows = executor.execute(leftTable, leftRows, join,
                        rightRows, algorithm).size();
                long elapsed = System.nanoTime() - started;
                if (iteration > 0) samples.add(elapsed);
            }
            samples.sort(Comparator.naturalOrder());
            long median = samples.get(samples.size() / 2);
            assertEquals(500, outputRows);
            System.out.println("JOIN_BENCHMARK algorithm=" + algorithm
                    + " rows=500x500 output=500 median_nanos=" + median);
        }
    }

    private List<Map<String, Object>> rows(int count, String column) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int value = 0; value < count; value++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put(column, value);
            rows.add(row);
        }
        return rows;
    }
}
