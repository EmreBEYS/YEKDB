package com.yekdb.transaction;

import java.util.Set;
import java.time.Instant;

/** Immutable repeatable-read snapshot; the upper bound is exclusive. */
public record MvccSnapshot(long transactionId, long upperBound, Set<Long> activeTransactionIds, long snapshotId, Instant createdAt) {
    private static final java.util.concurrent.atomic.AtomicLong IDS = new java.util.concurrent.atomic.AtomicLong();

    public MvccSnapshot(long transactionId, long upperBound, Set<Long> activeTransactionIds) {
        this(transactionId, upperBound, activeTransactionIds, IDS.incrementAndGet(), Instant.now());
    }
    public MvccSnapshot {
        if (transactionId < 0 || upperBound <= 0) throw new IllegalArgumentException("Invalid snapshot bounds");
        java.util.Objects.requireNonNull(createdAt, "createdAt"); activeTransactionIds = Set.copyOf(activeTransactionIds);
    }

    public boolean includes(long xid) {
        return xid == 0 || xid == transactionId
                || (xid < upperBound && !activeTransactionIds.contains(xid));
    }
}
