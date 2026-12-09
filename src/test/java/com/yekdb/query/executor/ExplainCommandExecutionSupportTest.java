package com.yekdb.query.executor;

import com.yekdb.query.command.ExplainCommand;
import com.yekdb.query.datasource.InMemoryQueryDataSource;
import com.yekdb.query.statement.SelectStatement;
import com.yekdb.query.statement.SelectItem;
import com.yekdb.query.statement.TableReference;
import com.yekdb.query.statement.JoinClause;
import com.yekdb.query.statement.JoinType;
import com.yekdb.query.expression.ColumnExpression;
import com.yekdb.query.expression.ComparisonExpression;
import com.yekdb.query.expression.ComparisonOperator;
import com.yekdb.storage.record.Row;
import com.yekdb.storage.table.Column;
import com.yekdb.storage.table.DataType;
import com.yekdb.storage.table.Table;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExplainCommandExecutionSupportTest {

    @Test
    void shouldReturnExplainPlanRowsWithoutExecutingSelect() {

        InMemoryQueryDataSource dataSource =
                new InMemoryQueryDataSource();

        dataSource.register(
                new Table(
                        "users",
                        List.of(
                                new Column("id", DataType.INT),
                                new Column("name", DataType.STRING)
                        )
                ),
                List.of(
                        new Row(
                                List.of(1, "Emre")
                        )
                )
        );

        ExplainCommandExecutionSupport support =
                new ExplainCommandExecutionSupport();

        ExecuteResult result =
                support.execute(
                        new ExplainCommand(
                                new SelectStatement(
                                        "users",
                                        List.of("id")
                                )
                        ),
                        dataSource,
                        List.of()
                );

        assertTrue(result.isSuccess());
        assertEquals(1, result.getColumnCount());
        assertEquals(
                "plan_step",
                result.getColumns().get(0).getName()
        );
        assertTrue(
                result.getRows()
                        .stream()
                        .anyMatch(row ->
                                "PLAN: FULL_TABLE_SCAN".equals(
                                        row.getValue(0)
                                )
                        )
        );
    }

    @Test
    void shouldExplainJoinAlgorithmCostAndEstimatedRows() {
        InMemoryQueryDataSource dataSource = new InMemoryQueryDataSource();
        dataSource.register(new Table("users", List.of(new Column("id", DataType.INT))),
                List.of(new Row(List.of(1)), new Row(List.of(2))));
        dataSource.register(new Table("orders", List.of(new Column("user_id", DataType.INT))),
                List.of(new Row(List.of(1)), new Row(List.of(1))));
        JoinClause join = new JoinClause(JoinType.INNER, "orders", "o",
                new ComparisonExpression(ColumnExpression.parse("u.id"),
                        ComparisonOperator.EQUALS, ColumnExpression.parse("o.user_id")));
        SelectStatement statement = new SelectStatement(new TableReference("users", "u"),
                List.of(new SelectItem("u.id")), List.of(join), null,
                null, null, List.of(), null, null);

        ExecuteResult result = new ExplainCommandExecutionSupport().execute(
                new ExplainCommand(statement), dataSource, Map.of(), Map.of());

        List<String> lines = result.getRows().stream()
                .map(row -> String.valueOf(row.getValue(0))).toList();
        assertTrue(lines.contains("PLAN: MULTI_JOIN"));
        assertTrue(lines.stream().anyMatch(line -> line.contains("ALGORITHM=")));
        assertTrue(lines.stream().anyMatch(line -> line.startsWith("ESTIMATED_COST: ")));
        assertTrue(lines.stream().anyMatch(line -> line.startsWith("ESTIMATED_ROWS: ")));
    }
}
