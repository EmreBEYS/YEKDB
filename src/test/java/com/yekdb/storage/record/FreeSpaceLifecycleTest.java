package com.yekdb.storage.record;

import com.yekdb.storage.file.DataFile;
import com.yekdb.storage.file.DatabaseHeader;
import com.yekdb.storage.record.page.PageManager;
import com.yekdb.storage.record.page.PageType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FreeSpaceLifecycleTest {
    @TempDir Path temporaryDirectory;
    private DataFile dataFile;
    private PageManager pageManager;
    private RecordManager recordManager;

    @BeforeEach
    void setUp() throws IOException {
        dataFile = new DataFile(temporaryDirectory.resolve("space.data"));
        dataFile.open();
        dataFile.write(0, new DatabaseHeader().toBytes());
        pageManager = new PageManager(dataFile);
        recordManager = new RecordManager(pageManager, PageType.DATA);
    }

    @AfterEach
    void tearDown() throws IOException {
        if (dataFile != null && dataFile.isOpen()) dataFile.close();
    }

    @Test
    void shouldReuseDeletedSlotWithoutGrowingStorage() throws IOException {
        RecordLocation first = recordManager.insertAndLocate(row("x".repeat(1400)));
        recordManager.insert(row("y".repeat(1400)));
        int pagesBeforeDelete = pageManager.getPageCount();

        recordManager.delete(first.record().getRecordId());
        RecordLocation replacement = recordManager.insertAndLocate(row("z".repeat(1200)));

        assertEquals(first.getRecordId(), replacement.getRecordId());
        assertEquals(pagesBeforeDelete, pageManager.getPageCount());
        assertEquals("z".repeat(1200), recordManager.getRow(
                replacement.record().getRecordId()).getValue(0));
    }

    @Test
    void shouldDetectEmptyPagesAndVacuumWithoutMovingSlots() throws IOException {
        RecordLocation deleted = recordManager.insertAndLocate(row("gone".repeat(200)));
        RecordLocation survivor = recordManager.insertAndLocate(row("keep"));
        recordManager.delete(deleted.record().getRecordId());
        int usedBefore = pageManager.readPage(0).getHeader().getUsedBytes();

        VacuumResult result = recordManager.vacuum();

        assertTrue(result.reclaimedBytes() > 0);
        assertEquals(survivor.getRecordId(),
                recordManager.findPhysicalRecordId(survivor.record().getRecordId()));
        assertEquals("keep", recordManager.getRow(
                survivor.record().getRecordId()).getValue(0));
        assertTrue(pageManager.readPage(0).getHeader().getUsedBytes() < usedBefore);
        assertTrue(recordManager.getFreeSpaceMap().pages().getFirst().reclaimableBytes() == 0);
    }

    @Test
    void shouldReportLogicallyEmptyPage() throws IOException {
        Record record = recordManager.insert(row("only"));
        recordManager.delete(record.getRecordId());

        assertEquals(List.of(0), recordManager.getEmptyPageIds());
    }

    private Row row(String value) {
        return new Row(List.of(value));
    }
}
