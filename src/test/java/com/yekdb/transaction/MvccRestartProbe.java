package com.yekdb.transaction;

import com.yekdb.database.DatabaseManager;
import com.yekdb.query.datasource.StorageQueryDataSource;
import com.yekdb.query.executor.QueryExecutor;
import java.nio.file.Path;

/** Runs in a separate JVM so recovery cannot accidentally use cached transaction states. */
public final class MvccRestartProbe {
    public static void main(String[] args) {
        Path root = Path.of(args[1]);
        var databases = new DatabaseManager(root);
        try (var executor = new QueryExecutor(databases, new StorageQueryDataSource(databases))) {
            executor.execute("USE DATABASE mvcc_db;");
            switch (args[0]) {
                case "crash" -> {
                    executor.execute("BEGIN;");
                    executor.execute("UPDATE users SET name = 'uncommitted' WHERE id = 1;");
                    Runtime.getRuntime().halt(27);
                }
                case "commit" -> {
                    executor.execute("UPDATE users SET name = 'durable' WHERE id = 1;");
                    Runtime.getRuntime().halt(28);
                }
                case "expect-old", "expect-durable" -> {
                    String expected = args[0].equals("expect-old") ? "old" : "durable";
                    Object actual = executor.execute("SELECT name FROM users WHERE id = 1;")
                            .getRows().getFirst().getValue(0);
                    if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + ", got " + actual);
                    executor.execute("VACUUM users;");
                    executor.execute("CHECKPOINT;");
                    System.out.println("RECOVERY_OK");
                }
                default -> throw new IllegalArgumentException(args[0]);
            }
        }
    }
}
