package com.yekdb.statistics;

import com.yekdb.index.Index;
import com.yekdb.index.IndexManager;
import com.yekdb.index.IndexType;
import com.yekdb.index.RecordPointer;
import com.yekdb.storage.record.Row;
import com.yekdb.storage.table.Column;
import com.yekdb.storage.table.DataType;
import com.yekdb.storage.table.Table;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class StatisticsAnalyzerTest {

    @Test
    void shouldMeasureRowsNullsDistinctBoundsHistogramAndIndexSelectivity() {
        Table table = new Table("events", List.of(
                new Column("id", DataType.INT),
                new Column("category", DataType.STRING)
        ));
        List<Row> rows = List.of(
                new Row(Arrays.asList(3, "b")),
                new Row(Arrays.asList(1, "a")),
                new Row(Arrays.asList(2, "a")),
                new Row(Arrays.asList(4, null))
        );

        IndexManager indexManager = new IndexManager();
        Index<String> index = indexManager.createIndex(
                "idx_category", "analytics", "events", "category", IndexType.NON_UNIQUE);
        index.insert("a", new RecordPointer(1, 0));
        index.insert("a", new RecordPointer(1, 1));
        index.insert("b", new RecordPointer(1, 2));

        TableStatistics result = new StatisticsAnalyzer().analyze(
                table, rows, List.of(index));

        assertEquals(4, result.rowCount());
        ColumnStatistics id = result.columns().get(0);
        assertEquals(0, id.nullCount());
        assertEquals(4, id.distinctCount());
        assertEquals(1, id.minimum());
        assertEquals(4, id.maximum());
        assertEquals(4, id.histogram().size());

        ColumnStatistics category = result.columns().get(1);
        assertEquals(1, category.nullCount());
        assertEquals(0.25, category.nullFraction());
        assertEquals(2, category.distinctCount());
        assertEquals("a", category.minimum());
        assertEquals("b", category.maximum());

        IndexStatistics indexStatistics = result.indexes().get(0);
        assertEquals(2, indexStatistics.distinctKeyCount());
        assertEquals(3, indexStatistics.indexedRowCount());
        assertEquals(2.0 / 3.0, indexStatistics.selectivity(), 0.000001);
    }
}
