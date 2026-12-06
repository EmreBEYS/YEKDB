package com.yekdb.query.executor;

import com.yekdb.database.DatabaseManager;
import com.yekdb.query.datasource.StorageQueryDataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PersistentIndexSqlRestartTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void shouldLoadSqlIndexCatalogOnUseDatabase() {
        DatabaseManager firstManager = new DatabaseManager(temporaryDirectory);
        try (QueryExecutor executor = new QueryExecutor(
                firstManager, new StorageQueryDataSource(firstManager))) {
            executor.execute("CREATE DATABASE persistent_index_db;");
            executor.execute("USE DATABASE persistent_index_db;");
            executor.execute("CREATE TABLE users (id INT, name VARCHAR(40));");
            executor.execute("INSERT INTO users (id, name) VALUES (1, 'Emre');");
            executor.execute("CREATE UNIQUE INDEX idx_users_id ON users (id);");
        }

        Path databasePath = temporaryDirectory.resolve("persistent_index_db");
        assertTrue(Files.isRegularFile(
                databasePath.resolve("indexes").resolve("catalog.yki")));

        DatabaseManager secondManager = new DatabaseManager(temporaryDirectory);
        try (QueryExecutor executor = new QueryExecutor(
                secondManager, new StorageQueryDataSource(secondManager))) {
            executor.execute("USE DATABASE persistent_index_db;");
            QueryExecutionException exception = assertThrows(
                    QueryExecutionException.class,
                    () -> executor.execute(
                            "CREATE UNIQUE INDEX idx_users_id ON users (id);"));
            assertTrue(exception.getMessage().contains("idx_users_id"));
        }
    }
}
