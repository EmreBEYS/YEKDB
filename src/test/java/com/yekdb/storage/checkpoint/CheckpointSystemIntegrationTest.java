package com.yekdb.storage.checkpoint;

import com.yekdb.storage.StorageEngine;
import com.yekdb.storage.record.page.Page;
import com.yekdb.storage.record.page.PageType;
import com.yekdb.storage.recovery.CrashRecoveryResult;
import com.yekdb.storage.wal.WalRecordType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CheckpointSystemIntegrationTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void shouldPersistAtomicMetadataAndPruneFlushedWal()
            throws Exception {
        Path dataPath = temporaryDirectory.resolve("manual.ydb");
        StorageEngine engine = open(dataPath, CheckpointConfig.disabled());
        engine.writePage(page((byte) 11));

        assertEquals(1L, engine.getDirtyPageTable().get(0));
        CheckpointResult result = engine.checkpoint();

        assertEquals(1L, result.flushedDirtyPages().get(0));
        assertEquals(result.checkpointLsn(), result.safeWalLsn());
        assertTrue(engine.getDirtyPageTable().isEmpty());
        assertTrue(Files.isRegularFile(engine.getCheckpointMetadataPath()));
        assertEquals(1, engine.readWalRecords().size());
        assertEquals(
                WalRecordType.CHECKPOINT,
                engine.readWalRecords().getFirst().getType()
        );
        engine.shutdown();

        StorageEngine reopened = open(dataPath, CheckpointConfig.disabled());
        assertTrue(reopened.getLastRecoveryResult().checkpointMetadataUsed());
        assertEquals(1, reopened.getLastRecoveryResult().analyzedRecords());
        assertEquals(11, reopened.readPage(0).getPayload()[0]);
        reopened.shutdown();
    }

    @Test
    void shouldRetainActiveUndoChainAcrossCheckpointAndRecoverIdempotently()
            throws Exception {
        Path dataPath = temporaryDirectory.resolve("active.ydb");
        StorageEngine engine = open(dataPath, CheckpointConfig.disabled());
        engine.writePage(page((byte) 10));
        engine.checkpoint();

        long transactionId = engine.beginWalTransaction();
        engine.writePage(transactionId, page((byte) 40));
        CheckpointResult checkpoint = engine.checkpoint();

        CheckpointTransaction transaction = checkpoint
                .activeTransactions()
                .get(transactionId);
        assertTrue(transaction.firstLsn() <= transaction.lastLsn());
        assertEquals(transaction.firstLsn(), checkpoint.safeWalLsn());
        assertEquals(
                List.of(
                        WalRecordType.TRANSACTION_BEGIN,
                        WalRecordType.PAGE_UPDATE,
                        WalRecordType.CHECKPOINT
                ),
                engine.readWalRecords().stream()
                        .map(record -> record.getType())
                        .toList()
        );
        engine.shutdown();

        StorageEngine recovered = open(dataPath, CheckpointConfig.disabled());
        CrashRecoveryResult recovery = recovered.getLastRecoveryResult();
        assertTrue(recovery.checkpointMetadataUsed());
        assertEquals(1, recovery.undonePageUpdates());
        assertEquals(10, recovered.readPage(0).getPayload()[0]);
        recovered.shutdown();

        StorageEngine repeated = open(dataPath, CheckpointConfig.disabled());
        assertEquals(0, repeated.getLastRecoveryResult().undonePageUpdates());
        assertEquals(10, repeated.readPage(0).getPayload()[0]);
        repeated.shutdown();
    }

    @Test
    void shouldRecoverActiveUndoChainAfterForcedJvmHalt()
            throws Exception {
        Path dataPath = temporaryDirectory.resolve("checkpoint-crash.ydb");
        String classPath = System.getProperty(
                "surefire.test.class.path",
                System.getProperty("java.class.path")
        );
        Process process = new ProcessBuilder(
                Path.of(
                        System.getProperty("java.home"),
                        "bin",
                        "java"
                ).toString(),
                "-cp",
                classPath,
                CheckpointCrashProcess.class.getName(),
                dataPath.toString()
        ).redirectErrorStream(true).start();
        assertTrue(process.waitFor(
                Duration.ofSeconds(20).toMillis(),
                TimeUnit.MILLISECONDS
        ));
        String output = new String(
                process.getInputStream().readAllBytes()
        );
        assertEquals(29, process.exitValue(), output);

        StorageEngine recovered = open(dataPath, CheckpointConfig.disabled());
        assertTrue(recovered.getLastRecoveryResult().checkpointMetadataUsed());
        assertEquals(1, recovered.getLastRecoveryResult().undonePageUpdates());
        assertEquals(12, recovered.readPage(0).getPayload()[0]);
        recovered.shutdown();
    }

    @Test
    void shouldFallBackToRetainedWalWhenMetadataIsCorrupt()
            throws Exception {
        Path dataPath = temporaryDirectory.resolve("fallback.ydb");
        StorageEngine engine = open(dataPath, CheckpointConfig.disabled());
        engine.writePage(page((byte) 7));
        engine.checkpoint();
        long transactionId = engine.beginWalTransaction();
        engine.writePage(transactionId, page((byte) 9));
        engine.checkpoint();
        Path metadataPath = engine.getCheckpointMetadataPath();
        engine.shutdown();

        byte[] metadata = Files.readAllBytes(metadataPath);
        metadata[metadata.length - 1] ^= 0x5A;
        Files.write(metadataPath, metadata);

        StorageEngine recovered = open(dataPath, CheckpointConfig.disabled());
        assertTrue(recovered.getLastRecoveryResult()
                .checkpointMetadataFallback());
        assertFalse(recovered.getLastRecoveryResult()
                .checkpointMetadataUsed());
        assertEquals(7, recovered.readPage(0).getPayload()[0]);
        recovered.shutdown();
    }

    @Test
    void shouldRunConfiguredAutomaticCheckpoint()
            throws Exception {
        Path dataPath = temporaryDirectory.resolve("automatic.ydb");
        StorageEngine engine = open(dataPath, new CheckpointConfig(2));
        long transactionId = engine.beginWalTransaction();
        engine.writePage(transactionId, page((byte) 3));

        assertEquals(1, engine.getAutomaticCheckpointCount());
        assertTrue(Files.isRegularFile(engine.getCheckpointMetadataPath()));
        assertTrue(engine.getActiveWalTransactions()
                .containsKey(transactionId));
        engine.commitWalTransaction(transactionId);
        engine.shutdown();
    }

    @Test
    void shouldSerializeConcurrentWritersAndKeepEarliestRecLsn()
            throws Exception {
        Path dataPath = temporaryDirectory.resolve("concurrent.ydb");
        StorageEngine engine = open(dataPath, CheckpointConfig.disabled());
        engine.writePage(page((byte) 1));
        engine.checkpoint();

        int writers = 8;
        CountDownLatch start = new CountDownLatch(1);
        List<Throwable> failures = new ArrayList<>();
        ExecutorService executor = Executors.newFixedThreadPool(writers);
        for (int index = 0; index < writers; index++) {
            byte marker = (byte) (index + 10);
            executor.submit(() -> {
                try {
                    start.await();
                    engine.writePage(page(marker));
                } catch (Throwable failure) {
                    synchronized (failures) {
                        failures.add(failure);
                    }
                }
            });
        }
        start.countDown();
        executor.shutdown();
        assertTrue(executor.awaitTermination(20, TimeUnit.SECONDS));
        assertTrue(failures.isEmpty(), failures.toString());
        assertEquals(1, engine.getDirtyPageTable().size());
        assertEquals(
                engine.readWalRecords().stream()
                        .filter(record -> record.getType()
                                == WalRecordType.PAGE_UPDATE)
                        .mapToLong(record -> record.getLsn())
                        .min()
                        .orElseThrow(),
                engine.getDirtyPageTable().get(0)
        );
        engine.shutdown();
    }

    private StorageEngine open(
            Path dataPath,
            CheckpointConfig config
    ) throws Exception {
        StorageEngine engine = new StorageEngine(dataPath, config);
        engine.initialize();
        return engine;
    }

    private Page page(byte marker) {
        Page page = new Page(0, PageType.DATA);
        page.getPayload()[0] = marker;
        page.getHeader().setUsedBytes(1);
        page.getHeader().setRecordCount(1);
        return page;
    }
}
