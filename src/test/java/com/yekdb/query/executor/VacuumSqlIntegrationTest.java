package com.yekdb.query.executor;

import com.yekdb.database.DatabaseManager;
import com.yekdb.query.datasource.StorageQueryDataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class VacuumSqlIntegrationTest {
    @TempDir Path temporaryDirectory;

    @Test
    void shouldVacuumOneTableAndPreserveActiveRows() {
        DatabaseManager databaseManager = new DatabaseManager(temporaryDirectory);
        try (QueryExecutor executor = new QueryExecutor(
                databaseManager,
                new StorageQueryDataSource(databaseManager))) {
            executor.execute("CREATE DATABASE vacuum_db;");
            executor.execute("USE DATABASE vacuum_db;");
            executor.execute("CREATE TABLE events (id INT PRIMARY KEY, note STRING);");
            executor.execute("INSERT INTO events (id, note) VALUES (1, 'deleted payload');");
            executor.execute("INSERT INTO events (id, note) VALUES (2, 'survivor');");
            executor.execute("DELETE FROM events WHERE id = 1;");

            ExecuteResult result = executor.execute("VACUUM events;");

            assertTrue(result.isSuccess());
            assertTrue(result.getMessage().contains("Reclaimed"));
            ExecuteResult selected = executor.execute("SELECT * FROM events;");
            assertEquals(1, selected.getRows().size());
            assertEquals(2, selected.getRows().getFirst().getValue(0));
        }
    }

    @Test
    void shouldRejectVacuumInsideTransaction() {
        DatabaseManager databaseManager = new DatabaseManager(temporaryDirectory);
        try (QueryExecutor executor = new QueryExecutor(
                databaseManager,
                new StorageQueryDataSource(databaseManager))) {
            executor.execute("CREATE DATABASE vacuum_tx;");
            executor.execute("USE DATABASE vacuum_tx;");
            executor.execute("CREATE TABLE events (id INT PRIMARY KEY);");
            executor.execute("BEGIN;");

            QueryExecutionException exception = assertThrows(
                    QueryExecutionException.class,
                    () -> executor.execute("VACUUM events;")
            );
            assertTrue(exception.getMessage().contains("cannot run inside"));
            executor.execute("ROLLBACK;");
        }
    }
}
