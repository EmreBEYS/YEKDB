package com.yekdb.storage.buffer;

import com.yekdb.storage.StorageEngine;
import com.yekdb.storage.checkpoint.CheckpointConfig;
import com.yekdb.storage.record.page.Page;
import com.yekdb.storage.record.page.PageType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BufferPoolManagerTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void shouldServeRepeatedReadsFromCache() throws Exception {
        try (EngineHandle handle = open("hits.ydb", 4)) {
            StorageEngine engine = handle.engine;
            engine.writePage(page(0, (byte) 7));
            engine.resetBufferPoolStats();

            for (int index = 0; index < 20; index++) {
                assertEquals(7, engine.readPage(0).getPayload()[0]);
            }

            BufferPoolStats stats = engine.getBufferPoolStats();
            assertEquals(20, stats.cacheHits());
            assertEquals(0, stats.cacheMisses());
            assertEquals(0, stats.physicalPageReads());
        }
    }

    @Test
    void shouldEvictLeastRecentlyUsedUnpinnedFrame() throws Exception {
        try (EngineHandle handle = open("eviction.ydb", 2)) {
            StorageEngine engine = handle.engine;
            for (int pageId = 0; pageId < 3; pageId++) {
                engine.writePage(page(pageId, (byte) pageId));
            }
            engine.resetBufferPoolStats();

            engine.readPage(0);
            engine.readPage(1);
            engine.readPage(0);

            BufferPoolStats stats = engine.getBufferPoolStats();
            assertEquals(2, stats.cacheMisses());
            assertEquals(1, stats.cacheHits());
            assertEquals(2, stats.physicalPageReads());
            assertEquals(2, stats.evictions());
        }
    }

    @Test
    void shouldRejectFetchWhenAllFramesArePinned() throws Exception {
        try (EngineHandle handle = open("pinned.ydb", 2)) {
            StorageEngine engine = handle.engine;
            for (int pageId = 0; pageId < 3; pageId++) {
                engine.writePage(page(pageId, (byte) pageId));
            }

            engine.pinPage(0);
            engine.pinPage(2);
            try {
                assertThrows(
                        BufferPoolExhaustedException.class,
                        () -> engine.pinPage(1)
                );
            } finally {
                engine.unpinPage(0, false, 0);
                engine.unpinPage(2, false, 0);
            }
        }
    }

    @Test
    void shouldPersistDirtyEvictionWithPageLsn() throws Exception {
        Path path = temporaryDirectory.resolve("dirty.ydb");
        StorageEngine engine = new StorageEngine(
                path,
                CheckpointConfig.disabled(),
                new BufferPoolConfig(1)
        );
        engine.initialize();
        engine.writePage(page(0, (byte) 1));
        Page pinned = engine.pinPage(0);
        pinned.getPayload()[0] = 42;
        engine.unpinPage(0, true, 0);
        engine.writePage(page(1, (byte) 2));
        assertTrue(engine.getBufferPoolStats().flushes() >= 2);
        engine.shutdown();

        StorageEngine reopened = new StorageEngine(path);
        reopened.initialize();
        assertEquals(42, reopened.readPage(0).getPayload()[0]);
        assertTrue(reopened.readPage(0).getHeader().getPageLsn() > 0);
        reopened.shutdown();
    }

    @Test
    void shouldRemainConsistentUnderConcurrentPins() throws Exception {
        try (EngineHandle handle = open("concurrent.ydb", 8)) {
            StorageEngine engine = handle.engine;
            engine.writePage(page(0, (byte) 9));
            engine.resetBufferPoolStats();
            int workers = 8;
            int iterations = 250;
            CountDownLatch start = new CountDownLatch(1);
            ExecutorService executor = Executors.newFixedThreadPool(workers);
            List<Future<?>> futures = new ArrayList<>();
            try {
                for (int worker = 0; worker < workers; worker++) {
                    futures.add(executor.submit(() -> {
                        start.await();
                        for (int index = 0; index < iterations; index++) {
                            Page page = engine.pinPage(0);
                            assertEquals(9, page.getPayload()[0]);
                            engine.unpinPage(0, false, 0);
                        }
                        return null;
                    }));
                }
                start.countDown();
                for (Future<?> future : futures) {
                    future.get();
                }
            } finally {
                executor.shutdownNow();
            }

            assertEquals(0, engine.getBufferPoolManager().getPinCount(0));
            assertEquals(
                    workers * iterations,
                    engine.getBufferPoolStats().cacheHits()
            );
        }
    }

    private EngineHandle open(String name, int capacity) throws Exception {
        StorageEngine engine = new StorageEngine(
                temporaryDirectory.resolve(name),
                CheckpointConfig.disabled(),
                new BufferPoolConfig(capacity)
        );
        engine.initialize();
        return new EngineHandle(engine);
    }

    private Page page(int pageId, byte marker) {
        Page page = new Page(pageId, PageType.DATA);
        page.getPayload()[0] = marker;
        page.getHeader().setUsedBytes(1);
        return page;
    }

    private static final class EngineHandle implements AutoCloseable {
        private final StorageEngine engine;

        private EngineHandle(StorageEngine engine) {
            this.engine = engine;
        }

        @Override
        public void close() throws Exception {
            engine.shutdown();
        }
    }
}
