# YEKDB v1.0.23 — Stage 3: Transaction & Concurrency Control

This release integrates Sprint 01-10 row-level locking, Sprint 01-11 durable MVCC row versions and Sprint 01-12 snapshot isolation.

- Shared/exclusive row locks, lock escalation and deadlock detection with table-lock compatibility.
- Transaction-wide snapshots using BEGIN ISOLATION LEVEL REPEATABLE READ on MVCC-enabled databases.
- Immutable snapshot identity, timestamp, visibility boundary and active-transaction set.
- First-committer-wins row conflicts abort the entire transaction and release snapshots and locks.
- Read-your-writes, stable historical reads, insert/delete phantom protection and vacuum-safe history.
- Durable transaction decisions, WAL, checkpoint and crash-recovery regression coverage.
- Isolation evidence matrix, write-skew example and reproducible concurrency benchmark.

Snapshot Isolation permits write skew and is not Serializable. Historical reads use visibility scans instead of current-only index pointers. Vacuum conservatively defers reclamation while snapshots are active. Legacy databases retain their existing locking behavior until MVCC is enabled. One JVM owns a database.

Release publication requires core and launcher tests plus Windows x64 and macOS arm64 packaging jobs. The release includes only assets produced by that successful workflow. See docs/STAGE_03_REPORT.md and docs/CONCURRENCY_BENCHMARK.md for validation and measurement limits.
