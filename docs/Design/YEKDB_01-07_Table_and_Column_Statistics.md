# YEKDB 01-07 Table and Column Statistics

## Scope

Sprint 01-07 gives the query planner a durable, measurable description of table data without
changing the V1 table, row, index or data-page formats. Collection is explicit and table-scoped:

```sql
ANALYZE events;
SHOW STATISTICS events;
SHOW STATISTICS FROM events;
```

The terminal aliases are `\\statistics events` and `\\stats events`.

## Measurements

`ANALYZE` performs one logical full-table read and records:

- exact active row count;
- NULL count and `NULL count / row count` fraction per column;
- exact non-NULL distinct count;
- non-NULL minimum and maximum;
- up to ten equi-depth histogram buckets with inclusive bounds, rows and distinct values;
- index distinct-key and pointer counts;
- index selectivity as `distinct keys / indexed rows` (zero for an empty index).

NULL values are excluded from distinct counts, bounds and histograms. Empty tables have zero row,
NULL and distinct counts, zero NULL fractions, no bounds and empty histograms.

## Durable catalog and recovery

Each database stores `statistics/catalog.yks` and `statistics/catalog.yks.wal`. The catalog header
contains a format version, monotonic generation, payload length and CRC32C. The payload uses a
bounded binary codec for table, column, histogram and index records; it does not rely on Java object
serialization.

Every mutation follows this order:

1. Encode the complete next catalog generation.
2. Write and force the full image plus checksum to the statistics WAL.
3. Write and force a temporary catalog sibling.
4. Atomically replace the visible catalog where supported.
5. Append and force the WAL commit marker.

Startup validates the WAL image and main catalog. A complete WAL generation newer than the main
file is replayed. A missing commit marker is completed after publication. Repeated recovery is a
no-op once the generations match.

## Lifecycle and consistency

- `ANALYZE` is rejected inside an active transaction.
- DML does not rewrite the catalog; values remain a deliberate snapshot until the next ANALYZE.
- `DROP TABLE` removes that table's catalog entry.
- Successful `ALTER TABLE` removes the old entry because column identity or type may have changed.
- `CHECKPOINT` rewrites the current complete image and commit marker into the catalog WAL.
- `SHOW STATISTICS` verifies that the table still exists and reports a clear error when no snapshot
  has been collected.

## Verification

Coverage includes numeric and textual bounds, NULLs, duplicates, histograms, non-unique index
selectivity, clean restart, missing catalog redo from an uncommitted WAL image, SQL display,
terminal parsing, schema invalidation and the complete core regression suite.
