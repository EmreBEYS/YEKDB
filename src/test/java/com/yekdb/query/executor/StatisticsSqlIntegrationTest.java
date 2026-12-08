package com.yekdb.query.executor;

import com.yekdb.database.DatabaseManager;
import com.yekdb.query.datasource.StorageQueryDataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StatisticsSqlIntegrationTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void shouldAnalyzeShowAndRecoverPersistentStatistics() {
        DatabaseManager databaseManager = new DatabaseManager(temporaryDirectory);
        try (QueryExecutor executor = new QueryExecutor(
                databaseManager, new StorageQueryDataSource(databaseManager))) {
            executor.execute("CREATE DATABASE analytics");
            executor.execute("USE DATABASE analytics");
            executor.execute("CREATE TABLE events (id INT, category STRING)");
            executor.execute("INSERT INTO events (id, category) VALUES (1, 'a')");
            executor.execute("INSERT INTO events (id, category) VALUES (2, 'a')");
            executor.execute("INSERT INTO events (id, category) VALUES (3, NULL)");
            executor.execute("CREATE INDEX idx_category ON events (category)");

            ExecuteResult analyzed = executor.execute("ANALYZE events");
            ExecuteResult shown = executor.execute("SHOW STATISTICS FROM events");

            assertTrue(analyzed.getMessage().contains("3 row(s)"));
            assertEquals(4, shown.getRowCount());
            assertEquals("TABLE", shown.getRows().get(0).getValue(0));
            assertEquals("COLUMN", shown.getRows().get(2).getValue(0));
            assertEquals(1L, shown.getRows().get(2).getValue(3));
            assertEquals("INDEX", shown.getRows().get(3).getValue(0));
            assertEquals(0.5, (Double) shown.getRows().get(3).getValue(9), 0.000001);

            Path databasePath = databaseManager.getCurrentDatabase().getDatabasePath();
            assertTrue(Files.isRegularFile(databasePath.resolve("statistics/catalog.yks")));
            assertTrue(Files.isRegularFile(databasePath.resolve("statistics/catalog.yks.wal")));
        }

        DatabaseManager reopenedManager = new DatabaseManager(temporaryDirectory);
        try (QueryExecutor reopened = new QueryExecutor(
                reopenedManager, new StorageQueryDataSource(reopenedManager))) {
            reopened.execute("USE DATABASE analytics");
            ExecuteResult shown = reopened.execute("SHOW STATISTICS events");
            assertEquals(4, shown.getRowCount());
        }
    }

    @Test
    void shouldRequireAnalyzeAndInvalidateStatisticsAfterSchemaChange() {
        DatabaseManager databaseManager = new DatabaseManager(temporaryDirectory);
        try (QueryExecutor executor = new QueryExecutor(
                databaseManager, new StorageQueryDataSource(databaseManager))) {
            executor.execute("CREATE DATABASE analytics");
            executor.execute("USE DATABASE analytics");
            executor.execute("CREATE TABLE events (id INT)");

            assertThrows(QueryExecutionException.class,
                    () -> executor.execute("SHOW STATISTICS events"));

            executor.execute("ANALYZE events");
            executor.execute("ALTER TABLE events ADD COLUMN category STRING");

            assertThrows(QueryExecutionException.class,
                    () -> executor.execute("SHOW STATISTICS events"));
        }
    }

    @Test
    void explainShouldUsePersistedStatisticsForCostComparison() {
        DatabaseManager databaseManager = new DatabaseManager(temporaryDirectory);
        try (QueryExecutor executor = new QueryExecutor(
                databaseManager, new StorageQueryDataSource(databaseManager))) {
            executor.execute("CREATE DATABASE analytics");
            executor.execute("USE DATABASE analytics");
            executor.execute("CREATE TABLE events (id INT, category STRING)");
            for (int id = 1; id <= 100; id++) {
                executor.execute("INSERT INTO events (id, category) VALUES ("
                        + id + ", 'category-" + id + "')");
            }
            executor.execute("CREATE INDEX idx_category ON events (category)");
            executor.execute("ANALYZE events");

            ExecuteResult explain = executor.execute(
                    "EXPLAIN SELECT * FROM events WHERE category = 'category-42'");

            assertTrue(explain.getRows().stream()
                    .anyMatch(row -> "PLANNER: COST_BASED".equals(row.getValue(0))));
            assertTrue(explain.getRows().stream()
                    .anyMatch(row -> "PLAN: INDEX_SCAN".equals(row.getValue(0))));
            assertEquals(2, explain.getRows().stream()
                    .filter(row -> row.getValue(0).toString().startsWith("CANDIDATE: "))
                    .count());
        }
    }
}
