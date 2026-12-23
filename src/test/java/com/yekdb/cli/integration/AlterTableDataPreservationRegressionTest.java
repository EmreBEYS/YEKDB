package com.yekdb.cli.integration;

import com.yekdb.database.DatabaseManager;
import com.yekdb.query.datasource.StorageQueryDataSource;
import com.yekdb.query.executor.ExecuteResult;
import com.yekdb.query.executor.QueryExecutionException;
import com.yekdb.query.executor.QueryExecutor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Sprint 00-26 Phase 7.1 regression tests.
 *
 * Gerçek row storage .data dosyasında tutulduğu için ALTER TABLE
 * işlemlerinin mevcut kayıtları görünmez hale getirmemesi gerekir.
 */
class AlterTableDataPreservationRegressionTest {

    @TempDir
    Path tempDirectory;

    @Test
    void shouldAddColumnOnNonEmptyTableAndPreserveRows() {
        try (QueryExecutor executor = createExecutor()) {
            prepareDatabase(executor, "alter_add_guard_db");
            executor.execute("CREATE TABLE users (id INT, name STRING)");
            executor.execute("INSERT INTO users (id, name) VALUES (1, 'Emre')");

            executor.execute("ALTER TABLE users ADD COLUMN city STRING");

            ExecuteResult result = executor.execute("SELECT * FROM users");
            assertEquals(1, result.getRowCount());
        }
    }

    @Test
    void shouldDropColumnOnNonEmptyTableAndPreserveRows() {
        try (QueryExecutor executor = createExecutor()) {
            prepareDatabase(executor, "alter_drop_guard_db");
            executor.execute("CREATE TABLE users (id INT, name STRING)");
            executor.execute("INSERT INTO users (id, name) VALUES (1, 'Emre')");

            executor.execute("ALTER TABLE users DROP COLUMN name");

            ExecuteResult result = executor.execute("SELECT * FROM users");
            assertEquals(1, result.getRowCount());
        }
    }

    @Test
    void shouldRejectSetNotNullOnNonEmptyTableUntilExistingRowValidationExists() {
        try (QueryExecutor executor = createExecutor()) {
            prepareDatabase(executor, "alter_not_null_guard_db");
            executor.execute("CREATE TABLE users (id INT, email STRING)");
            executor.execute("INSERT INTO users (id, email) VALUES (1, 'emre@example.com')");

            QueryExecutionException exception = assertThrows(
                    QueryExecutionException.class,
                    () -> executor.execute("ALTER TABLE users ALTER COLUMN email SET NOT NULL")
            );

            assertTrue(exception.getMessage().contains("empty table"));

            ExecuteResult result = executor.execute("SELECT * FROM users");
            assertEquals(1, result.getRowCount());
        }
    }

    @Test
    void shouldRenameTableAndKeepExistingRowsAccessibleUnderNewName() {
        try (QueryExecutor executor = createExecutor()) {
            prepareDatabase(executor, "alter_rename_data_db");
            executor.execute("CREATE TABLE users (id INT, name STRING)");
            executor.execute("INSERT INTO users (id, name) VALUES (1, 'Emre')");
            executor.execute("INSERT INTO users (id, name) VALUES (2, 'Ahmet')");

            executor.execute("ALTER TABLE users RENAME TO customers");

            ExecuteResult result = executor.execute("SELECT * FROM customers");
            assertEquals(2, result.getRowCount());
        }
    }

    @Test
    void shouldRenameColumnWithoutLosingExistingRows() {
        try (QueryExecutor executor = createExecutor()) {
            prepareDatabase(executor, "alter_rename_column_data_db");
            executor.execute("CREATE TABLE users (id INT, name STRING)");
            executor.execute("INSERT INTO users (id, name) VALUES (1, 'Emre')");

            executor.execute("ALTER TABLE users RENAME COLUMN name TO display_name");

            ExecuteResult result = executor.execute("SELECT * FROM users");
            assertEquals(1, result.getRowCount());
        }
    }

    @Test
    void rewriteDefaultsAndTypesSurviveRestart() {
        try (var db = createExecutor()) {
            prepareDatabase(db, "rewrite");
            db.execute("CREATE TABLE t (id INT, n STRING)");
            db.execute("INSERT INTO t (id,n) VALUES (1,'42')");
            db.execute("ALTER TABLE t ADD COLUMN city STRING DEFAULT 'New York'");
            db.execute("ALTER TABLE t ALTER COLUMN n TYPE INT");
            db.execute("ALTER TABLE t ALTER COLUMN city SET DEFAULT 'Paris'");
        }
        try (var db = createExecutor()) {
            db.execute("USE DATABASE rewrite");
            db.execute("INSERT INTO t (id,n) VALUES (2,7)");
            var rows = db.execute("SELECT * FROM t ORDER BY id").getRows();
            assertEquals(java.util.List.of(1,42,"New York"), rows.get(0).getValues());
            assertEquals("Paris", rows.get(1).getValue(2));
            db.execute("ALTER TABLE t ALTER COLUMN city DROP DEFAULT");
            assertThrows(QueryExecutionException.class, () -> db.execute("INSERT INTO t (id,n) VALUES (3,9)"));
            db.execute("ALTER TABLE t DROP COLUMN n");
            assertEquals(java.util.List.of(1,"New York"), db.execute("SELECT * FROM t ORDER BY id").getRows().get(0).getValues());
        }
    }

    @Test
    void conversionFailurePreservesAllRowsAndOldType() {
        try (var db = createExecutor()) {
            prepareDatabase(db, "rollback_db");
            db.execute("CREATE TABLE t (n STRING)");
            db.execute("INSERT INTO t (n) VALUES ('42')");
            db.execute("INSERT INTO t (n) VALUES ('2147483648')");
            assertThrows(QueryExecutionException.class, () -> db.execute("ALTER TABLE t ALTER COLUMN n TYPE INT"));
            assertThrows(QueryExecutionException.class, () -> db.execute("ALTER TABLE t ADD COLUMN x INT DEFAULT 'bad'"));
        }
        try (var db = createExecutor()) {
            db.execute("USE DATABASE rollback_db");
            var rows = db.execute("SELECT * FROM t").getRows();
            assertEquals(java.util.List.of("42"), rows.get(0).getValues());
            assertEquals(java.util.List.of("2147483648"), rows.get(1).getValues());
            db.execute("INSERT INTO t (n) VALUES ('still text')");
        }
    }

    @Test
    void catalogLoadRollsBackInterruptedPublication() throws Exception {
        var work = tempDirectory.resolve(".schema-rewrite");
        var backup = java.nio.file.Files.createDirectories(work.resolve("old"));
        java.nio.file.Files.createFile(work.resolve("yekdb-v1"));
        java.nio.file.Files.writeString(backup.resolve("t.data"), "original");
        java.nio.file.Files.writeString(tempDirectory.resolve("t.data"), "partial");
        java.nio.file.Files.writeString(work.resolve("pending"), "t.data");
        new com.yekdb.storage.table.TableManager(tempDirectory).loadCatalog();
        assertEquals("original", java.nio.file.Files.readString(tempDirectory.resolve("t.data")));
    }

    private QueryExecutor createExecutor() {
        DatabaseManager databaseManager = new DatabaseManager(tempDirectory);
        return new QueryExecutor(
                databaseManager,
                new StorageQueryDataSource(databaseManager)
        );
    }

    private void prepareDatabase(QueryExecutor executor, String databaseName) {
        executor.execute("CREATE DATABASE " + databaseName);
        executor.execute("USE DATABASE " + databaseName);
    }
}
