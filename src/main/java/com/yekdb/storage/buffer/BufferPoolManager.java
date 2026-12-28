package com.yekdb.storage.buffer;

import com.yekdb.storage.record.page.Page;
import com.yekdb.storage.record.page.PageManager;
import com.yekdb.storage.record.page.PageSerializer;
import com.yekdb.storage.wal.WalManager;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.LongAdder;

/**
 * Thread-safe, fixed-capacity LRU page cache.
 *
 * <p>Dirty frames are written only after their page LSN is within the
 * durable WAL boundary. Pinned frames are never selected as eviction
 * victims.</p>
 */
public final class BufferPoolManager {
    // Include short-lived storage engines, independent of instance resets.
    private static final LongAdder totalCacheHits = new LongAdder();
    private static final LongAdder totalCacheMisses = new LongAdder();
    private static final LongAdder totalPhysicalPageReads = new LongAdder();
    private static final LongAdder totalPhysicalPageWrites = new LongAdder();
    private static final LongAdder totalEvictions = new LongAdder();
    private static final LongAdder totalFlushes = new LongAdder();

    public static BufferPoolStats processStats() {
        return new BufferPoolStats(totalCacheHits.sum(), totalCacheMisses.sum(),
                totalPhysicalPageReads.sum(), totalPhysicalPageWrites.sum(),
                totalEvictions.sum(), totalFlushes.sum());
    }

    private final PageManager pageManager;
    private final PageSerializer serializer;
    private final WalManager walManager;
    private final int capacity;
    private final LinkedHashMap<Integer, Frame> frames;

    private int logicalPageCount;
    private long cacheHits;
    private long cacheMisses;
    private long physicalPageReads;
    private long physicalPageWrites;
    private long evictions;
    private long flushes;

    public BufferPoolManager(
            PageManager pageManager,
            PageSerializer serializer,
            WalManager walManager,
            int capacity
    ) throws IOException {
        this.pageManager = Objects.requireNonNull(
                pageManager,
                "Page manager cannot be null."
        );
        this.serializer = Objects.requireNonNull(
                serializer,
                "Page serializer cannot be null."
        );
        this.walManager = Objects.requireNonNull(
                walManager,
                "WAL manager cannot be null."
        );
        if (capacity <= 0) {
            throw new IllegalArgumentException(
                    "Buffer-pool capacity must be positive."
            );
        }
        this.capacity = capacity;
        this.frames = new LinkedHashMap<>(capacity, 0.75f, true);
        this.logicalPageCount = pageManager.getPhysicalPageCount();
    }

    public synchronized Page pinPage(int pageId) throws IOException {
        validateExistingPage(pageId);
        Frame frame = frames.get(pageId);
        if (frame != null) {
            cacheHits++;
            totalCacheHits.increment();
            frame.pinCount++;
            return frame.page;
        }

        cacheMisses++;
        totalCacheMisses.increment();
        ensureCapacity();
        Page page = pageManager.readPageFromDisk(pageId);
        physicalPageReads++;
        totalPhysicalPageReads.increment();
        frame = new Frame(page, serializer.serialize(page));
        frame.pinCount = 1;
        frames.put(pageId, frame);
        return frame.page;
    }

    public synchronized void unpinPage(
            int pageId,
            boolean dirty,
            long transactionId
    ) throws IOException {
        Frame frame = requireFrame(pageId);
        if (frame.pinCount == 0) {
            throw new IllegalStateException(
                    "Page is not pinned: " + pageId
            );
        }
        if (dirty) {
            logAndMarkDirty(frame, transactionId);
        }
        frame.pinCount--;
    }

    public synchronized long writePage(
            long transactionId,
            Page page
    ) throws IOException {
        Objects.requireNonNull(page, "Page cannot be null.");
        int pageId = page.getHeader().getPageId();
        if (pageId < 0 || pageId > logicalPageCount) {
            throw new IllegalArgumentException(
                    "Pages must be written sequentially. Expected page ID "
                            + "at most " + logicalPageCount
                            + ", but received " + pageId + "."
            );
        }

        Frame frame = frames.get(pageId);
        if (frame == null) {
            ensureCapacity();
            if (pageId < logicalPageCount) {
                Page diskPage = pageManager.readPageFromDisk(pageId);
                physicalPageReads++;
                totalPhysicalPageReads.increment();
                frame = new Frame(
                        copy(page),
                        serializer.serialize(diskPage)
                );
            } else {
                frame = new Frame(copy(page), new byte[0]);
            }
            frames.put(pageId, frame);
        } else {
            frame.page = copy(page);
        }

        long lsn = logAndMarkDirty(frame, transactionId);
        if (pageId == logicalPageCount) {
            logicalPageCount++;
        }
        return lsn;
    }

    public synchronized void flushPage(int pageId) throws IOException {
        Frame frame = frames.get(pageId);
        if (frame == null || !frame.dirty) {
            return;
        }
        flushFrame(frame);
    }

    public synchronized void flushAll() throws IOException {
        List<Map.Entry<Integer, Frame>> ordered =
                new ArrayList<>(frames.entrySet());
        ordered.sort(Map.Entry.comparingByKey());
        for (Map.Entry<Integer, Frame> entry : ordered) {
            if (entry.getValue().dirty) {
                flushFrameDirect(entry.getValue());
            }
        }
    }

    public synchronized boolean pageExists(int pageId) {
        if (pageId < 0) {
            throw new IllegalArgumentException(
                    "Page ID cannot be negative."
            );
        }
        return pageId < logicalPageCount;
    }

    public synchronized int getPageCount() {
        return logicalPageCount;
    }

    public synchronized int getPinCount(int pageId) {
        Frame frame = frames.get(pageId);
        return frame == null ? 0 : frame.pinCount;
    }

    public synchronized int getCachedPageCount() {
        return frames.size();
    }

    public int getCapacity() {
        return capacity;
    }

    public synchronized BufferPoolStats snapshotStats() {
        return new BufferPoolStats(
                cacheHits,
                cacheMisses,
                physicalPageReads,
                physicalPageWrites,
                evictions,
                flushes
        );
    }

    public synchronized void resetStats() {
        cacheHits = 0;
        cacheMisses = 0;
        physicalPageReads = 0;
        physicalPageWrites = 0;
        evictions = 0;
        flushes = 0;
    }

    private long logAndMarkDirty(
            Frame frame,
            long transactionId
    ) throws IOException {
        int pageId = frame.page.getHeader().getPageId();
        long lsn = walManager.appendPageUpdate(
                transactionId,
                pageId,
                frame.loggedImage,
                assignedLsn -> {
                    frame.page.getHeader().setPageLsn(assignedLsn);
                    return serializer.serialize(frame.page);
                }
        );
        frame.loggedImage = serializer.serialize(frame.page);
        frame.dirty = true;
        return lsn;
    }

    private void ensureCapacity() throws IOException {
        if (frames.size() < capacity) {
            return;
        }
        Integer victimId = null;
        Frame victim = null;
        for (Map.Entry<Integer, Frame> entry : frames.entrySet()) {
            if (entry.getValue().pinCount == 0) {
                victimId = entry.getKey();
                victim = entry.getValue();
                break;
            }
        }
        if (victim == null) {
            throw new BufferPoolExhaustedException(capacity);
        }
        if (victim.dirty) {
            flushFrame(victim);
        }
        frames.remove(victimId);
        evictions++;
        totalEvictions.increment();
    }

    private void flushFrame(Frame frame) throws IOException {
        int physicalPageCount = pageManager.getPhysicalPageCount();
        int pageId = frame.page.getHeader().getPageId();
        if (pageId > physicalPageCount) {
            List<Frame> pending = frames.values().stream()
                    .filter(candidate -> candidate.dirty)
                    .filter(candidate -> candidate.page.getHeader().getPageId()
                            >= physicalPageCount)
                    .filter(candidate -> candidate.page.getHeader().getPageId()
                            <= pageId)
                    .sorted(Comparator.comparingInt(candidate ->
                            candidate.page.getHeader().getPageId()))
                    .toList();
            for (Frame candidate : pending) {
                flushFrameDirect(candidate);
            }
            return;
        }
        flushFrameDirect(frame);
    }

    private void flushFrameDirect(Frame frame) throws IOException {
        if (!frame.dirty) {
            return;
        }
        long pageLsn = frame.page.getHeader().getPageLsn();
        walManager.forceThrough(pageLsn);
        if (walManager.getDurableLsn() < pageLsn) {
            throw new IllegalStateException(
                    "WAL-before-data boundary was not satisfied."
            );
        }
        pageManager.writePageToDisk(frame.page);
        frame.dirty = false;
        physicalPageWrites++;
        totalPhysicalPageWrites.increment();
        flushes++;
        totalFlushes.increment();
    }

    private Frame requireFrame(int pageId) {
        Frame frame = frames.get(pageId);
        if (frame == null) {
            throw new IllegalStateException(
                    "Page is not present in the buffer pool: " + pageId
            );
        }
        return frame;
    }

    private void validateExistingPage(int pageId) {
        if (pageId < 0) {
            throw new IllegalArgumentException(
                    "Page ID cannot be negative."
            );
        }
        if (pageId >= logicalPageCount) {
            throw new IllegalArgumentException(
                    "Page does not exist: " + pageId
            );
        }
    }

    private Page copy(Page page) {
        return serializer.deserialize(serializer.serialize(page));
    }

    private static final class Frame {
        private Page page;
        private byte[] loggedImage;
        private int pinCount;
        private boolean dirty;

        private Frame(Page page, byte[] loggedImage) {
            this.page = page;
            this.loggedImage = loggedImage;
        }
    }
}
