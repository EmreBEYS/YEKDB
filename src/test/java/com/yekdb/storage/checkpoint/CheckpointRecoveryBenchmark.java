package com.yekdb.storage.checkpoint;

import com.yekdb.storage.StorageEngine;
import com.yekdb.storage.record.page.Page;
import com.yekdb.storage.record.page.PageType;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Tekrarlanabilir checkpoint oncesi/sonrasi recovery olcumu. */
public final class CheckpointRecoveryBenchmark {

    private static final int UPDATES = 128;
    private static final int ITERATIONS = 7;

    private CheckpointRecoveryBenchmark() {
    }

    public static void main(String[] arguments) throws Exception {
        Path root = Files.createTempDirectory("yekdb-checkpoint-benchmark-");
        List<Sample> before = new ArrayList<>();
        List<Sample> after = new ArrayList<>();
        try {
            for (int iteration = 0; iteration < ITERATIONS; iteration++) {
                if (iteration % 2 == 0) {
                    before.add(run(root, iteration, false));
                    after.add(run(root, iteration, true));
                } else {
                    after.add(run(root, iteration, true));
                    before.add(run(root, iteration, false));
                }
            }

            Sample beforeMedian = median(before);
            Sample afterMedian = median(after);
            double scanReduction = 100.0
                    * (beforeMedian.records - afterMedian.records)
                    / beforeMedian.records;
            double timeReduction = 100.0
                    * (beforeMedian.nanos - afterMedian.nanos)
                    / beforeMedian.nanos;

            System.out.printf("workload_updates=%d%n", UPDATES);
            System.out.printf("iterations=%d%n", ITERATIONS);
            System.out.printf("before_records_median=%d%n", beforeMedian.records);
            System.out.printf("after_records_median=%d%n", afterMedian.records);
            System.out.printf("before_recovery_ms_median=%.3f%n", beforeMedian.nanos / 1_000_000.0);
            System.out.printf("after_recovery_ms_median=%.3f%n", afterMedian.nanos / 1_000_000.0);
            System.out.printf("scan_reduction_percent=%.3f%n", scanReduction);
            System.out.printf("time_reduction_percent=%.3f%n", timeReduction);
        } finally {
            if (Files.exists(root)) {
                try (var paths = Files.walk(root)) {
                    for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                        Files.deleteIfExists(path);
                    }
                }
            }
        }
    }

    private static Sample run(
            Path root,
            int iteration,
            boolean checkpoint
    ) throws Exception {
        Path dataPath = root.resolve(
                (checkpoint ? "after-" : "before-")
                        + iteration
                        + ".ydb"
        );
        StorageEngine writer = new StorageEngine(
                dataPath,
                CheckpointConfig.disabled()
        );
        writer.initialize();
        for (int update = 0; update < UPDATES; update++) {
            writer.writePage(page((byte) update));
        }
        if (checkpoint) {
            writer.checkpoint();
        }
        writer.shutdown();

        StorageEngine recovery = new StorageEngine(
                dataPath,
                CheckpointConfig.disabled()
        );
        long started = System.nanoTime();
        recovery.initialize();
        long elapsed = System.nanoTime() - started;
        int records = recovery.getLastRecoveryResult().analyzedRecords();
        recovery.shutdown();
        return new Sample(records, elapsed);
    }

    private static Sample median(List<Sample> samples) {
        List<Sample> ordered = samples.stream()
                .sorted(Comparator.comparingLong(Sample::nanos))
                .toList();
        return ordered.get(ordered.size() / 2);
    }

    private static Page page(byte marker) {
        Page page = new Page(0, PageType.DATA);
        page.getPayload()[0] = marker;
        page.getHeader().setUsedBytes(1);
        page.getHeader().setRecordCount(1);
        return page;
    }

    private record Sample(int records, long nanos) {
    }
}
