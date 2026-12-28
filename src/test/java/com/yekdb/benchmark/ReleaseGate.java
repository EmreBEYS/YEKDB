package com.yekdb.benchmark;

import com.yekdb.storage.StorageEngine;
import com.yekdb.storage.buffer.BufferPoolConfig;
import com.yekdb.storage.checkpoint.CheckpointConfig;
import com.yekdb.storage.checkpoint.CheckpointCrashProcess;
import com.yekdb.storage.record.page.Page;
import com.yekdb.storage.record.page.PageType;
import java.nio.file.*;
import java.util.concurrent.TimeUnit;

/** Run from target/test-classes and target/classes after mvn verify. */
public final class ReleaseGate {
    static void compare(double observed, double baseline) {
        if (!Double.isFinite(observed) || !Double.isFinite(baseline) || baseline <= 0
                || observed <= 0 || observed > baseline * 1.25)
            throw new AssertionError("Latency exceeded budget or invalid measurement: " + observed + "/" + baseline);
    }

    static void buffer(Path root) throws Exception {
        var engine = new StorageEngine(root.resolve("buffer.data"), CheckpointConfig.disabled(), new BufferPoolConfig(8));
        engine.initialize();
        try {
            for (int i = 0; i < 16; i++) {
                Page page = new Page(i, PageType.DATA);
                page.getPayload()[0] = (byte)i;
                page.getHeader().setUsedBytes(1);
                engine.writePage(page);
            }
            engine.resetBufferPoolStats();
            for (int i = 0; i < 10_000; i++) {
                if (engine.readPage(i % 8).getPayload()[0] != i % 8) throw new AssertionError("Page mismatch");
            }
            var metrics = engine.getBufferPoolStats();
            System.out.println("buffer=" + metrics + " ratio=" + metrics.hitRatio());
            if (metrics.requests() != 10_000 || metrics.hitRatio() < 0.99)
                throw new AssertionError("Buffer regression");
        } finally { engine.shutdown(); }
    }

    static void crash(Path root) throws Exception {
        Path file = root.resolve("crash.data");
        var child = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                CheckpointCrashProcess.class.getName(), file.toString()).inheritIO().start();
        if (!child.waitFor(30, TimeUnit.SECONDS)) {
            child.destroyForcibly();
            throw new AssertionError("Crash fixture timed out");
        }
        if (child.exitValue() != 29) throw new AssertionError("Unexpected exit " + child.exitValue());
        var engine = new StorageEngine(file, CheckpointConfig.disabled());
        long start = System.nanoTime();
        engine.initialize();
        try {
            long recovery = System.nanoTime() - start;
            var result = engine.getLastRecoveryResult();
            if (!result.checkpointMetadataUsed() || result.undonePageUpdates() != 1
                    || engine.readPage(0).getPayload()[0] != 12) throw new AssertionError("Recovery failed");
            System.out.println("reopen_ms=" + recovery / 1e6 + " undo=1");
        } finally { engine.shutdown(); }
    }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory(Path.of(args[0]), "gate");
        buffer(root);
        crash(root);
        if (args.length != 1 && args.length != 9) throw new IllegalArgumentException("Expected four observed and four baseline times");
        for (int i = 1; i < args.length && i <= 4; i++)
            compare(Double.parseDouble(args[i]), Double.parseDouble(args[i+4]));
    }
}
