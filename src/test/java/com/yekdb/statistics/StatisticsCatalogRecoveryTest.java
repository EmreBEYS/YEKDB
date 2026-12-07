package com.yekdb.statistics;

import com.yekdb.storage.table.DataType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StatisticsCatalogRecoveryTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void shouldPersistAndReloadStatistics() {
        StatisticsCatalog catalog = new StatisticsCatalog(temporaryDirectory);
        catalog.put(sampleStatistics());

        StatisticsCatalog reopened = new StatisticsCatalog(temporaryDirectory);
        TableStatistics result = reopened.find("EVENTS").orElseThrow();

        assertEquals(3, result.rowCount());
        assertEquals(1, result.columns().get(0).nullCount());
        assertTrue(Files.isRegularFile(reopened.getCatalogPath()));
        assertTrue(Files.isRegularFile(reopened.getWalPath()));
    }

    @Test
    void shouldRedoCompleteUncommittedWalImageWhenCatalogIsMissing() throws Exception {
        StatisticsCatalog catalog = new StatisticsCatalog(temporaryDirectory);
        catalog.put(sampleStatistics());

        byte[] wal = Files.readAllBytes(catalog.getWalPath());
        Files.write(catalog.getWalPath(), Arrays.copyOf(wal, wal.length - 1));
        Files.delete(catalog.getCatalogPath());

        StatisticsCatalog recovered = new StatisticsCatalog(temporaryDirectory);

        assertEquals(3, recovered.find("events").orElseThrow().rowCount());
        assertTrue(Files.isRegularFile(recovered.getCatalogPath()));
        assertEquals(wal.length, Files.size(recovered.getWalPath()));
    }

    @Test
    void shouldRejectCompleteWalWithInvalidChecksum() throws Exception {
        StatisticsCatalog catalog = new StatisticsCatalog(temporaryDirectory);
        catalog.put(sampleStatistics());

        byte[] wal = Files.readAllBytes(catalog.getWalPath());
        wal[wal.length - 2] ^= 0x01;
        Files.write(catalog.getWalPath(), wal);

        assertThrows(
                StatisticsPersistenceException.class,
                () -> new StatisticsCatalog(temporaryDirectory)
        );
    }

    private TableStatistics sampleStatistics() {
        return new TableStatistics(
                "events",
                3,
                Instant.parse("2026-12-07T10:15:30Z"),
                List.of(new ColumnStatistics(
                        "category",
                        DataType.STRING,
                        1,
                        1.0 / 3.0,
                        2,
                        "a",
                        "b",
                        List.of(new HistogramBucket("a", "b", 2, 2))
                )),
                List.of(new IndexStatistics(
                        "idx_category", "category", 2, 2, 1.0))
        );
    }
}
