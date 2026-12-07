# YEKDB v1.0.21 — Table and Column Statistics

YEKDB 1.0.21 is the Sprint 01-07 target. It adds explicit table analysis and a durable statistics
catalog for future cost-based planning work.

## Highlights

- `ANALYZE table_name` with exact active-row measurements.
- Per-column NULL fraction, distinct count, minimum, maximum and equi-depth histograms.
- Persistent B+ Tree index selectivity based on distinct keys and indexed rows.
- `SHOW STATISTICS [FROM] table_name` plus `\\statistics` and `\\stats` terminal commands.
- Versioned, checksummed per-database catalog with WAL-before-catalog publication.

## Recovery and safety

- Complete catalog images are forced to the statistics WAL before atomic publication.
- Generation-based startup redo safely completes interrupted updates and missing commit markers.
- Catalog payloads and WAL images are protected by CRC32C and bounded decoding.
- Existing table, row, index and data-page formats remain unchanged.
- Schema changes invalidate obsolete statistics; DML snapshots refresh only on explicit ANALYZE.

## Verification

- Analyzer unit coverage for NULLs, duplicates, bounds, histograms and index selectivity.
- Clean restart and interrupted-publication recovery coverage.
- SQL and terminal command integration coverage.
- Full core and launcher regression suites remain release gates.

## Compatibility

- Java 21 remains required.
- Statistics catalog format version is `1`.
- Existing databases without a statistics catalog open normally; the files are created by the first
  successful ANALYZE.
