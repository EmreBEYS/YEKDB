package com.yekdb.query.executor;

import com.yekdb.database.DatabaseManager;
import com.yekdb.query.datasource.StorageQueryDataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class QueryExecutorRowLockIntegrationTest {

    @TempDir
    Path dataDirectory;

    @Test
    void shouldLetTransactionsUpdateDifferentRowsWithoutWaiting() {
        try (QueryExecutor first = newExecutor();
             QueryExecutor second = newExecutor()) {
            createFixture(first, 2);
            useDatabase(second);

            first.execute("BEGIN;");
            second.execute("BEGIN;");

            first.execute("UPDATE users SET name = 'first' WHERE id = 1;");
            assertDoesNotThrow(() ->
                    second.execute("UPDATE users SET name = 'second' WHERE id = 2;")
            );

            second.execute("ROLLBACK;");
            first.execute("ROLLBACK;");
        }
    }

    @Test
    void shouldBlockSameRowAndReleaseLockAfterRollback() {
        try (QueryExecutor first = newExecutor();
             QueryExecutor second = newExecutor()) {
            createFixture(first, 1);
            useDatabase(second);

            first.execute("BEGIN;");
            first.execute("UPDATE users SET name = 'first' WHERE id = 1;");

            assertThrows(
                    QueryExecutionException.class,
                    () -> second.execute(
                            "UPDATE users SET name = 'blocked' WHERE id = 1;"
                    )
            );

            first.execute("ROLLBACK;");
            assertDoesNotThrow(() ->
                    second.execute("UPDATE users SET name = 'after' WHERE id = 1;")
            );
        }
    }

    @Test
    void shouldReleaseRowLockAfterCommit() {
        try (QueryExecutor first = newExecutor();
             QueryExecutor second = newExecutor()) {
            createFixture(first, 1);
            useDatabase(second);

            first.execute("BEGIN;");
            first.execute("UPDATE users SET name = 'committed' WHERE id = 1;");
            first.execute("COMMIT;");

            assertDoesNotThrow(() ->
                    second.execute("DELETE FROM users WHERE id = 1;")
            );
        }
    }

    @Test
    void shouldEscalateLargeUpdateAndProtectWholeTable() {
        try (QueryExecutor first = newExecutor();
             QueryExecutor second = newExecutor()) {
            createFixture(first, 17);
            useDatabase(second);

            first.execute("BEGIN;");
            first.execute("UPDATE users SET name = 'bulk';");

            assertThrows(
                    QueryExecutionException.class,
                    () -> second.execute(
                            "UPDATE users SET name = 'blocked' WHERE id = 17;"
                    )
            );

            first.execute("ROLLBACK;");
        }
    }

    private QueryExecutor newExecutor() {
        DatabaseManager manager = new DatabaseManager(dataDirectory);
        return new QueryExecutor(
                manager,
                new StorageQueryDataSource(manager)
        );
    }

    private void createFixture(QueryExecutor executor, int rowCount) {
        executor.execute("CREATE DATABASE row_lock_db;");
        useDatabase(executor);
        executor.execute("CREATE TABLE users (id INT, name STRING);");

        for (int id = 1; id <= rowCount; id++) {
            executor.execute(
                    "INSERT INTO users (id, name) VALUES ("
                            + id
                            + ", 'user-"
                            + id
                            + "');"
            );
        }
    }

    private void useDatabase(QueryExecutor executor) {
        executor.execute("USE DATABASE row_lock_db;");
    }
}
