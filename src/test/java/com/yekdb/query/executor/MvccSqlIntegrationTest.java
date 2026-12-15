package com.yekdb.query.executor;

import com.yekdb.database.DatabaseManager;
import com.yekdb.query.datasource.StorageQueryDataSource;
import com.yekdb.storage.StorageEngine;
import com.yekdb.storage.record.RecordManager;
import com.yekdb.storage.record.page.PageType;
import com.yekdb.transaction.TransactionManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class MvccSqlIntegrationTest {
    @TempDir Path directory;
    private QueryExecutor session() {
        var manager = new DatabaseManager(directory);
        return new QueryExecutor(manager, new StorageQueryDataSource(manager));
    }
    private void fixture(QueryExecutor executor) {
        executor.execute("CREATE DATABASE mvcc_db;");
        new TransactionManager().enableMvcc(directory.resolve("mvcc_db"));
        use(executor);
        executor.execute("CREATE TABLE users (id INT, name STRING);");
        executor.execute("INSERT INTO users (id, name) VALUES (1, 'old');");
    }
    private void use(QueryExecutor executor) { executor.execute("USE DATABASE mvcc_db;"); }
    private String value(QueryExecutor executor) {
        return (String) executor.execute("SELECT name FROM users WHERE id = 1;").getRows().getFirst().getValue(0);
    }
    private void repeatable(QueryExecutor executor) {
        executor.execute("BEGIN ISOLATION LEVEL REPEATABLE READ;");
    }

    @Test void readerKeepsSnapshotWhileWriterCommits() throws Exception {
        try (var reader = session(); var writer = session()) {
            fixture(reader); use(writer); repeatable(reader);
            assertEquals("old", value(reader));
            var pool = Executors.newSingleThreadExecutor();
            try {
                pool.submit(() -> {
                    writer.execute("BEGIN;");
                    writer.execute("UPDATE users SET name = 'new' WHERE id = 1;");
                    assertEquals("new", value(writer));
                    assertEquals("old", value(reader));
                    writer.execute("COMMIT;");
                }).get(5, TimeUnit.SECONDS);
            } finally { pool.shutdownNow(); }
            assertEquals("old", value(reader));
            reader.execute("COMMIT;");
            assertEquals("new", value(reader));
        }
    }

    @Test void uncommittedInsertAndDeleteAreInvisibleToOtherSessions() {
        try (var reader = session(); var writer = session()) {
            fixture(reader); use(writer); writer.execute("BEGIN;");
            writer.execute("INSERT INTO users (id, name) VALUES (2, 'hidden');");
            writer.execute("DELETE FROM users WHERE id = 1;");
            assertEquals(1, reader.execute("SELECT * FROM users;").getRows().size());
            assertEquals("old", value(reader));
            assertEquals(1, writer.execute("SELECT * FROM users;").getRows().size());
            writer.execute("ROLLBACK;");
            assertEquals("old", value(reader));
            assertEquals(1, reader.execute("SELECT * FROM users;").getRows().size());
        }
    }

    @Test void rollbackAndSavepointsPreserveEarlierOwnVersions() {
        try (var executor = session()) {
            fixture(executor); executor.execute("BEGIN;");
            executor.execute("UPDATE users SET name = 'first' WHERE id = 1;");
            executor.execute("SAVEPOINT keep_first;");
            executor.execute("UPDATE users SET name = 'second' WHERE id = 1;");
            executor.execute("ROLLBACK TO SAVEPOINT keep_first;");
            assertEquals("first", value(executor));
            executor.execute("COMMIT;");
            assertEquals("first", value(executor));
            executor.execute("BEGIN;");
            executor.execute("DELETE FROM users WHERE id = 1;");
            executor.execute("ROLLBACK;");
            assertEquals("first", value(executor));
        }
    }

    @Test void readCommittedRefreshesPerStatement() {
        try (var reader = session(); var writer = session()) {
            fixture(reader); use(writer); reader.execute("BEGIN;");
            assertEquals("old", value(reader));
            writer.execute("UPDATE users SET name = 'committed' WHERE id = 1;");
            assertEquals("committed", value(reader));
            reader.execute("COMMIT;");
        }
    }

    @Test void staleWriterFailsInsteadOfOverwritingCommittedVersion() {
        try (var first = session(); var second = session()) {
            fixture(first); use(second); repeatable(first); repeatable(second);
            first.execute("UPDATE users SET name = 'winner' WHERE id = 1;");
            first.execute("COMMIT;");
            assertThrows(QueryExecutionException.class,
                    () -> second.execute("UPDATE users SET name = 'lost' WHERE id = 1;"));
            assertThrows(QueryExecutionException.class, () -> second.execute("COMMIT;")); assertEquals("winner", value(first));
        }
    }

    @Test void vacuumRetainsPinnedHistoryThenReclaimsItAndReusesSpace() throws Exception {
        try (var reader = session(); var writer = session()) {
            fixture(reader); use(writer); repeatable(reader);
            writer.execute("UPDATE users SET name = 'new' WHERE id = 1;");
            writer.execute("VACUUM users;");
            assertEquals("old", value(reader));
            var file = directory.resolve("mvcc_db/users.data");
            var engine = new StorageEngine(file);
            try {
                engine.initialize();
                var records = new RecordManager(engine.getPageManager(), PageType.DATA);
                assertEquals(2, records.getVersionChain(0).size());
            } finally { engine.shutdown(); }
            reader.execute("COMMIT;");
            writer.execute("VACUUM users;");
            try {
                engine.initialize();
                var records = new RecordManager(engine.getPageManager(), PageType.DATA);
                assertEquals(1, records.getVersionChain(0).size());
                assertTrue(records.getFreeSpaceMap().pages().stream().anyMatch(p -> p.deletedRecordCount() > 0));
            } finally { engine.shutdown(); }
            assertEquals("new", value(writer));
        }
    }

    @org.junit.jupiter.api.RepeatedTest(5)
    void severalReadersAndDifferentRowWritersRunConcurrently() throws Exception {
        try (var setup = session()) {
            fixture(setup);
            setup.execute("INSERT INTO users (id, name) VALUES (2, 'other');");
            var pool = Executors.newFixedThreadPool(6);
            var barrier = new CyclicBarrier(6);
            try {
                List<Future<?>> work = new ArrayList<>();
                for (int i = 0; i < 6; i++) {
                    final int n = i;
                    work.add(pool.submit(() -> {
                        try (var executor = session()) {
                            use(executor); repeatable(executor); barrier.await(5, TimeUnit.SECONDS);
                            if (n < 2) executor.execute("UPDATE users SET name = 'writer-" + n + "' WHERE id = " + (n + 1) + ";");
                            else for (int j = 0; j < 3; j++) assertEquals(2, executor.execute("SELECT * FROM users;").getRows().size());
                            executor.execute("COMMIT;");
                        }
                        return null;
                    }));
                }
                for (var future : work) future.get(10, TimeUnit.SECONDS);
            } finally { pool.shutdownNow(); }
            assertEquals("writer-0", value(setup));
        }
    }

    @Test void legacyRowsMigrateWithoutChangingLogicalRecordId() throws Exception {
        try (var executor = session()) {
            executor.execute("CREATE DATABASE mvcc_db;"); use(executor);
            executor.execute("CREATE TABLE users (id INT, name STRING);");
            executor.execute("INSERT INTO users (id, name) VALUES (1, 'old');");
            new TransactionManager().enableMvcc(directory.resolve("mvcc_db")); use(executor);
            executor.execute("UPDATE users SET name = 'migrated' WHERE id = 1;");
            assertEquals("migrated", value(executor));
            executor.execute("CHECKPOINT;");
        }
        try (var reopened = session()) { use(reopened); assertEquals("migrated", value(reopened)); }
    }

    @Test void committedDeleteRemainsInvisibleAfterVacuumAndReopen() {
        try (var executor = session()) {
            fixture(executor); executor.execute("DELETE FROM users WHERE id = 1;");
            executor.execute("VACUUM users;");
            assertTrue(executor.execute("SELECT * FROM users;").getRows().isEmpty());
        }
        try (var executor = session()) { use(executor); assertTrue(executor.execute("SELECT * FROM users;").getRows().isEmpty()); }
    }

    @Test void uniqueKeysUseCurrentStateEvenWithAnOlderSnapshot() {
        try (var first = session(); var second = session()) {
            fixture(first); use(second);
            first.execute("CREATE TABLE keys (id INT PRIMARY KEY);");
            repeatable(first);
            second.execute("INSERT INTO keys (id) VALUES (10);");
            var failure = assertThrows(QueryExecutionException.class, () -> first.execute("INSERT INTO keys (id) VALUES (10);"));
            assertTrue(failure.getMessage().contains("PRIMARY KEY"));
            first.execute("ROLLBACK;");
            assertEquals(1, second.execute("SELECT * FROM keys;").getRows().size());
        }
    }

    @Test void uniquenessRejectsAnotherUncommittedWriterOnADifferentRow() {
        try (var first = session(); var second = session()) {
            fixture(first); use(second);
            first.execute("CREATE TABLE keys (id INT PRIMARY KEY);");
            first.execute("INSERT INTO keys (id) VALUES (1);");
            first.execute("INSERT INTO keys (id) VALUES (2);");
            first.execute("BEGIN;"); second.execute("BEGIN;");
            first.execute("UPDATE keys SET id = 10 WHERE id = 1;");
            var failure = assertThrows(QueryExecutionException.class, () -> second.execute("UPDATE keys SET id = 10 WHERE id = 2;"));
            assertTrue(failure.getMessage().contains("PRIMARY KEY"));
            second.execute("ROLLBACK;"); first.execute("COMMIT;");
            assertEquals(2, first.execute("SELECT * FROM keys;").getRows().size());
        }
    }

    @Test void waitingWriterDoesNotHoldTheLatchNeededByRollback() throws Exception {
        var manager = new DatabaseManager(directory);
        try (var first = session();
             var waiting = new QueryExecutor(manager, new StorageQueryDataSource(manager), java.time.Duration.ofSeconds(5))) {
            fixture(first); use(waiting); first.execute("BEGIN;");
            first.execute("UPDATE users SET name = 'rolled-back' WHERE id = 1;");
            var pool = Executors.newSingleThreadExecutor();
            try {
                var future = pool.submit(() -> waiting.execute("UPDATE users SET name = 'after-wait' WHERE id = 1;"));
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
                while (com.yekdb.concurrency.LockManagerRegistry.global().snapshot().getWaitingRequestCount() == 0
                        && System.nanoTime() < deadline) Thread.sleep(5);
                assertTrue(com.yekdb.concurrency.LockManagerRegistry.global().snapshot().getWaitingRequestCount() > 0);
                first.execute("ROLLBACK;");
                assertTrue(future.get(5, TimeUnit.SECONDS).isSuccess());
                assertEquals("after-wait", value(first));
            } finally { pool.shutdownNow(); }
        }
    }

    @Test void vacuumReusesDetachedSlotsWithoutGrowingTheDataFile() throws Exception {
        try (var executor = session()) {
            fixture(executor);
            Path file = directory.resolve("mvcc_db/users.data");
            long initial = java.nio.file.Files.size(file);
            for (int i = 0; i < 35; i++) {
                executor.execute("UPDATE users SET name = 'cycle-" + i + "' WHERE id = 1;");
                executor.execute("VACUUM users;");
            }
            assertEquals(initial, java.nio.file.Files.size(file));
            assertEquals("cycle-34", value(executor));
        }
    }

    @Test void largeLegacyRowsMigrateWithoutGrowingTheirOriginalPage() {
        try (var executor = session()) {
            executor.execute("CREATE DATABASE mvcc_db;"); use(executor);
            executor.execute("CREATE TABLE users (id INT, name STRING);");
            String text = "x".repeat(3900);
            executor.execute("INSERT INTO users (id, name) VALUES (1, '" + text + "');");
            new TransactionManager().enableMvcc(directory.resolve("mvcc_db")); use(executor);
            executor.execute("UPDATE users SET name = 'small' WHERE id = 1;");
            assertEquals("small", value(executor));
        }
    }

    @Test void schemaChangesCannotDestroyAPinnedSnapshot() {
        try (var first = session(); var second = session()) {
            fixture(first); use(second); repeatable(first);
            assertThrows(QueryExecutionException.class, () -> second.execute("DROP TABLE users;"));
            assertEquals("old", value(first)); first.execute("COMMIT;");
            assertTrue(second.execute("DROP TABLE users;").isSuccess());
        }
    }

    @Test void readOnlyTransactionCannotCreateVersions() {
        try (var executor = session()) {
            fixture(executor); executor.execute("BEGIN READ ONLY;");
            assertThrows(QueryExecutionException.class, () -> executor.execute("UPDATE users SET name = 'blocked';"));
            assertEquals("old", value(executor)); executor.execute("ROLLBACK;");
        }
    }

    @Test void transactionActiveAtSnapshotRemainsInvisibleAfterItsCommit() {
        try (var reader = session(); var writer = session()) {
            fixture(reader); use(writer); writer.execute("BEGIN;");
            writer.execute("UPDATE users SET name = 'late-commit' WHERE id = 1;");
            repeatable(reader); assertEquals("old", value(reader));
            writer.execute("COMMIT;"); assertEquals("old", value(reader));
            reader.execute("COMMIT;"); assertEquals("late-commit", value(reader));
        }
    }

    @Test void explicitReaderThreadKeepsItsOwnSessionSnapshot() throws Exception {
        try (var writer = session()) {
            fixture(writer);
            var ready = new CountDownLatch(1); var committed = new CountDownLatch(1);
            var failure = new java.util.concurrent.atomic.AtomicReference<Throwable>();
            Thread readerThread = new Thread(() -> {
                try (var reader = session()) {
                    use(reader); repeatable(reader); assertEquals("old", value(reader)); ready.countDown();
                    assertTrue(committed.await(5, TimeUnit.SECONDS));
                    assertEquals("old", value(reader)); reader.execute("COMMIT;");
                    assertEquals("from-main-thread", value(reader));
                } catch (Throwable error) { failure.set(error); ready.countDown(); }
            }, "mvcc-snapshot-reader");
            readerThread.start();
            try {
                assertTrue(ready.await(5, TimeUnit.SECONDS));
                writer.execute("UPDATE users SET name = 'from-main-thread' WHERE id = 1;");
            } finally { committed.countDown(); readerThread.join(5000); }
            assertFalse(readerThread.isAlive()); assertNull(failure.get(), () -> String.valueOf(failure.get()));
        }
    }
    @Test void snapshotPreventsInsertAndDeletePhantoms() {
        try (var reader = session(); var writer = session()) {
            fixture(reader); use(writer); repeatable(reader);
            writer.execute("DELETE FROM users WHERE id = 1;");
            writer.execute("INSERT INTO users (id, name) VALUES (2, 'phantom');");
            assertEquals(1, reader.execute("SELECT * FROM users;").getRows().size());
            assertEquals("old", value(reader));
            writer.execute("VACUUM users;"); assertEquals("old", value(reader));
            reader.execute("COMMIT;");
            assertEquals(2, reader.execute("SELECT id FROM users;").getRows().getFirst().getValue(0));
        }
    }

    @Test void differentRowWritesCanProduceWriteSkew() {
        try (var a = session(); var b = session()) {
            fixture(a); use(b);
            a.execute("INSERT INTO users (id, name) VALUES (2, 'old');");
            repeatable(a); repeatable(b);
            assertEquals(2, a.execute("SELECT * FROM users WHERE name = 'old';").getRows().size());
            assertEquals(2, b.execute("SELECT * FROM users WHERE name = 'old';").getRows().size());
            a.execute("UPDATE users SET name = 'off' WHERE id = 1;"); a.execute("COMMIT;");
            b.execute("UPDATE users SET name = 'off' WHERE id = 2;"); b.execute("COMMIT;");
            assertTrue(a.execute("SELECT * FROM users WHERE name = 'old';").getRows().isEmpty());
        }
    }

    @Test void conflictRollsBackEarlierWritesAndReleasesLocks() {
        try (var a = session(); var b = session()) {
            fixture(a); use(b);
            a.execute("INSERT INTO users (id, name) VALUES (2, 'old');");
            repeatable(a); repeatable(b);
            b.execute("UPDATE users SET name = 'undo-me' WHERE id = 2;");
            a.execute("UPDATE users SET name = 'winner' WHERE id = 1;"); a.execute("COMMIT;");
            assertThrows(QueryExecutionException.class, () -> b.execute("DELETE FROM users WHERE id = 1;"));
            assertThrows(QueryExecutionException.class, () -> b.execute("COMMIT;"));
            assertEquals("old", a.execute("SELECT name FROM users WHERE id = 2;").getRows().getFirst().getValue(0));
            a.execute("UPDATE users SET name = 'unlocked' WHERE id = 2;");
            assertEquals("winner", value(a));
        }
    }    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"UPDATE,UPDATE", "UPDATE,DELETE", "DELETE,UPDATE", "DELETE,DELETE"})
    void committedRowChangeAbortsStaleWriter(String first, String second) {
        try (var a = session(); var b = session()) {
            fixture(a); use(b); repeatable(a); repeatable(b);
            a.execute(first.equals("DELETE") ? "DELETE FROM users WHERE id = 1;" : "UPDATE users SET name = 'winner' WHERE id = 1;");
            a.execute("COMMIT;");
            assertThrows(QueryExecutionException.class, () -> b.execute(second.equals("DELETE") ? "DELETE FROM users WHERE id = 1;" : "UPDATE users SET name = 'lost' WHERE id = 1;"));
            assertThrows(QueryExecutionException.class, () -> b.execute("COMMIT;"));
            assertEquals(first.equals("DELETE") ? 0 : 1, a.execute("SELECT * FROM users;").getRows().size());
        }
    }    @Test void historicalJoinUsesTheSameSnapshotOnBothInputs() {
        try (var reader = session(); var writer = session()) {
            fixture(reader); use(writer);
            reader.execute("CREATE TABLE labels (id INT, label STRING);");
            reader.execute("INSERT INTO labels (id, label) VALUES (1, 'before');");
            repeatable(reader);
            writer.execute("UPDATE users SET name = 'after' WHERE id = 1;");
            writer.execute("UPDATE labels SET label = 'after' WHERE id = 1;");
            var rows = reader.execute("SELECT users.name, labels.label FROM users INNER JOIN labels ON users.id = labels.id;").getRows();
            assertEquals(1, rows.size());
            assertEquals("old", rows.getFirst().getValue(0));
            assertEquals("before", rows.getFirst().getValue(1));
            reader.execute("COMMIT;");
        }
    }

    @Test void concurrentVacuumCannotInvalidatePinnedHistory() throws Exception {
        try (var reader = session(); var writer = session()) {
            fixture(reader); use(writer); repeatable(reader);
            var ready = new CountDownLatch(1); var done = new CountDownLatch(1);
            try (var pool = Executors.newSingleThreadExecutor()) {
                var work = pool.submit(() -> {
                    ready.countDown();
                    try {
                        for (int i = 0; i < 10; i++) {
                            writer.execute("UPDATE users SET name = 'new-" + i + "' WHERE id = 1;");
                            writer.execute("VACUUM users;");
                        }
                    } finally { done.countDown(); }
                });
                assertTrue(ready.await(5, TimeUnit.SECONDS));
                for (int i = 0; i < 10; i++) assertEquals("old", value(reader));
                assertTrue(done.await(10, TimeUnit.SECONDS)); work.get(5, TimeUnit.SECONDS);
            }
            assertEquals("old", value(reader)); reader.execute("COMMIT;");
            writer.execute("VACUUM users;"); assertEquals("new-9", value(reader));
        }
    }}
