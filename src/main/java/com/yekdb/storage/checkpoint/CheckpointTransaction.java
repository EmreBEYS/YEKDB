package com.yekdb.storage.checkpoint;

/** Checkpoint anindaki aktif transaction WAL zinciri. */
public record CheckpointTransaction(long firstLsn, long lastLsn) {
    public CheckpointTransaction {
        if (firstLsn <= 0 || lastLsn < firstLsn) {
            throw new IllegalArgumentException(
                    "Invalid active transaction LSN chain."
            );
        }
    }
}
