package com.yekdb.storage.record;

import com.yekdb.storage.StorageEngine;
import com.yekdb.storage.buffer.BufferPoolConfig;
import com.yekdb.storage.checkpoint.CheckpointConfig;
import com.yekdb.storage.record.page.PageType;
import com.yekdb.storage.wal.WalManager;
import com.yekdb.storage.wal.WalRecordType;
import com.yekdb.transaction.TransactionManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class MvccStorageCompatibilityTest {
    @TempDir Path directory;

    @Test void versionPagesFollowWalBufferEvictionAndCheckpointRecovery() throws Exception {
        Path file = directory.resolve("versions.data");
        var manager = new TransactionManager(); manager.enableMvcc(directory);
        var engine = new StorageEngine(file, CheckpointConfig.disabled(), new BufferPoolConfig(1));
        try (var scope = manager.bind()) {
            engine.initialize();
            var records = new RecordManager(engine.getPageManager(), PageType.DATA);
            manager.begin();
            long id = records.insert(new Row(List.of("start"))).getRecordId();
            for (int i = 0; i < 7; i++) records.update(id, new Row(List.of(i + "x".repeat(1200))));
            manager.commit();
            assertEquals(8, records.getVersionChain(id).size());
            assertTrue(engine.getBufferPoolStats().evictions() > 0);
            try (var wal = new WalManager(engine.getWalPath())) {
                wal.open();
                var updates = wal.readAll().stream().filter(r -> r.getType() == WalRecordType.PAGE_UPDATE).toList();
                assertTrue(updates.size() >= 8);
                long previous = 0;
                for (var update : updates) { assertTrue(update.getLsn() > previous); previous = update.getLsn(); }
            }
            engine.checkpoint();
        } finally { engine.shutdown(); }
        try {
            engine.initialize();
            var records = new RecordManager(engine.getPageManager(), PageType.DATA);
            assertEquals("6" + "x".repeat(1200), records.getRow(0).getValue(0));
            records.vacuum();
            assertEquals(1, records.getVersionChain(0).size());
            assertTrue(records.getFreeSpaceMap().pages().stream().anyMatch(p -> p.deletedRecordCount() > 0));
            engine.checkpoint();
        } finally { engine.shutdown(); }
    }

    @Test void directStorageRollbackAndSnapshotKeepTheOriginalPhysicalVersion() throws Exception {
        var first = new TransactionManager(); first.enableMvcc(directory);
        var second = new TransactionManager(); second.enableMvcc(directory);
        var engine = new StorageEngine(directory.resolve("versions.data"));
        try {
            engine.initialize(); var records = new RecordManager(engine.getPageManager(), PageType.DATA);
            long id;
            try (var scope = first.bind()) {
                first.begin(); id = records.insert(new Row(List.of("original"))).getRecordId(); first.commit();
                first.begin();
            }
            var original = records.findPhysicalRecordId(id);
            try (var scope = second.bind()) {
                second.begin(); records.update(id, new Row(List.of("changed")));
                assertEquals("changed", records.getRow(id).getValue(0));
            }
            try (var scope = first.bind()) { assertEquals("original", records.getRow(id).getValue(0)); }
            try (var scope = second.bind()) { second.rollback(); }
            try (var scope = first.bind()) {
                assertEquals("original", records.getRow(id).getValue(0));
                assertEquals(original, records.findPhysicalRecordId(id)); first.commit();
            }
        } finally { engine.shutdown(); }
    }
}
