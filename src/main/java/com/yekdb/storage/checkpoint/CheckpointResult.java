package com.yekdb.storage.checkpoint;

import java.util.Map;

/** Manuel veya otomatik checkpoint sonucunu raporlar. */
public record CheckpointResult(
        long checkpointLsn,
        long safeWalLsn,
        int retainedWalRecords,
        Map<Long, CheckpointTransaction> activeTransactions,
        Map<Integer, Long> flushedDirtyPages,
        boolean automatic
) {
    public CheckpointResult {
        activeTransactions = Map.copyOf(activeTransactions);
        flushedDirtyPages = Map.copyOf(flushedDirtyPages);
    }
}
