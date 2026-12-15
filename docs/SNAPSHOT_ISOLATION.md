# Snapshot Isolation — Sprint 01-12

MVCC databases use `BEGIN ISOLATION LEVEL REPEATABLE READ;` for a transaction-wide snapshot. Default `BEGIN` remains READ COMMITTED with a fresh statement snapshot. Snapshot Isolation is not Serializable: write skew across different rows is possible.

TransactionRegistry serializes snapshot capture and transaction completion. Each immutable snapshot records a process-local ID, creation timestamp, owner transaction, exclusive transaction-ID boundary and the transactions active at capture. Commit decisions remain in the durable transaction journal; visibility requires both a committed decision and inclusion in the snapshot. Transactions active at capture stay excluded even after committing. Own writes remain visible.

RecordManager traverses version chains using xmin/xmax. Updates preserve previous versions; deletes mark xmax. Row locks serialize changes to the same logical row. After acquiring a lock, a writer checks for a newer committed version or deletion outside its snapshot. MvccWriteConflictException aborts the entire transaction, undoes previous writes, releases its snapshot and releases transaction locks. Retry requires a new BEGIN. A writer waiting behind a rolled-back writer may proceed.

COMMIT and ROLLBACK remove registered snapshots. Existing rollback-failure and restart tests cover cleanup and durable decisions. Snapshot identities are diagnostic and are not persisted across process restarts.

Vacuum conservatively skips reclamation while any snapshot is active, retaining all versions potentially needed by readers or savepoint undo. A long-running reader therefore pins history until completion. Historical SELECTs deliberately use a visibility scan because current B+ trees contain head pointers only; JOIN inputs share the session snapshot. Historical index scans are not implemented.

Legacy databases keep their existing locking behavior until MVCC is enabled. MVCC is not automatically enabled for every existing database. Cross-process access is unsupported. Other SQL isolation keywords retain legacy policies and have not been newly certified as independent MVCC isolation modes by this sprint.
