package com.yekdb.statistics;

import java.util.Objects;

/** One equi-depth histogram range. Bounds are inclusive. */
public record HistogramBucket(
        Object lowerBound,
        Object upperBound,
        long rowCount,
        long distinctCount
) {
    public HistogramBucket {
        Objects.requireNonNull(lowerBound, "Lower bound cannot be null.");
        Objects.requireNonNull(upperBound, "Upper bound cannot be null.");
        if (rowCount <= 0 || distinctCount <= 0 || distinctCount > rowCount) {
            throw new IllegalArgumentException("Invalid histogram bucket counts.");
        }
    }
}
