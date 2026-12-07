package com.yekdb.statistics;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

public record TableStatistics(
        String tableName,
        long rowCount,
        Instant analyzedAt,
        List<ColumnStatistics> columns,
        List<IndexStatistics> indexes
) {
    public TableStatistics {
        if (tableName == null || tableName.isBlank()) {
            throw new IllegalArgumentException("Table name cannot be blank.");
        }
        if (rowCount < 0) {
            throw new IllegalArgumentException("Row count cannot be negative.");
        }
        Objects.requireNonNull(analyzedAt, "Analyze timestamp cannot be null.");
        Objects.requireNonNull(columns, "Column statistics cannot be null.");
        Objects.requireNonNull(indexes, "Index statistics cannot be null.");
        tableName = tableName.trim();
        columns = List.copyOf(columns);
        indexes = List.copyOf(indexes);
    }
}
