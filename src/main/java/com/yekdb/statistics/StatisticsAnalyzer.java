package com.yekdb.statistics;

import com.yekdb.index.Index;
import com.yekdb.storage.record.Row;
import com.yekdb.storage.table.Column;
import com.yekdb.storage.table.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Computes exact V1 table statistics and small equi-depth histograms. */
public final class StatisticsAnalyzer {
    public static final int DEFAULT_HISTOGRAM_BUCKETS = 10;

    public TableStatistics analyze(
            Table table,
            List<Row> rows,
            List<Index<?>> indexes
    ) {
        Objects.requireNonNull(table, "Table cannot be null.");
        Objects.requireNonNull(rows, "Rows cannot be null.");
        Objects.requireNonNull(indexes, "Indexes cannot be null.");

        List<ColumnStatistics> columnStatistics = new ArrayList<>();
        List<Column> columns = table.getColumns();
        for (Row row : rows) {
            if (row == null || row.size() != columns.size()) {
                throw new IllegalStateException(
                        "Stored row width does not match table schema: " + table.getTableName());
            }
        }

        for (int columnIndex = 0; columnIndex < columns.size(); columnIndex++) {
            Column column = columns.get(columnIndex);
            List<Object> nonNullValues = new ArrayList<>();
            long nullCount = 0;
            for (Row row : rows) {
                Object value = row.getValue(columnIndex);
                if (value == null) {
                    nullCount++;
                } else {
                    nonNullValues.add(value);
                }
            }

            nonNullValues.sort(StatisticsAnalyzer::compareValues);
            Set<Object> distinctValues = new HashSet<>(nonNullValues);
            double nullFraction = rows.isEmpty()
                    ? 0.0
                    : (double) nullCount / rows.size();

            columnStatistics.add(new ColumnStatistics(
                    column.getName(),
                    column.getDataType(),
                    nullCount,
                    nullFraction,
                    distinctValues.size(),
                    nonNullValues.isEmpty() ? null : nonNullValues.get(0),
                    nonNullValues.isEmpty() ? null : nonNullValues.get(nonNullValues.size() - 1),
                    buildHistogram(nonNullValues, DEFAULT_HISTOGRAM_BUCKETS)
            ));
        }

        List<IndexStatistics> indexStatistics = indexes.stream()
                .map(index -> {
                    long distinctKeys = index.size();
                    long indexedRows = index.pointerCount();
                    double selectivity = indexedRows == 0
                            ? 0.0
                            : (double) distinctKeys / indexedRows;
                    return new IndexStatistics(
                            index.getMetadata().getIndexName(),
                            index.getMetadata().getColumnName(),
                            distinctKeys,
                            indexedRows,
                            selectivity
                    );
                })
                .toList();

        return new TableStatistics(
                table.getTableName(),
                rows.size(),
                Instant.now(),
                columnStatistics,
                indexStatistics
        );
    }

    static List<HistogramBucket> buildHistogram(List<Object> sortedValues, int maximumBuckets) {
        if (sortedValues.isEmpty()) {
            return List.of();
        }
        if (maximumBuckets <= 0) {
            throw new IllegalArgumentException("Maximum bucket count must be positive.");
        }

        int bucketSize = (int) Math.ceil((double) sortedValues.size() / maximumBuckets);
        List<HistogramBucket> buckets = new ArrayList<>();
        for (int start = 0; start < sortedValues.size(); start += bucketSize) {
            int end = Math.min(start + bucketSize, sortedValues.size());
            List<Object> values = sortedValues.subList(start, end);
            buckets.add(new HistogramBucket(
                    values.get(0),
                    values.get(values.size() - 1),
                    values.size(),
                    new HashSet<>(values).size()
            ));
        }
        return List.copyOf(buckets);
    }

    private static int compareValues(Object left, Object right) {
        if (left instanceof Number leftNumber && right instanceof Number rightNumber) {
            return new BigDecimal(leftNumber.toString())
                    .compareTo(new BigDecimal(rightNumber.toString()));
        }
        if (left.getClass().equals(right.getClass()) && left instanceof Comparable<?> comparable) {
            @SuppressWarnings("unchecked")
            Comparable<Object> typed = (Comparable<Object>) comparable;
            return typed.compareTo(right);
        }
        return Comparator.comparing(Object::toString).compare(left, right);
    }
}
