# Stage 3 validation — 2026-12-15

Implementation and local verification are complete. Stage 3 release publication remains gated by GitHub CI and platform packaging; this report does not mark the release complete before those gates pass.

## Implementation

Baseline tree matches GitHub main d0212d2de315147f2ef58d1a07d85f8af4331cfb and includes Sprint 01-10 row locks and Sprint 01-11 durable MVCC. Sprint 01-12 adds typed write-conflict failures that abort the complete transaction, restore earlier writes and release snapshots and locks even if rollback throws. Snapshots expose process-local IDs and creation timestamps while retaining the existing constructor.

Changed production classes: QueryExecutor, RecordManager, MvccSnapshot, new MvccWriteConflictException. Version metadata is updated in core and launcher. MvccSqlIntegrationTest adds phantom protection, write skew, four UPDATE/DELETE conflict combinations, rollback/lock release, historical JOIN and concurrent vacuum cases. SnapshotBenchmark provides reproducible measurements.

## Local verification

- Baseline: 2,154 tests, zero failures/errors/skips.
- Final core clean test: 2,163 tests, zero failures/errors/skips.
- Launcher clean verify: 18 discovered, 14 passed, four platform-dependent skips, zero failures/errors.
- Core clean verify and clean package are release gates; final logs are retained in the working checkout.
- Benchmark covers concurrent read-only, mixed, different-row and same-row writing; snapshot creation/release; pinned-reader version retention and vacuum. See CONCURRENCY_BENCHMARK.md for measured values and limits.

## Isolation and limitations

Snapshot Isolation is selected by REPEATABLE READ on an MVCC-enabled database and permits write skew. Default READ COMMITTED refreshes at statement boundaries. Historical reads use visibility scans rather than current-only B+ tree pointers; JOIN inputs share the snapshot. Vacuum conservatively defers reclamation while any snapshot is active, preserving undo and pinned history; long readers therefore retain versions. One JVM owns a database. Legacy databases retain locking behavior until MVCC is enabled. Benchmark figures are small, single-run smoke measurements.

## Release gates

Latest observed published release: v1.0.22. Core and launcher are prepared as v1.0.23. The release workflow runs core/launcher tests and Windows x64/macOS arm64 packaging on the PR; publication requires all jobs to pass after merge to main. It attaches JAR, EXE, DMG and checksums produced by the successful workflow. No v2.0.0 final release is planned by this sprint.

Merge, CI run and release references are recorded in the final delivery once verified. Stage 3 roadmap completion must wait for successful publication and asset verification.
