package com.yekdb.storage.record;

/** Immutable free-space information for one record page. */
public record PageSpaceInfo(
        int pageId,
        int freeBytes,
        int reclaimableBytes,
        int activeRecordCount,
        int deletedRecordCount
) {
    public int reusableBytes() {
        return freeBytes
                + reclaimableBytes
                + deletedRecordCount * RecordSerializer.HEADER_SIZE;
    }

    public boolean isLogicallyEmpty() {
        return activeRecordCount == 0;
    }
}
