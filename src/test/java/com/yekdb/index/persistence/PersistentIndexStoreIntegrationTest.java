package com.yekdb.index.persistence;

import com.yekdb.index.Index;
import com.yekdb.index.IndexManager;
import com.yekdb.index.IndexType;
import com.yekdb.index.RecordPointer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PersistentIndexStoreIntegrationTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void shouldLoadIndexWithoutRebuildingAfterCleanRestart() {
        IndexManager manager = new IndexManager(temporaryDirectory);
        Index<Integer> index = manager.createIndex(
                "idx_users_id", "test_db", "users", "id", IndexType.UNIQUE);

        for (int key = 1; key <= 80; key++) {
            index.insert(key, new RecordPointer(key, 0));
        }

        IndexManager reopened = new IndexManager(temporaryDirectory);
        Index<Integer> restored = reopened.getTypedIndex("idx_users_id");

        assertEquals(List.of(new RecordPointer(42, 0)), restored.search(42));
        assertEquals(80, restored.size());
        assertTrue(Files.exists(reopened.getPersistentIndexPath()));
        assertTrue(Files.exists(reopened.getPersistentWalPath()));

        IndexIntegrityReport report = reopened.verifyPersistentIntegrity();
        assertEquals(1, report.indexCount());
        assertEquals(80, report.keyCount());
        assertEquals(80, report.pointerCount());
        assertTrue(report.pageCount() >= 1);
    }

    @Test
    void shouldRecoverSplitImageAndRemainIdempotent() throws IOException {
        IndexManager manager = new IndexManager(temporaryDirectory);
        Index<Integer> index = manager.createIndex(
                "idx_split", "test_db", "items", "id", IndexType.NON_UNIQUE);

        for (int key = 1; key <= 140; key++) {
            index.insert(key, new RecordPointer(key, key % 3));
        }
        assertTrue(index.getTreeHeight() > 1);

        Path indexFile = manager.getPersistentIndexPath();
        Path walFile = manager.getPersistentWalPath();
        truncateLastWalCommit(walFile);
        Files.delete(indexFile);

        IndexManager recoveredOnce = new IndexManager(temporaryDirectory);
        assertEquals(140, recoveredOnce.<Integer>getTypedIndex("idx_split").size());

        IndexManager recoveredTwice = new IndexManager(temporaryDirectory);
        assertEquals(140, recoveredTwice.<Integer>getTypedIndex("idx_split").size());
        assertEquals(
                recoveredOnce.verifyPersistentIntegrity().generation(),
                recoveredTwice.verifyPersistentIntegrity().generation());
    }

    @Test
    void shouldPersistMergeAndRootContraction() {
        IndexManager manager = new IndexManager(temporaryDirectory);
        Index<Integer> index = manager.createIndex(
                "idx_merge", "test_db", "items", "id", IndexType.UNIQUE);

        for (int key = 1; key <= 160; key++) {
            index.insert(key, new RecordPointer(key, 0));
        }
        int expandedHeight = index.getTreeHeight();
        assertTrue(expandedHeight > 1);

        for (int key = 1; key < 160; key++) {
            assertTrue(index.remove(key));
        }

        IndexManager reopened = new IndexManager(temporaryDirectory);
        Index<Integer> restored = reopened.getTypedIndex("idx_merge");
        assertEquals(1, restored.size());
        assertEquals(List.of(new RecordPointer(160, 0)), restored.search(160));
        assertTrue(restored.getTreeHeight() <= expandedHeight);
    }

    @Test
    void shouldRejectCorruptedRootMetadata() throws IOException {
        IndexManager manager = createSmallPersistentIndex("idx_bad_meta");
        resetWal(manager.getPersistentWalPath());
        byte[] bytes = Files.readAllBytes(manager.getPersistentIndexPath());
        bytes[16] = 0x7f;
        Files.write(manager.getPersistentIndexPath(), bytes);

        assertThrows(
                IndexPersistenceException.class,
                () -> new IndexManager(temporaryDirectory));
    }

    @Test
    void shouldRejectCorruptedIndexPage() throws IOException {
        IndexManager manager = createSmallPersistentIndex("idx_bad_page");
        resetWal(manager.getPersistentWalPath());
        byte[] bytes = Files.readAllBytes(manager.getPersistentIndexPath());
        bytes[64 + 40] ^= 0x55;
        Files.write(manager.getPersistentIndexPath(), bytes);

        assertThrows(
                IndexPersistenceException.class,
                () -> new IndexManager(temporaryDirectory));
    }

    private IndexManager createSmallPersistentIndex(String name) {
        IndexManager manager = new IndexManager(temporaryDirectory);
        Index<Integer> index = manager.createIndex(
                name, "test_db", "items", "id", IndexType.NON_UNIQUE);
        index.insert(7, new RecordPointer(3, 1));
        return manager;
    }

    private void truncateLastWalCommit(Path walPath) throws IOException {
        long size = Files.size(walPath);
        try (var channel = java.nio.channels.FileChannel.open(
                walPath, StandardOpenOption.WRITE)) {
            channel.truncate(size - 24);
            channel.force(true);
        }
    }

    private void resetWal(Path walPath) throws IOException {
        ByteBuffer header = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN);
        header.putInt(0x594B4957);
        header.putShort((short) 1);
        header.putShort((short) 16);
        header.putLong(0L);
        Files.write(walPath, header.array(), StandardOpenOption.TRUNCATE_EXISTING);
    }
}
