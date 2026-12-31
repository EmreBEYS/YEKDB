# Changelog

All notable changes to YEKDB are documented in this file.

## [2.2.0]

YekDBAdmin now separates catalog inspection from SQL execution. Search visible objects by name, inspect column types and preview rows without replacing the editor contents.

## [2.1.0]

YekDBAdmin adds a graphical SQL editor, local and server object browsers and CSV export.
The v1 protocol now supports permission-filtered catalog queries.
See [installation and upgrade notes](docs/Releases/YEKDB_2.1.0_Release_Notes.md).

## [2.0.0] - 2026-12-28

Physical backup and restore, runtime diagnostics, benchmark gates, runnable client
and server artifacts. See [upgrade notes and performance limits](docs/Releases/YEKDB_2.0.0_Release_Notes.md).

## [1.0.25] - 2026-12-28

Stage 5 adds a loopback server, Java wire client, JDBC driver, mandatory authentication,
persistent users and roles, and database and table grants. Update clients before switching servers.
See [upgrade instructions](docs/Releases/YEKDB_1.0.25_Release_Notes.md).

## [1.0.24] - 2026-12-23

### Stage 4 — SQL and programmability

- Add typed procedure variables, branching, loops, error handling and OUT parameters.
- Rewrite populated tables offline with literal defaults, checked conversion and rollback.
- Query JSON fields, containment, key existence, ARRAY overlap and rectangular matrices.

### Sprint 01-13

### Added

- Persist procedure definitions and metadata atomically in each database directory.
- Recover the procedure catalog when a database is selected and reject corrupt catalogs.
- Validate recovered procedure bodies against table, view and procedure dependencies.
- Add `DESCRIBE PROCEDURE` alongside the existing `SHOW PROCEDURES` metadata views.
- Cover restart recovery, metadata version retention, durable drops and corrupt-catalog handling.

## [1.0.23] - 2026-12-15

### Stage 3 — Transaction & Concurrency Control

- Integrate row locking, shared/exclusive locks, escalation, deadlock detection and durable MVCC row versions.
- Provide transaction snapshots, identity/timestamps, visibility rules, read-your-writes and phantom protection.
- Abort the complete transaction after stale-row write conflicts, restoring earlier writes and releasing snapshots and locks.
- Verify four UPDATE/DELETE conflict combinations, historical JOINs, concurrent vacuum and write skew.
- Record isolation matrices and measured concurrent, snapshot and vacuum benchmarks.
- Pass 2,163 core tests; launcher passes 14 with four platform-dependent skips.
- Publish verified JAR, Windows EXE, macOS arm64 DMG and SHA256 checksums through gated CI.

Snapshot Isolation permits write skew. Historical visibility scans and conservative vacuum retention remain documented limitations. V2 final is not released.

## [1.0.22] — 2026-12-09

### Added

- Cost-based multi-table JOIN planning on top of Sprint 01-07 statistics and the Sprint 01-08 cost model.
- Nested-loop, index nested-loop and hash JOIN physical algorithms with per-step cost estimates.
- `EXPLAIN` JOIN order, algorithm, index, estimated rows and cost output.
- `EXPLAIN ANALYZE` estimated/actual row error and estimated-cost/actual-time comparison.
- JOIN regression coverage for NULL keys, duplicates, outer JOIN preservation, index eligibility and safe fallback.

### Changed

- Independent INNER JOIN branches may be reordered by estimated cardinality; dependent chains and all outer JOIN chains retain SQL order.
- Core, CLI, launcher, packaging defaults and release automation are aligned to `1.0.22`.

### Safety

- Non-equality or unresolved JOIN conditions use the established nested-loop executor.
- NULL equality keys never match, duplicate matches are retained, and unmatched outer rows remain visible.
- No table, row, page, index or statistics on-disk format changes are introduced.

## [1.0.21] — 2026-12-07

### Added

- `ANALYZE table_name` for exact table and column statistics.
- Row count, NULL fraction, distinct count, non-NULL minimum/maximum and ten-bucket equi-depth
  histograms.
- Persistent index distinct-key, indexed-row and selectivity measurements.
- Per-database, versioned and CRC32C-protected statistics catalog with forced full-image WAL.
- SQL `SHOW STATISTICS [FROM] table_name` and terminal `\\statistics` / `\\stats` inspection.
- Persistence, interrupted-publication recovery, analyzer and SQL integration regression tests.

### Changed

- `CHECKPOINT` now checkpoints the statistics catalog WAL together with table and index storage.
- `DROP TABLE` and successful `ALTER TABLE` operations remove obsolete statistics.
- Core, CLI, launcher and packaging defaults are aligned to `1.0.21`.

### Safety

- A catalog image is forced to its WAL before the main catalog is atomically replaced.
- Generation-based startup redo is idempotent after an interrupted publication or commit marker.
- Statistics collection is rejected inside an active transaction and never changes table data.

## [1.0.20] — 2026-12-06

### Added

- Persistent B+ Tree index catalog stored in checksummed 4 KiB index pages.
- Versioned root-page metadata with generation, page-chain and payload checksums.
- WAL-before-index snapshots that distinguish structural split and merge generations.
- Startup redo for interrupted index-file publication with idempotent generation checks.
- On-demand physical and logical index integrity verification.
- Restart, split/merge crash recovery, repeated recovery and corruption regression tests.

### Changed

- `USE DATABASE` now restores durable indexes instead of rebuilding an empty session catalog.
- Core, CLI, launcher and packaging defaults are aligned to `1.0.20`.

### Safety

- A corrupt metadata header, root reference, page chain or page checksum fails startup explicitly.
- The index WAL is forced before the atomically replaced index file becomes visible.
- Existing table and data-page formats remain unchanged.

## [1.0.19] — 2026-12-05

### Added

- Derived free-space map with reclaimable tombstone bytes and logically empty page detection.
- Deleted-slot reuse for autocommit inserts, with transaction-aware reuse suppression for safe rollback.
- Slot-preserving `VACUUM table_name` that reclaims deleted payload bytes through the normal WAL path.
- Turkish, English, German and Russian resource bundles shared by setup, launcher preferences and the SQL terminal.
- Storage growth, slot stability, empty-page, VACUUM SQL and active-transaction safety tests.

### Changed

- Windows setup now asks for a language and persists it in the per-user YEKDB state directory.
- Launcher settings allow the language to be changed after installation; unsupported system locales default to English.
- Core, CLI, launcher and packaging defaults are aligned to `1.0.19`.

### Safety

- VACUUM never relocates active rows or changes page/slot IDs, so existing index pointers remain valid.
- VACUUM is table-scoped and rejected inside active transactions.
- The on-disk page format is unchanged; free-space metadata is rebuilt from durable pages.

## [1.0.18] — 2026-12-03

### Added

- Fixed-capacity, thread-safe LRU buffer pool on the real `PageManager` I/O path.
- Explicit page pin/unpin, dirty-frame tracking, page-level flush and all-pinned exhaustion errors.
- Persistent page LSN trailers and a queryable durable-WAL boundary for WAL-before-data enforcement.
- Cache hit/miss, physical page read/write, eviction and flush counters.
- Eviction, all-pinned, concurrent pin/unpin, dirty-page persistence and recovery regression tests.

### Changed

- Existing pages remain cached and dirty until eviction, checkpoint or orderly shutdown; newly
  allocated pages are materialized immediately to preserve the sequential file contract.
- Checkpoints flush dirty buffer frames only after their page LSN is durable in the WAL.
- Core, CLI, launcher, packaging defaults and release automation are aligned to `1.0.18`.

### Measured

- A repeatable 10,000-read workload over an eight-page working set reduced physical page reads
  from the uncached baseline of 10,000 to 8, with 9,992 cache hits and a 99.92% hit ratio. See
  `docs/Benchmarks/YEKDB_1.0.18_Buffer_Pool.md`.

## [1.0.17] — 2026-12-02

### Added

- Manual SQL `CHECKPOINT` and configurable automatic checkpoints via
  `yekdb.checkpoint.auto-records`.
- Active transaction snapshots with `firstLSN` / `lastLSN` and dirty-page snapshots with
  `recLSN`.
- Versioned, CRC32-protected checkpoint metadata written through an atomic file replacement.
- Checkpoint-aware recovery summaries and safe full-WAL fallback for absent, stale or corrupt
  metadata.
- Separate-JVM checkpoint crash injection, concurrency, idempotency, retention, dirty-page and
  automatic-checkpoint regression coverage.

### Changed

- Checkpoint ordering is WAL force, database/header flush, atomic metadata publication, then
  retention cleanup.
- WAL cleanup retains the earliest active transaction undo chain and an LSN high-watermark
  checkpoint anchor.
- Recovery begins at the validated safe checkpoint boundary instead of scanning the full retained
  history.
- Core, CLI and launcher versions are aligned to `1.0.17`.

### Measured

- The reproducible 128-update, seven-iteration benchmark reduced median analyzed WAL records from
  128 to 1 (99.219%) and median recovery initialization from 6.608 ms to 2.281 ms (65.473%) on the
  release verification host. See `docs/Benchmarks/YEKDB_1.0.17_Checkpoint_Recovery.md`.

## [1.0.16] — 2026-11-28

### Added

- Startup crash recovery with explicit analysis, redo and undo phases.
- Durable `TRANSACTION_BEGIN`, `TRANSACTION_COMMIT` and recovery-generated
  `TRANSACTION_ROLLBACK` WAL boundaries.
- Redo of committed page updates and rollback of transactions left incomplete by a crash.
- Final-page-image planning so repeated recovery converges without rewriting already-correct pages.
- Recovery summaries covering winners, losers, physical changes, idempotent skips and torn-tail repair.
- Separate-JVM forced-halt tests, repeated-recovery tests, malformed-sequence tests and corruption tests.

### Changed

- `StorageEngine.initialize()` now runs physical recovery before constructing `PageManager` or
  validating the page count.
- New databases discard an orphaned same-name WAL sidecar before creating their first WAL header.
- Core and launcher development versions are aligned to `1.0.16`.

### Compatibility

- Sprint 01-01 page records without transaction boundaries remain valid and are treated as
  implicitly committed.
- The V1 data-page and database-header formats remain unchanged.
- The UTF-8 transaction decision log remains independent from the binary physical WAL.

## [1.0.15 foundation] — physical WAL (not tagged by this change)

### Added

- Versioned binary physical WAL files next to Storage Engine data files.
- Strictly increasing, restart-safe log sequence numbers (LSNs).
- Transaction ID and page ID metadata for every physical page update.
- Complete before/after page images for updates and an empty before image for newly allocated pages.
- CRC32 protection and structural validation for every WAL record.
- Torn-tail detection and truncation to the last complete durable record.
- Unit and integration coverage for persistence, corruption, partial records and WAL-before-data
  ordering.

### Changed

- Storage Engine page writes now force their WAL record before modifying the data file.
- Writes made through the Storage Engine's exposed `PageManager` receive the same WAL-before-data
  protection, preserving existing RecordManager and B+ Tree call paths.

### Compatibility

- The UTF-8 `transaction.log`, `TransactionDurabilityLog` and `TransactionRecoveryManager` remain
  unchanged.
- Existing V1 database and table formats remain unchanged.
- The complete 2,054-test V1 regression suite passes.
- The latest existing tag is `v1.0.14`, so the next compatible release target is `v1.0.15` rather
  than `v0.1.0.15`.
