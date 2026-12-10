package com.yekdb.transaction;

import com.yekdb.concurrency.DeadlockDetectedException;
import com.yekdb.concurrency.InMemoryLockManager;
import com.yekdb.concurrency.LockHandle;
import com.yekdb.concurrency.LockMode;
import com.yekdb.concurrency.LockResource;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TransactionRowLockManagerTest {

    private static final Path DATABASE = Path.of("build", "row-lock-db");

    @Test
    void shouldAllowConcurrentExclusiveLocksOnDifferentRows() {
        InMemoryLockManager core = new InMemoryLockManager();
        TransactionRowLockManager first = new TransactionRowLockManager(core, 8);
        TransactionRowLockManager second = new TransactionRowLockManager(core, 8);

        first.acquireExclusive(DATABASE, "users", 10, "tx-1");

        assertDoesNotThrow(() ->
                second.acquireExclusive(DATABASE, "users", 11, "tx-2")
        );

        first.releaseAll("tx-1");
        second.releaseAll("tx-2");
        assertEquals(0, core.getActiveResourceCount());
    }

    @Test
    void shouldRejectConflictingExclusiveLockOnSameRow() {
        InMemoryLockManager core = new InMemoryLockManager();
        TransactionRowLockManager first = new TransactionRowLockManager(core, 8);
        TransactionRowLockManager second = new TransactionRowLockManager(core, 8);

        first.acquireExclusive(DATABASE, "users", 10, "tx-1");

        assertThrows(
                TransactionLockException.class,
                () -> second.acquireExclusive(
                        DATABASE,
                        "users",
                        10,
                        "tx-2"
                )
        );

        first.releaseAll("tx-1");
        second.releaseAll("tx-2");
    }

    @Test
    void shouldAllowSharedLocksOnSameRow() {
        InMemoryLockManager core = new InMemoryLockManager();
        TransactionRowLockManager first = new TransactionRowLockManager(core, 8);
        TransactionRowLockManager second = new TransactionRowLockManager(core, 8);

        first.acquireShared(DATABASE, "users", 10, "tx-1");

        assertDoesNotThrow(() ->
                second.acquireShared(DATABASE, "users", 10, "tx-2")
        );

        first.releaseAll("tx-1");
        second.releaseAll("tx-2");
    }

    @Test
    void shouldEscalateAndRetainTableLockUntilTransactionCleanup() {
        InMemoryLockManager core = new InMemoryLockManager();
        TransactionRowLockManager first = new TransactionRowLockManager(core, 2);
        TransactionRowLockManager second = new TransactionRowLockManager(core, 2);

        first.acquireExclusive(DATABASE, "users", 10, "tx-1");
        first.acquireExclusive(DATABASE, "users", 11, "tx-1");

        assertEquals(
                LockMode.EXCLUSIVE,
                first.getEscalatedMode(DATABASE, "users", "tx-1")
                        .orElseThrow()
        );
        assertEquals(
                0,
                first.getTrackedRowLockCount(DATABASE, "users", "tx-1")
        );
        assertThrows(
                TransactionLockException.class,
                () -> second.acquireExclusive(
                        DATABASE,
                        "users",
                        12,
                        "tx-2"
                )
        );

        first.releaseAll("tx-1");
        assertDoesNotThrow(() ->
                second.acquireExclusive(DATABASE, "users", 12, "tx-2")
        );
        second.releaseAll("tx-2");
    }

    @Test
    void shouldRemainCompatibleWithV1TableSharedAndExclusiveLocks() {
        InMemoryLockManager core = new InMemoryLockManager();
        TransactionRowLockManager rows = new TransactionRowLockManager(core, 8);
        LockResource table = LockResource.table(DATABASE, "users");

        try (LockHandle tableShared = core.acquire(
                table,
                LockMode.SHARED,
                "legacy-reader"
        )) {
            assertDoesNotThrow(() ->
                    rows.acquireShared(DATABASE, "users", 1, "row-reader")
            );
            assertThrows(
                    TransactionLockException.class,
                    () -> rows.acquireExclusive(
                            DATABASE,
                            "users",
                            2,
                            "row-writer"
                    )
            );
        }

        rows.releaseAll("row-reader");
        rows.releaseAll("row-writer");

        try (LockHandle tableExclusive = core.acquire(
                table,
                LockMode.EXCLUSIVE,
                "legacy-writer"
        )) {
            assertThrows(
                    TransactionLockException.class,
                    () -> rows.acquireShared(
                            DATABASE,
                            "users",
                            3,
                            "row-reader-2"
                    )
            );
        }
    }

    @Test
    void shouldDetectDeadlockAcrossRowAndTableResources() throws Exception {
        InMemoryLockManager core = new InMemoryLockManager();
        TransactionRowLockManager first = new TransactionRowLockManager(core, 8);
        TransactionRowLockManager second = new TransactionRowLockManager(core, 8);

        first.acquireExclusive(DATABASE, "accounts", 1, "tx-a");
        second.acquireExclusive(DATABASE, "ledger", 2, "tx-b");

        CompletableFuture<TransactionRowLock> waiting =
                CompletableFuture.supplyAsync(() ->
                        first.acquireExclusive(
                                DATABASE,
                                "ledger",
                                2,
                                "tx-a",
                                Duration.ofSeconds(5)
                        )
                );

        waitUntilOwnerIsWaiting(core);

        assertThrows(
                DeadlockDetectedException.class,
                () -> core.acquire(
                        LockResource.table(DATABASE, "accounts"),
                        LockMode.SHARED,
                        "tx-b",
                        Duration.ofSeconds(2)
                )
        );

        second.releaseAll("tx-b");
        assertDoesNotThrow(() -> waiting.get(2, TimeUnit.SECONDS));
        first.releaseAll("tx-a");
        assertEquals(0, core.getActiveResourceCount());
    }

    private void waitUntilOwnerIsWaiting(InMemoryLockManager core)
            throws InterruptedException, ExecutionException {
        CompletableFuture<Void> observed = CompletableFuture.runAsync(() -> {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            while (core.getWaitingOwnerCount() == 0
                    && System.nanoTime() < deadline) {
                Thread.onSpinWait();
            }
            assertTrue(core.getWaitingOwnerCount() > 0);
        });
        observed.get();
    }
}
