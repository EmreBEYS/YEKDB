package com.yekdb.query.executor;

import com.yekdb.database.DatabaseManager;
import com.yekdb.query.datasource.StorageQueryDataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ProcedureProgramTest {
    @TempDir Path path;

    private QueryExecutor open(boolean create) {
        DatabaseManager manager = new DatabaseManager(path);
        QueryExecutor db = new QueryExecutor(manager, new StorageQueryDataSource(manager));
        if (create) db.execute("CREATE DATABASE programs;");
        db.execute("USE DATABASE programs;");
        return db;
    }

    @Test
    void recoversParameterModesAndExecutesNestedControlFlow() {
        try (var db = open(true)) {
            db.execute("CREATE TABLE events (id INT);");
            db.execute("""
                    CREATE PROCEDURE count_up(IN n INT, OUT total INT) BEGIN
                        DECLARE i INT DEFAULT 0;
                        SET total = 0;
                        WHILE i < n DO
                            SET i = i + 1;
                            IF i = 4 THEN
                                RETURN total * 2 + 1;
                            ELSE
                                SET total = total + i;
                                INSERT INTO events (id) VALUES (:i);
                            END IF;
                        END WHILE;
                        RETURN 0;
                    END;
                    """);
        }
        try (var db = open(false)) {
            var description = db.execute("DESCRIBE PROCEDURE count_up;");
            assertEquals("IN", description.getRows().getFirst().getValue(8));
            assertEquals("OUT", description.getRows().getLast().getValue(8));
            var result = db.execute("CALL count_up(n => 8);");
            assertEquals(List.of(13, 6), result.getRows().getFirst().getValues());
            assertEquals(3, db.execute("SELECT * FROM events;").getRowCount());
            assertEquals(List.of(0, 1), db.execute("CALL count_up(1);").getRows().getFirst().getValues());
            assertThrows(QueryExecutionException.class, () -> db.execute("CALL count_up(1, 0);"));
        }
    }

    @Test
    void catchesSignalsAndArithmeticErrors() {
        try (var db = open(true)) {
            db.execute("""
                    CREATE PROCEDURE safe_div(n INT, OUT answer INT) BEGIN
                        TRY
                            IF n < 0 THEN SIGNAL 'invalid; input'; END IF;
                            SET answer = 12 / n;
                        CATCH
                            SET answer = -1;
                        END TRY;
                    END;
                    """);
            assertEquals(-1, db.execute("CALL safe_div(0);").getRows().getFirst().getValue(0));
            assertEquals(-1, db.execute("CALL safe_div(-2);").getRows().getFirst().getValue(0));
            assertEquals(4, db.execute("CALL safe_div(3);").getRows().getFirst().getValue(0));
        }
    }

    @Test
    void validatesDeadBranchesAndBadAssignments() {
        try (var db = open(true)) {
            for (String body : List.of("IF FALSE THEN SELECT * FROM absent; END IF;",
                    "IF TRUE THEN RETURN 1;", "SET unknown = 3;", "SET n = 1;",
                    "DECLARE n INT;", "RETURN missing;")) {
                assertThrows(QueryExecutionException.class, () -> db.execute(
                        "CREATE PROCEDURE invalid_proc(n INT) BEGIN " + body + " END;"), body);
            }
            assertEquals(0, db.execute("SHOW PROCEDURES;").getRowCount());
            db.execute("CREATE PROCEDURE bad(OUT n INT) BEGIN SET n = 'oops'; END;");
            assertThrows(QueryExecutionException.class, () -> db.execute("CALL bad();"));
        }
    }

    @Test
    void catchesSqlFailureAndPreservesQuotedVariableText() {
        try (var db = open(true)) {
            db.execute("CREATE TABLE existing_table (id INT);");
            db.execute("""
                    CREATE PROCEDURE handle_failure() BEGIN
                        TRY
                            CREATE TABLE existing_table (id INT);
                        CATCH
                            RETURN ':id; END IF';
                        END TRY;
                        RETURN 'unexpected';
                    END;
                    """);
            assertEquals(":id; END IF", db.execute("CALL handle_failure();").getRows().getFirst().getValue(0));
        }
    }

    @Test
    void stopsRunawayLoopAndReleasesCallFrame() {
        try (var db = open(true)) {
            db.execute("""
                    CREATE PROCEDURE limited(n INT) BEGIN
                        WHILE n = 0 DO END WHILE;
                        RETURN 'ok; it''s done';
                    END;
                    """);
            assertThrows(QueryExecutionException.class, () -> db.execute("CALL limited(0);"));
            assertEquals("ok; it's done", db.execute("CALL limited(1);").getRows().getFirst().getValue(0));
        }
    }
}
