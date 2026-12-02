# YEKDB 01-03 Checkpoint System

## Scope

Sprint 01-03 adds restart-safe checkpoints to the v1.0.16 physical WAL and crash-recovery design.
Each physical data file owns a `.wal` sidecar and an atomically replaced `.checkpoint` metadata
sidecar. SQL `CHECKPOINT` checkpoints every `.data` file in the selected database. Low-level users
can call `StorageEngine.checkpoint()` directly.

Automatic checkpoints are disabled by default and can be enabled with the non-negative WAL-record
interval system property `yekdb.checkpoint.auto-records`, or with `CheckpointConfig` when creating a
`StorageEngine`.

## In-memory tables

- Active Transaction Table: transaction ID to `firstLSN` and `lastLSN`.
- Dirty Page Table: page ID to the first update since the last checkpoint (`recLSN`).

WAL page updates are forced before data-file writes. Data pages are allowed to remain dirty until a
checkpoint or orderly shutdown. A checkpoint captures both tables, flushes every dirty page, and
then clears the in-memory Dirty Page Table.

## Durable ordering

The checkpoint critical section is serialized with physical writes and transaction boundaries:

1. Refresh the active and dirty tables from the validated WAL.
2. Append and force a `CHECKPOINT` WAL record carrying the transaction-ID high-watermark.
3. Update the database-header checkpoint time and force the data file.
4. Atomically replace versioned checkpoint metadata containing a CRC32 checksum.
5. Atomically replace the WAL with the safely retained suffix.

A crash before metadata replacement leaves the previous metadata and full prior WAL intact. A crash
after metadata replacement is safe because the data file was already forced. The checkpoint WAL
anchor preserves monotonic LSN and transaction-ID allocation after cleanup.

## Safe WAL boundary

After the full data flush, no dirty page requires older redo. The cleanup boundary is therefore the
checkpoint LSN unless an active transaction has an earlier `firstLSN`. In that case the earliest
active `firstLSN` wins, preserving its BEGIN record and complete before-image undo chain. WAL records
at and after that boundary are retained.

## Recovery and fallback

Recovery trusts metadata only when its checksum, structure and referenced checkpoint WAL anchor all
validate. It scans from `safeWalLsn`; otherwise it scans the complete retained WAL. Because cleanup
never discards an active undo chain and occurs only after the data flush and metadata publication,
the fallback is safe even when the metadata file is missing or corrupt.

Checkpoint records do not change transaction state. Incomplete transactions are undone exactly as
in v1.0.16 and receive a forced rollback record only after restored pages are synced. Repeated
recovery remains idempotent.

## Verification

Coverage includes manual SQL, configurable automatic checkpoints, active transaction retention,
dirty-page `recLSN`, concurrent writers, metadata corruption fallback, WAL cleanup, repeated
recovery and a separate-JVM forced halt immediately after a checkpoint containing an active
transaction.
