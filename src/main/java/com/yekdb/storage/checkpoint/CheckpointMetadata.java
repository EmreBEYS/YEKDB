package com.yekdb.storage.checkpoint;

import java.util.Map;

/** Kalici checkpoint snapshot'i. */
public record CheckpointMetadata(
        long createdAtMillis,
        long checkpointLsn,
        long safeWalLsn,
        long lastTransactionId,
        Map<Long, CheckpointTransaction> activeTransactions,
        Map<Integer, Long> dirtyPages
) {
    public CheckpointMetadata {
        if (createdAtMillis < 0
                || checkpointLsn <= 0
                || safeWalLsn <= 0
                || safeWalLsn > checkpointLsn
                || lastTransactionId < 0) {
            throw new IllegalArgumentException(
                    "Invalid checkpoint metadata boundary."
            );
        }
        activeTransactions = Map.copyOf(activeTransactions);
        dirtyPages = Map.copyOf(dirtyPages);
        activeTransactions.forEach((transactionId, transaction) -> {
            if (transactionId <= 0 || transaction == null) {
                throw new IllegalArgumentException(
                        "Invalid active checkpoint transaction."
                );
            }
        });
        dirtyPages.forEach((pageId, recLsn) -> {
            if (pageId < 0 || recLsn == null || recLsn <= 0) {
                throw new IllegalArgumentException(
                        "Invalid dirty page checkpoint entry."
                );
            }
        });
    }
}
