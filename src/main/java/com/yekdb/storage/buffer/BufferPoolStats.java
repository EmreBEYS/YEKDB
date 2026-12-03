package com.yekdb.storage.buffer;

/** Immutable buffer-pool and physical page-I/O counters. */
public record BufferPoolStats(
        long cacheHits,
        long cacheMisses,
        long physicalPageReads,
        long physicalPageWrites,
        long evictions,
        long flushes
) {
    public long requests() {
        return cacheHits + cacheMisses;
    }

    public double hitRatio() {
        return requests() == 0
                ? 0.0
                : (double) cacheHits / requests();
    }
}
