package com.yekdb.transaction;

import java.util.Objects;
import java.util.function.LongFunction;

/** Uses transaction decisions, never transaction-ID order as a substitute for commit status. */
public final class MvccVisibilityManager {
    private final LongFunction<TransactionStatus> status;

    public MvccVisibilityManager(LongFunction<TransactionStatus> status) {
        this.status = Objects.requireNonNull(status);
    }

    public boolean isVisible(long xmin, long xmax, MvccSnapshot snapshot) {
        return visibleTransaction(xmin, snapshot) && (xmax == 0 || !visibleTransaction(xmax, snapshot));
    }

    private boolean visibleTransaction(long xid, MvccSnapshot snapshot) {
        if (xid == 0) return true; // pre-MVCC committed row
        TransactionStatus decision = status.apply(xid);
        if (xid == snapshot.transactionId()) return decision == TransactionStatus.ACTIVE
                || decision == TransactionStatus.COMMITTED;
        return decision == TransactionStatus.COMMITTED && snapshot.includes(xid);
    }
}
