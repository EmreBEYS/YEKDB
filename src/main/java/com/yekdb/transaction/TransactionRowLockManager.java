package com.yekdb.transaction;

import com.yekdb.concurrency.DeadlockDetectedException;
import com.yekdb.concurrency.LockAcquisitionInterruptedException;
import com.yekdb.concurrency.LockConflictException;
import com.yekdb.concurrency.LockHandle;
import com.yekdb.concurrency.LockManager;
import com.yekdb.concurrency.LockManagerRegistry;
import com.yekdb.concurrency.LockMode;
import com.yekdb.concurrency.LockResource;
import com.yekdb.concurrency.LockTimeoutException;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Satir S/X kilitlerini tablo IS/IX kilitleriyle birlikte yonetir.
 *
 * <p>Ayni owner ve tablo icin farkli satir sayisi esige ulastiginda satir
 * kilitleri atomik olarak tablo S/X kilidine yukseltilir. Yukseltilen tablo
 * kilidi transaction tamamlanana ve {@link #releaseAll(String)} cagrilana
 * kadar tutulur.</p>
 */
public final class TransactionRowLockManager {

    public static final int DEFAULT_ESCALATION_THRESHOLD = 16;

    private final LockManager lockManager;
    private final int escalationThreshold;
    private final Map<OwnerTableKey, OwnerTableState> states =
            new HashMap<>();

    public TransactionRowLockManager() {
        this(
                LockManagerRegistry.global(),
                DEFAULT_ESCALATION_THRESHOLD
        );
    }

    public TransactionRowLockManager(int escalationThreshold) {
        this(
                LockManagerRegistry.global(),
                escalationThreshold
        );
    }

    public TransactionRowLockManager(
            LockManager lockManager,
            int escalationThreshold
    ) {
        this.lockManager = Objects.requireNonNull(
                lockManager,
                "LockManager cannot be null."
        );

        if (escalationThreshold <= 0) {
            throw new IllegalArgumentException(
                    "EscalationThreshold must be positive."
            );
        }

        this.escalationThreshold = escalationThreshold;
    }

    public TransactionRowLock acquireShared(
            Path databasePath,
            String tableName,
            long rowId,
            String ownerId
    ) {
        return acquire(
                databasePath,
                tableName,
                rowId,
                ownerId,
                LockMode.SHARED,
                null
        );
    }

    public TransactionRowLock acquireShared(
            Path databasePath,
            String tableName,
            long rowId,
            String ownerId,
            Duration timeout
    ) {
        return acquire(
                databasePath,
                tableName,
                rowId,
                ownerId,
                LockMode.SHARED,
                requireTimeout(timeout)
        );
    }

    public TransactionRowLock acquireExclusive(
            Path databasePath,
            String tableName,
            long rowId,
            String ownerId
    ) {
        return acquire(
                databasePath,
                tableName,
                rowId,
                ownerId,
                LockMode.EXCLUSIVE,
                null
        );
    }

    public synchronized void acquireWriteIntent(
            Path databasePath,
            String tableName,
            String ownerId,
            Duration timeout
    ) {
        Duration validatedTimeout = timeout == null
                ? null
                : requireTimeout(timeout);
        LockResource tableResource = LockResource.table(
                databasePath,
                tableName
        );
        OwnerTableKey key = new OwnerTableKey(
                normalizeOwnerId(ownerId),
                tableResource
        );
        OwnerTableState state = states.computeIfAbsent(
                key,
                ignored -> new OwnerTableState()
        );

        if (state.baseIntentionHandle != null
                || state.escalatedMode != null) {
            return;
        }

        try {
            state.baseIntentionHandle = acquireHandle(
                    tableResource,
                    LockMode.INTENTION_EXCLUSIVE,
                    key.ownerId(),
                    validatedTimeout
            );
        } catch (RuntimeException exception) {
            if (state.isEmpty()) {
                states.remove(key, state);
            }
            throw translate(exception, tableName, LockMode.INTENTION_EXCLUSIVE);
        }
    }

    public TransactionRowLock acquireExclusive(
            Path databasePath,
            String tableName,
            long rowId,
            String ownerId,
            Duration timeout
    ) {
        return acquire(
                databasePath,
                tableName,
                rowId,
                ownerId,
                LockMode.EXCLUSIVE,
                requireTimeout(timeout)
        );
    }

    public synchronized void releaseAll(String ownerId) {
        String normalizedOwnerId = normalizeOwnerId(ownerId);
        List<OwnerTableKey> keys = states.keySet()
                .stream()
                .filter(key -> key.ownerId().equals(normalizedOwnerId))
                .toList();

        for (OwnerTableKey key : keys) {
            OwnerTableState state = states.remove(key);
            if (state != null) {
                state.closeAll();
            }
        }
    }

    public synchronized int getTrackedRowLockCount(
            Path databasePath,
            String tableName,
            String ownerId
    ) {
        OwnerTableState state = states.get(key(
                databasePath,
                tableName,
                ownerId
        ));
        return state == null ? 0 : state.leases.size();
    }

    public synchronized Optional<LockMode> getEscalatedMode(
            Path databasePath,
            String tableName,
            String ownerId
    ) {
        OwnerTableState state = states.get(key(
                databasePath,
                tableName,
                ownerId
        ));
        return state == null
                ? Optional.empty()
                : Optional.ofNullable(state.escalatedMode);
    }

    private synchronized TransactionRowLock acquire(
            Path databasePath,
            String tableName,
            long rowId,
            String ownerId,
            LockMode rowMode,
            Duration timeout
    ) {
        LockResource tableResource = LockResource.table(
                databasePath,
                tableName
        );
        LockResource rowResource = LockResource.row(
                databasePath,
                tableName,
                rowId
        );
        OwnerTableKey key = new OwnerTableKey(
                normalizeOwnerId(ownerId),
                tableResource
        );
        OwnerTableState state = states.computeIfAbsent(
                key,
                ignored -> new OwnerTableState()
        );

        try {
            ensureEscalatedModeCovers(
                    key,
                    state,
                    rowMode,
                    timeout
            );

            if (state.escalatedMode != null
                    && state.escalatedMode.covers(rowMode)) {
                return new TransactionRowLock(
                        rowResource,
                        rowMode,
                        () -> { }
                );
            }

            LockMode intentionMode = rowMode == LockMode.SHARED
                    ? LockMode.INTENTION_SHARED
                    : LockMode.INTENTION_EXCLUSIVE;
            LockHandle intentionHandle = acquireHandle(
                    tableResource,
                    intentionMode,
                    key.ownerId(),
                    timeout
            );
            LockHandle rowHandle;

            try {
                rowHandle = acquireHandle(
                        rowResource,
                        rowMode,
                        key.ownerId(),
                        timeout
                );
            } catch (RuntimeException exception) {
                intentionHandle.close();
                throw exception;
            }

            RowLease lease = new RowLease(
                    rowResource,
                    rowMode,
                    intentionHandle,
                    rowHandle
            );
            state.leases.put(lease, lease);

            if (distinctRowCount(state) >= escalationThreshold) {
                escalate(key, state, timeout);
            }

            return new TransactionRowLock(
                    rowResource,
                    rowMode,
                    () -> releaseLease(key, lease)
            );
        } catch (RuntimeException exception) {
            if (state.isEmpty()) {
                states.remove(key, state);
            }
            throw translate(exception, tableName, rowMode);
        }
    }

    private void ensureEscalatedModeCovers(
            OwnerTableKey key,
            OwnerTableState state,
            LockMode rowMode,
            Duration timeout
    ) {
        if (state.escalatedMode == LockMode.SHARED
                && rowMode == LockMode.EXCLUSIVE) {
            LockHandle upgraded = acquireHandle(
                    key.tableResource(),
                    LockMode.EXCLUSIVE,
                    key.ownerId(),
                    timeout
            );
            state.escalatedHandle.close();
            state.escalatedHandle = upgraded;
            state.escalatedMode = LockMode.EXCLUSIVE;
        }
    }

    private void escalate(
            OwnerTableKey key,
            OwnerTableState state,
            Duration timeout
    ) {
        LockMode targetMode = state.leases.keySet()
                .stream()
                .anyMatch(lease -> lease.rowMode == LockMode.EXCLUSIVE)
                ? LockMode.EXCLUSIVE
                : LockMode.SHARED;

        if (state.escalatedMode != null
                && state.escalatedMode.covers(targetMode)) {
            return;
        }

        LockHandle tableHandle = acquireHandle(
                key.tableResource(),
                targetMode,
                key.ownerId(),
                timeout
        );

        if (state.escalatedHandle != null) {
            state.escalatedHandle.close();
        }

        state.escalatedHandle = tableHandle;
        state.escalatedMode = targetMode;
        new ArrayList<>(state.leases.keySet())
                .forEach(RowLease::close);
        state.leases.clear();
        if (state.baseIntentionHandle != null) {
            state.baseIntentionHandle.close();
            state.baseIntentionHandle = null;
        }
    }

    private synchronized void releaseLease(
            OwnerTableKey key,
            RowLease lease
    ) {
        OwnerTableState state = states.get(key);
        if (state == null) {
            lease.close();
            return;
        }

        state.leases.remove(lease);
        lease.close();

        if (state.isEmpty()) {
            states.remove(key);
        }
    }

    private int distinctRowCount(OwnerTableState state) {
        return (int) state.leases.keySet()
                .stream()
                .map(lease -> lease.rowResource)
                .distinct()
                .count();
    }

    private LockHandle acquireHandle(
            LockResource resource,
            LockMode mode,
            String ownerId,
            Duration timeout
    ) {
        if (timeout == null) {
            return lockManager.acquire(resource, mode, ownerId);
        }
        return lockManager.acquire(resource, mode, ownerId, timeout);
    }

    private RuntimeException translate(
            RuntimeException exception,
            String tableName,
            LockMode requestedMode
    ) {
        if (exception instanceof TransactionLockException) {
            return exception;
        }
        if (exception instanceof DeadlockDetectedException deadlock) {
            return new TransactionDeadlockException(
                    tableName,
                    requestedMode,
                    deadlock
            );
        }
        if (exception instanceof LockTimeoutException timeout) {
            return new TransactionLockTimeoutException(
                    tableName,
                    requestedMode,
                    timeout.getTimeout(),
                    timeout
            );
        }
        if (exception instanceof LockAcquisitionInterruptedException interrupted) {
            return new TransactionLockInterruptedException(
                    tableName,
                    requestedMode,
                    interrupted
            );
        }
        if (exception instanceof LockConflictException) {
            return new TransactionLockException(
                    "Row is locked by another active transaction in table: "
                            + tableName
            );
        }
        return exception;
    }

    private OwnerTableKey key(
            Path databasePath,
            String tableName,
            String ownerId
    ) {
        return new OwnerTableKey(
                normalizeOwnerId(ownerId),
                LockResource.table(databasePath, tableName)
        );
    }

    private Duration requireTimeout(Duration timeout) {
        Objects.requireNonNull(timeout, "Timeout cannot be null.");
        if (timeout.isNegative()) {
            throw new IllegalArgumentException("Timeout cannot be negative.");
        }
        return timeout;
    }

    private String normalizeOwnerId(String ownerId) {
        Objects.requireNonNull(ownerId, "OwnerId cannot be null.");
        if (ownerId.isBlank()) {
            throw new IllegalArgumentException("OwnerId cannot be blank.");
        }
        return ownerId.trim().toLowerCase(Locale.ROOT);
    }

    private record OwnerTableKey(
            String ownerId,
            LockResource tableResource
    ) {
    }

    private static final class OwnerTableState {
        private final Map<RowLease, RowLease> leases =
                new LinkedHashMap<>();
        private LockHandle escalatedHandle;
        private LockMode escalatedMode;
        private LockHandle baseIntentionHandle;

        private boolean isEmpty() {
            return leases.isEmpty()
                    && escalatedHandle == null
                    && baseIntentionHandle == null;
        }

        private void closeAll() {
            new ArrayList<>(leases.keySet())
                    .forEach(RowLease::close);
            leases.clear();

            if (baseIntentionHandle != null) {
                baseIntentionHandle.close();
                baseIntentionHandle = null;
            }

            if (escalatedHandle != null) {
                escalatedHandle.close();
                escalatedHandle = null;
                escalatedMode = null;
            }
        }
    }

    private static final class RowLease {
        private final LockResource rowResource;
        private final LockMode rowMode;
        private final LockHandle intentionHandle;
        private final LockHandle rowHandle;
        private boolean closed;

        private RowLease(
                LockResource rowResource,
                LockMode rowMode,
                LockHandle intentionHandle,
                LockHandle rowHandle
        ) {
            this.rowResource = rowResource;
            this.rowMode = rowMode;
            this.intentionHandle = intentionHandle;
            this.rowHandle = rowHandle;
        }

        private void close() {
            if (closed) {
                return;
            }
            closed = true;
            rowHandle.close();
            intentionHandle.close();
        }
    }
}
