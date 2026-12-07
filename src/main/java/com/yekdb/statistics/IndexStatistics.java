package com.yekdb.statistics;

public record IndexStatistics(
        String indexName,
        String columnName,
        long distinctKeyCount,
        long indexedRowCount,
        double selectivity
) {
    public IndexStatistics {
        if (indexName == null || indexName.isBlank()
                || columnName == null || columnName.isBlank()) {
            throw new IllegalArgumentException("Index and column names cannot be blank.");
        }
        if (distinctKeyCount < 0 || indexedRowCount < 0
                || distinctKeyCount > indexedRowCount
                || !Double.isFinite(selectivity)
                || selectivity < 0.0 || selectivity > 1.0) {
            throw new IllegalArgumentException("Invalid index statistics.");
        }
        indexName = indexName.trim();
        columnName = columnName.trim();
    }
}
