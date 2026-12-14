package com.yekdb.transaction;

import com.yekdb.database.DatabaseManager;
import com.yekdb.query.datasource.StorageQueryDataSource;
import com.yekdb.query.executor.QueryExecutor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

class MvccRestartTest {
    @TempDir Path directory;
    private void fixture() {
        var manager = new DatabaseManager(directory);
        try (var executor = new QueryExecutor(manager, new StorageQueryDataSource(manager))) {
            executor.execute("CREATE DATABASE mvcc_db;");
            new TransactionManager().enableMvcc(directory.resolve("mvcc_db"));
            executor.execute("USE DATABASE mvcc_db;");
            executor.execute("CREATE TABLE users (id INT, name STRING);");
            executor.execute("INSERT INTO users (id, name) VALUES (1, 'old');");
        }
    }
    private void run(String mode, int expectedExit) throws Exception {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        Path output = directory.resolve(mode + ".txt");
        var process = new ProcessBuilder(java, "-cp", classpath, MvccRestartProbe.class.getName(), mode, directory.toString())
                .redirectErrorStream(true).redirectOutput(output.toFile()).start();
        try {
            assertTrue(process.waitFor(15, TimeUnit.SECONDS), "Recovery subprocess timed out");
            assertEquals(expectedExit, process.exitValue(), Files.readString(output));
            if (expectedExit == 0) assertTrue(Files.readString(output).contains("RECOVERY_OK"));
        } finally { process.destroyForcibly(); }
    }
    @Test void crashBeforeCommitRestoresVisibilityWithoutPhysicalUndo() throws Exception {
        fixture(); run("crash", 27); run("expect-old", 0);
    }
    @Test void committedRowsSurviveAbruptProcessExitAndCheckpoint() throws Exception {
        fixture(); run("commit", 28); run("expect-durable", 0); run("expect-durable", 0);
    }
    @Test void tornTransactionTailIsTruncatedBeforeAppending() throws Exception {
        fixture();
        Files.write(directory.resolve("mvcc_db/mvcc-transactions.log"), new byte[]{1, 2, 3}, StandardOpenOption.APPEND);
        run("expect-old", 0);
        assertEquals(0, Files.size(directory.resolve("mvcc_db/mvcc-transactions.log")) % 16);
    }
    @Test void corruptDecisionFailsClosed() throws Exception {
        fixture(); Path log = directory.resolve("mvcc_db/mvcc-transactions.log");
        byte[] bytes = Files.readAllBytes(log); bytes[8] ^= 127; Files.write(log, bytes);
        run("expect-old", 1);
    }
    @Test void restartedAllocatorDoesNotReuseADurableTransactionId() throws Exception {
        fixture(); Path log = directory.resolve("mvcc_db/mvcc-transactions.log");
        byte[] before = Files.readAllBytes(log);
        long previous = java.nio.ByteBuffer.wrap(before, before.length - 16, 16).getLong();
        run("expect-old", 0);
        byte[] after = Files.readAllBytes(log);
        long current = java.nio.ByteBuffer.wrap(after, after.length - 16, 16).getLong();
        assertTrue(current > previous);
    }
}
