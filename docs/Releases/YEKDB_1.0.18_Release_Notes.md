# YEKDB v1.0.18 — Buffer Pool and Page Cache

YEKDB 1.0.18 completes Sprint 01-04 with a fixed-capacity LRU buffer pool integrated into the real
physical page path.

## Highlights

- Configurable fixed-capacity LRU page cache (64 frames by default).
- Explicit pin/unpin and dirty-page lifecycle with all-pinned protection.
- Persistent page LSN and verified WAL-before-data flushing.
- Cache hit/miss, physical read/write, eviction and flush metrics.
- Checkpoint, shutdown, eviction, concurrency and crash-recovery integration.

## Compatibility

- Existing 20-byte page-header offsets are unchanged.
- Legacy pages using at most 4,068 payload bytes load with page LSN zero and gain the marked LSN
  trailer on their next write.
- New-page allocation remains immediately visible in the sequential physical file layout.
- Core, CLI, launcher and packaging versions are aligned to `1.0.18`.

## Verification

- LRU eviction, all-pinned, dirty eviction/pageLSN, concurrency and recovery tests are included.
- The 10,000-read benchmark records 9,992 hits, 8 misses and 8 physical reads (99.92% hit ratio).
- The full Maven core and launcher suites are release gates.

## Packages

The existing release workflow builds and verifies:

- `YEKDB-Setup-1.0.18.exe`
- `YEKDB-1.0.18-arm64.dmg`
- SHA-256 checksum manifests for both platforms
