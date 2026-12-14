# YEKDB Progress

## Sprint 01-11 — MVCC Row Versions

- Base: `e7ac3c1`, merged Sprint 01-10; Java 21, Maven, JUnit 5.
- Branch: `feature/sprint-01-11-mvcc-row-versions`.
- Existing TransactionManager extended with shared transaction state, durable per-database IDs and decisions.
- Versioned record metadata and physical previous-page/slot references added with legacy deserialization support.
- Snapshot visibility, READ COMMITTED statement refresh and REPEATABLE READ history implemented.
- Row X/intention locks retained; stale writers fail instead of losing committed changes.
- Savepoint/rollback undo and conservative, snapshot-safe VACUUM implemented.
- SQL integration is opt-in per database, remembered by its durable transaction journal.
- WAL, one-frame buffer eviction, checkpoint, restart and forced-exit recovery exercised.
- README, roadmap and Turkish technical documentation added/updated.

Initial baseline: **2,114 passed, 0 failed, 0 errors, 0 skipped**.
Final validation: **2,154 passed, 0 failed, 0 errors, 0 skipped**, including 40 new MVCC tests.
All completion criteria for the documented opt-in scope passed.
See [Sprint 01-11 validation](docs/Benchmarks/Sprint_01-11_Validation.md).

Known limits: visibility scans instead of historical B+ tree access; no cleanup while any
snapshot is active; serial physical I/O within a database; no concurrent multi-process access;
no transaction-journal compaction or oversized-row support.

No merge or release performed. Application version remains 1.0.22.
