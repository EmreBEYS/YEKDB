# Sprint 01-15 · Offline migration plan

1. Back up the database directory with the database closed. Use one process, drain clients and finish transactions and snapshots. Inspect dependent views, procedures and triggers before changing columns. Drop and later recreate indexes because record positions can change. SQL rejects indexed rewrites and changes to constrained or referenced target columns.
2. Budget memory for the visible rows and disk for both a new table and a backup. Each ALTER is a separate operation. Run the statements in order, checking the result of each before continuing.

```sql
ALTER TABLE orders ADD COLUMN region STRING DEFAULT 'TR';
ALTER TABLE orders ALTER COLUMN quantity TYPE INT;
ALTER TABLE orders ALTER COLUMN region SET DEFAULT 'EU';
ALTER TABLE orders ALTER COLUMN region DROP DEFAULT;
ALTER TABLE orders DROP COLUMN obsolete;
```

3. ADD backfills existing rows with the literal or NULL. SET and DROP DEFAULT only affect future omitted values. Explicit NULL remains NULL. Without a default YEKDB requires a value for every column. TYPE validates the old default and each row. Fractional integers, overflow, lossy floating conversion and invalid lengths or structured values abort the statement.
4. Check row counts, representative values and queries after reopening. Recreate indexes and refresh statistics. To undo a **successful** destructive migration restore the offline backup.

## Failure handling

The engine copies visible records with their logical IDs to a fresh data file, checks the count and closes storage before installation. It saves originals for schema, data, WAL and checkpoint files, writes a pending manifest, then replaces files with same-filesystem atomic moves. Removing the manifest commits the operation. An exception or catalog restart with a pending manifest restores the originals. Do not manually delete the pending directory. This is process-interruption recovery, without a power-loss guarantee or multi-process coordination.

Run `./yekdb-launcher/mvnw -f pom.xml -Dtest=AlterTableDataPreservationRegressionTest test` for failed second-row conversion, invalid default, restart, backfill, projection and interrupted publication tests.
