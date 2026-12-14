package com.yekdb.transaction;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class MvccTransactionTest {
    @TempDir Path directory;
    private TransactionManager manager() {
        var manager = new TransactionManager(); manager.enableMvcc(directory); return manager;
    }

    @Test void idsAreUniqueAndMonotonicAcrossConcurrentSessions() throws Exception {
        var pool = Executors.newFixedThreadPool(8);
        var ids = ConcurrentHashMap.<Long>newKeySet();
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < 8; i++) futures.add(pool.submit(() -> {
                var session = manager(); long previous = 0;
                for (int j = 0; j < 20; j++) {
                    long id = session.begin().getTransactionId();
                    assertTrue(id > previous); assertTrue(ids.add(id));
                    assertEquals(TransactionStatus.ACTIVE, session.getTransactionStatus(id));
                    previous = id; session.commit();
                    assertEquals(TransactionStatus.COMMITTED, session.getTransactionStatus(id));
                }
            }));
            for (var future : futures) future.get(15, TimeUnit.SECONDS);
            assertEquals(160, ids.size()); assertTrue(manager().getActiveTransactionIds().isEmpty());
        } finally { pool.shutdownNow(); }
    }

    @Test void snapshotCapturesUpperBoundActiveSetAndOwnId() {
        var first = manager(); var second = manager();
        long a = first.begin().getTransactionId();
        long b = second.begin().getTransactionId();
        var snapshot = second.getSnapshot();
        assertEquals(b, snapshot.transactionId());
        assertTrue(snapshot.upperBound() > b);
        assertTrue(snapshot.activeTransactionIds().containsAll(Set.of(a, b)));
        first.commit();
        assertTrue(snapshot.activeTransactionIds().contains(a));
        assertFalse(snapshot.includes(a));
        assertTrue(snapshot.includes(b));
        assertThrows(UnsupportedOperationException.class, () -> snapshot.activeTransactionIds().clear());
        second.rollback(); assertTrue(second.getActiveSnapshots().isEmpty());
    }

    @Test void rollbackIsQueryAbleAndReleasesSnapshotEvenWhenUndoFails() {
        var manager = manager(); long id = manager.begin().getTransactionId();
        manager.registerUndoAction(() -> { throw new IllegalStateException("undo failure"); });
        assertThrows(IllegalStateException.class, manager::rollback);
        assertEquals(TransactionStatus.ROLLED_BACK, manager.getTransactionStatus(id));
        assertFalse(manager.hasActiveTransaction()); assertTrue(manager.getActiveSnapshots().isEmpty());
    }

    @Test void visibilityUsesCommitDecisionAndSnapshotNotOnlyIdOrder() {
        var states = Map.of(1L, TransactionStatus.COMMITTED, 2L, TransactionStatus.ACTIVE,
                3L, TransactionStatus.ROLLED_BACK, 4L, TransactionStatus.COMMITTED,
                8L, TransactionStatus.ACTIVE);
        var visibility = new MvccVisibilityManager(states::get);
        var snapshot = new MvccSnapshot(8, 9, Set.of(2L, 4L, 8L));
        assertTrue(visibility.isVisible(0, 0, snapshot));
        assertTrue(visibility.isVisible(1, 0, snapshot));
        assertTrue(visibility.isVisible(8, 0, snapshot));
        assertFalse(visibility.isVisible(2, 0, snapshot));
        assertFalse(visibility.isVisible(3, 0, snapshot));
        assertFalse(visibility.isVisible(4, 0, snapshot));
        assertFalse(visibility.isVisible(20, 0, snapshot));
        assertFalse(visibility.isVisible(1, 1, snapshot));
        assertFalse(visibility.isVisible(1, 8, snapshot));
        assertTrue(visibility.isVisible(1, 2, snapshot));
        assertTrue(visibility.isVisible(1, 3, snapshot));
        assertTrue(visibility.isVisible(1, 4, snapshot));
    }

    @Test void nullAccessModeDoesNotLeakAnActiveTransaction() {
        var manager = manager();
        assertThrows(NullPointerException.class, () -> manager.begin(null, TransactionIsolationLevel.READ_COMMITTED));
        assertTrue(manager.getActiveTransactionIds().isEmpty());
    }

    @Test void databaseCannotChangeDuringTransaction() {
        var manager = manager(); manager.begin();
        assertThrows(IllegalStateException.class, () -> manager.enableMvcc(directory.resolve("other")));
        manager.rollback();
    }
}
