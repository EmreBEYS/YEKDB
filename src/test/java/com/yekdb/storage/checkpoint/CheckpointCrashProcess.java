package com.yekdb.storage.checkpoint;

import com.yekdb.storage.StorageEngine;
import com.yekdb.storage.record.page.Page;
import com.yekdb.storage.record.page.PageType;

import java.nio.file.Path;

/** Checkpoint sonrasi zorunlu process halt fixture'i. */
public final class CheckpointCrashProcess {

    private CheckpointCrashProcess() {
    }

    public static void main(String[] arguments) throws Exception {
        StorageEngine engine = new StorageEngine(
                Path.of(arguments[0]),
                CheckpointConfig.disabled()
        );
        engine.initialize();
        engine.writePage(page((byte) 12));
        engine.checkpoint();
        long transactionId = engine.beginWalTransaction();
        engine.writePage(transactionId, page((byte) 44));
        engine.checkpoint();
        Runtime.getRuntime().halt(29);
    }

    private static Page page(byte marker) {
        Page page = new Page(0, PageType.DATA);
        page.getPayload()[0] = marker;
        page.getHeader().setUsedBytes(1);
        page.getHeader().setRecordCount(1);
        return page;
    }
}
