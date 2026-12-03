package com.yekdb.storage.buffer;

import com.yekdb.storage.StorageEngine;
import com.yekdb.storage.checkpoint.CheckpointConfig;
import com.yekdb.storage.record.page.Page;
import com.yekdb.storage.record.page.PageType;

import java.nio.file.Files;
import java.nio.file.Path;

/** Repeatable page-read workload used by the Sprint 01-04 report. */
public final class BufferPoolDiskAccessBenchmark {

    private BufferPoolDiskAccessBenchmark() {
    }

    public static void main(String[] arguments) throws Exception {
        int pages = 64;
        int workingSet = 8;
        int reads = 10_000;
        Path root = Files.createTempDirectory("yekdb-buffer-benchmark-");
        Path data = root.resolve("benchmark.ydb");
        StorageEngine engine = new StorageEngine(
                data,
                CheckpointConfig.disabled(),
                new BufferPoolConfig(workingSet)
        );
        engine.initialize();
        for (int pageId = 0; pageId < pages; pageId++) {
            Page page = new Page(pageId, PageType.DATA);
            page.getPayload()[0] = (byte) pageId;
            page.getHeader().setUsedBytes(1);
            engine.writePage(page);
        }

        engine.resetBufferPoolStats();
        long started = System.nanoTime();
        for (int index = 0; index < reads; index++) {
            engine.readPage(index % workingSet);
        }
        long elapsed = System.nanoTime() - started;
        BufferPoolStats stats = engine.getBufferPoolStats();
        engine.shutdown();

        System.out.printf(
                "reads=%d baselinePhysicalReads=%d bufferedPhysicalReads=%d "
                        + "hits=%d misses=%d hitRatio=%.4f elapsedMs=%.3f%n",
                reads,
                reads,
                stats.physicalPageReads(),
                stats.cacheHits(),
                stats.cacheMisses(),
                stats.hitRatio(),
                elapsed / 1_000_000.0
        );
    }
}
