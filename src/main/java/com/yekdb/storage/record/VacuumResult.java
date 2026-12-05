package com.yekdb.storage.record;

/** Result of a safe, slot-preserving table vacuum. */
public record VacuumResult(
        int scannedPages,
        int emptyPages,
        int compactedRecords,
        long reclaimedBytes
) {
}
