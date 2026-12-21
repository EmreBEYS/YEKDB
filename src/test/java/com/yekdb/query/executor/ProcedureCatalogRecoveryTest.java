package com.yekdb.query.executor;

import com.yekdb.database.DatabaseManager;
import com.yekdb.query.datasource.StorageQueryDataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProcedureCatalogRecoveryTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void shouldRecoverAndExecuteProcedureAfterRestart() {
        createPersistentProcedure();

        DatabaseManager recoveredManager = new DatabaseManager(temporaryDirectory);
        try (QueryExecutor recovered = new QueryExecutor(
                recoveredManager,
                new StorageQueryDataSource(recoveredManager))) {
            recovered.execute("USE DATABASE recovery_db;");

            ExecuteResult procedures = recovered.execute("SHOW PROCEDURES;");
            assertEquals(1, procedures.getRowCount());
            assertEquals("create_user", procedures.getRows().get(0).getValue(0));
            assertEquals(2, procedures.getRows().get(0).getValue(3));

            ExecuteResult description = recovered.execute(
                    "DESCRIBE PROCEDURE create_user;");
            assertEquals(2, description.getRowCount());
            assertEquals("user_id", description.getRows().get(0).getValue(2));
            assertEquals("INT", description.getRows().get(0).getValue(3));

            recovered.execute("CALL create_user(7, 'Recovery');");
            ExecuteResult users = recovered.execute("SELECT * FROM users;");
            assertEquals(1, users.getRowCount());
            assertEquals("Recovery", users.getRows().get(0).getValue(1));
        }
    }

    @Test
    void shouldPersistProcedureDropAcrossRestart() {
        createPersistentProcedure();

        DatabaseManager manager = new DatabaseManager(temporaryDirectory);
        try (QueryExecutor executor = new QueryExecutor(
                manager,
                new StorageQueryDataSource(manager))) {
            executor.execute("USE DATABASE recovery_db;");
            executor.execute("DROP PROCEDURE create_user;");
        }

        DatabaseManager recoveredManager = new DatabaseManager(temporaryDirectory);
        try (QueryExecutor recovered = new QueryExecutor(
                recoveredManager,
                new StorageQueryDataSource(recoveredManager))) {
            recovered.execute("USE DATABASE recovery_db;");
            assertEquals(0, recovered.execute("SHOW PROCEDURES;").getRowCount());
        }
    }

    @Test
    void shouldRejectMissingSchemaDependencyDuringRecovery() {
        createPersistentProcedure();

        DatabaseManager manager = new DatabaseManager(temporaryDirectory);
        try (QueryExecutor executor = new QueryExecutor(
                manager,
                new StorageQueryDataSource(manager))) {
            executor.execute("USE DATABASE recovery_db;");
            executor.execute("DROP TABLE users;");
        }

        DatabaseManager recoveredManager = new DatabaseManager(temporaryDirectory);
        try (QueryExecutor recovered = new QueryExecutor(
                recoveredManager,
                new StorageQueryDataSource(recoveredManager))) {
            QueryExecutionException exception = assertThrows(
                    QueryExecutionException.class,
                    () -> recovered.execute("USE DATABASE recovery_db;"));
            assertTrue(exception.getMessage().contains("missing table or view"));
        }
    }

    @Test
    void rejectsChangedColumnsEvenWhenTableNameSurvivesRestart() {
        createPersistentProcedure();
        DatabaseManager manager = new DatabaseManager(temporaryDirectory);
        try (QueryExecutor executor = new QueryExecutor(manager, new StorageQueryDataSource(manager))) {
            executor.execute("USE DATABASE recovery_db;");
            executor.execute("DROP TABLE users;");
            executor.execute("CREATE TABLE users (id INT, surname STRING);");
        }
        DatabaseManager reopened = new DatabaseManager(temporaryDirectory);
        try (QueryExecutor executor = new QueryExecutor(reopened, new StorageQueryDataSource(reopened))) {
            var failure = assertThrows(QueryExecutionException.class,
                    () -> executor.execute("USE DATABASE recovery_db;"));
            assertTrue(failure.getMessage().contains("users.name"));
        }
    }

    private void createPersistentProcedure() {
        DatabaseManager manager = new DatabaseManager(temporaryDirectory);
        try (QueryExecutor executor = new QueryExecutor(
                manager,
                new StorageQueryDataSource(manager))) {
            executor.execute("CREATE DATABASE recovery_db;");
            executor.execute("USE DATABASE recovery_db;");
            executor.execute("CREATE TABLE users (id INT, name STRING);");
            executor.execute("""
                    CREATE PROCEDURE create_user(user_id INT, user_name STRING)
                    BEGIN
                        INSERT INTO users (id, name) VALUES (:user_id, :user_name)
                    END;
                    """);
            executor.execute("""
                    CREATE OR REPLACE PROCEDURE create_user(user_id INT, user_name STRING)
                    BEGIN
                        INSERT INTO users (id, name) VALUES (:user_id, :user_name)
                    END;
                    """);
        }
    }
}
