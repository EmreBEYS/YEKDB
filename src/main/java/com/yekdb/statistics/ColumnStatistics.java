package com.yekdb.statistics;

import com.yekdb.storage.table.DataType;

import java.util.List;
import java.util.Objects;

public record ColumnStatistics(
        String columnName,
        DataType dataType,
        long nullCount,
        double nullFraction,
        long distinctCount,
        Object minimum,
        Object maximum,
        List<HistogramBucket> histogram
) {
    public ColumnStatistics {
        if (columnName == null || columnName.isBlank()) {
            throw new IllegalArgumentException("Column name cannot be blank.");
        }
        Objects.requireNonNull(dataType, "Data type cannot be null.");
        Objects.requireNonNull(histogram, "Histogram cannot be null.");
        if (nullCount < 0 || distinctCount < 0
                || !Double.isFinite(nullFraction)
                || nullFraction < 0.0 || nullFraction > 1.0) {
            throw new IllegalArgumentException("Invalid column statistic counts.");
        }
        columnName = columnName.trim();
        histogram = List.copyOf(histogram);
    }
}
