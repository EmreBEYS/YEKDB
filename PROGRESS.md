# YEKDB Progress

## Stage 6 — Operations and V2 integration (2.0.0)

[Verification, packaging and known limitations](docs/V2_REPORT.md) cover 01-21 through 01-24.

## Stage 5 — Client-server and security (v1.0.25)

Sprints 01-17 through 01-20 add TCP sessions, the wire client, JDBC and server access controls.
See [deployment and limitations](docs/Releases/YEKDB_1.0.25_Release_Notes.md).

## Stage 4 — SQL and programmability (v1.0.24)

Sprints 01-13 and 01-14 bring durable procedures and control flow. Sprint 01-15 adds [offline migrations](docs/SCHEMA_MIGRATIONS.md). Sprint 01-16 adds [JSON and ARRAY queries](docs/STRUCTURED_INDEXES.md). Core regression passed all 2,183 tests.

## Stage 3 — completed and released (2026-12-15)

Sprint 01-12 and Stage 3 are complete. [PR #16](https://github.com/EmreBEYS/YEKDB/pull/16) merged as 9b917cccc18e1434cb7fcbec5f55e25557f85c21. [v1.0.23](https://github.com/EmreBEYS/YEKDB/releases/tag/v1.0.23) includes JAR, Windows EXE, macOS arm64 DMG and checksums. Core: 2,163 passed, zero failures/errors/skips. Launcher: 14 passed, four platform-dependent skips. All four CI gates and release checksum verification passed. See [closure report](docs/STAGE_03_REPORT.md).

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

Historical Sprint 01-11 validation ended before merge/release; it is now included in v1.0.23.
