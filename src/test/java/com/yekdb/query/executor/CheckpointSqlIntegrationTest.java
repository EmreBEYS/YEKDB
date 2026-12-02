package com.yekdb.query.executor;

import com.yekdb.database.DatabaseManager;
import com.yekdb.query.datasource.StorageQueryDataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

class CheckpointSqlIntegrationTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void shouldExecuteManualSqlCheckpointForSelectedDatabase() {
        DatabaseManager databaseManager =
                new DatabaseManager(temporaryDirectory);
        StorageQueryDataSource dataSource =
                new StorageQueryDataSource(databaseManager);

        try (QueryExecutor executor = new QueryExecutor(
                databaseManager,
                dataSource
        )) {
            executor.execute("CREATE DATABASE checkpoint_db;");
            executor.execute("USE DATABASE checkpoint_db;");
            executor.execute("CREATE TABLE events (id INT PRIMARY KEY);");
            executor.execute("INSERT INTO events (id) VALUES (1);");

            ExecuteResult result = executor.execute("CHECKPOINT;");

            assertTrue(result.isSuccess());
            assertTrue(result.getMessage().contains("1 data file"));
            Path dataFile = databaseManager.getCurrentDatabase()
                    .getDatabasePath()
                    .resolve("events.data");
            assertTrue(Files.isRegularFile(
                    Path.of(dataFile + ".checkpoint")
            ));
        }
    }
}
