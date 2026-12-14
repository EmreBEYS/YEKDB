package com.yekdb.transaction;

import java.util.Set;

/** Immutable repeatable-read snapshot; the upper bound is exclusive. */
public record MvccSnapshot(long transactionId, long upperBound, Set<Long> activeTransactionIds) {
    public MvccSnapshot {
        if (transactionId < 0 || upperBound <= 0) throw new IllegalArgumentException("Invalid snapshot bounds");
        activeTransactionIds = Set.copyOf(activeTransactionIds);
    }

    public boolean includes(long xid) {
        return xid == 0 || xid == transactionId
                || (xid < upperBound && !activeTransactionIds.contains(xid));
    }
}
