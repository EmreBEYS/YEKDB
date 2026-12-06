# YEKDB v1.0.20 — Persistent B+ Tree Indexes

YEKDB 1.0.20 completes Sprint 01-06 by making B+ Tree indexes durable across clean restarts and
recoverable after an interrupted structural update.

## Highlights

- Dedicated per-database persistent index file with fixed 4 KiB pages.
- Versioned root-page metadata and CRC32C protection for metadata, pages and catalog payload.
- WAL-before-index publication for ordinary mutations, splits and merges.
- Idempotent startup redo when a crash interrupts index-file replacement or commit marking.
- Automatic durable index loading during `USE DATABASE`.
- Physical and logical integrity reporting through `IndexManager.verifyPersistentIntegrity()`.

## Recovery and safety

- The WAL image is forced before the index file is replaced.
- Generation checks prevent duplicate redo on repeated startups.
- Torn WAL tails are repaired at the last complete record.
- Corrupt root metadata, page identity, page chain or checksums are rejected explicitly.
- Existing table, row and data-page formats are unchanged.

## Verification

- Clean close and restart without table backfill.
- Crash between split WAL and durable index publication.
- Merge and root contraction persistence.
- Repeated, idempotent recovery.
- Corrupt metadata and corrupt index-page rejection.
- SQL-level catalog restoration after `USE DATABASE`.
- Full core and launcher regression suites.

## Compatibility

- Java 21 remains required.
- Index files use format version `1`.
- Databases without an index file open with an empty index catalog and create the file on the first
  index definition.
