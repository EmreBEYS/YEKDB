# YEKDB 01-04 Buffer Pool and Page Cache

## Scope

Sprint 01-04 puts a fixed-capacity, thread-safe LRU buffer pool on the `PageManager` path used by
`StorageEngine`, `RecordManager`, and the B+ Tree page store. The default capacity is 64 frames and
can be changed with `yekdb.buffer-pool.capacity` or `BufferPoolConfig`.

## Frame lifecycle

- `pinPage(pageId)` loads or returns the cached page and increments its pin count.
- `unpinPage(pageId, dirty, transactionId)` optionally WAL-logs the changed image and decrements
  the pin count.
- Unpinned frames participate in access-ordered LRU eviction. Pinned frames never do.
- If all frames are pinned, the operation fails with `BufferPoolExhaustedException`.
- Compatibility `readPage` calls pin, copy and unpin automatically; existing write callers use the
  same cache through `PageManager.writePage`.

New pages are materialized immediately to preserve YEKDB's sequential file-layout contract. Later
updates remain dirty in memory until eviction, explicit flush, checkpoint or shutdown.

## WAL-before-data and page LSN

Every page update receives its LSN while the WAL append lock is held. That LSN is included in the
WAL after-image and stored in the eight-byte physical page trailer. A dirty frame can reach the data
file only after `WalManager.forceThrough(pageLSN)` confirms `durableLSN >= pageLSN`.

The trailer uses a format marker and leaves the original 20-byte header offsets unchanged. Legacy
pages without the marker and using at most 4,068 payload bytes load with page LSN zero; their first
buffered update writes the new trailer. The usable payload is 4,068 bytes.

## Checkpoint and recovery

Checkpoint snapshots retain the existing transaction and dirty-page tables. After forcing the
checkpoint WAL record, `flushAll` writes dirty frames in page-ID order, then the database header and
data file are synced before metadata publication and WAL retention. Recovery still runs before the
buffer pool is constructed, so redo/undo operates on stable physical files and the reopened cache
starts clean.

## Metrics

`BufferPoolStats` reports cache hits, misses, physical page reads, physical page writes, evictions
and flushes. Counters can be snapshotted or reset through `StorageEngine`.

## Verification

Coverage includes LRU victim selection, the all-pinned failure path, dirty eviction, persistent
page LSN, concurrent pin/unpin, checkpoint integration and forced-process recovery. The full project
regression suite is the release gate.
