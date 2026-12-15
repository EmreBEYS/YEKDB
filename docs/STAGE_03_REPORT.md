# Stage 3 completion report — 2026-12-15

Status: **complete and released as v1.0.23**. The next stage has not been started.

## Implementation

Stage 3 integrates Sprint 01-10 row-level locking, shared/exclusive locks, escalation and deadlocks; Sprint 01-11 durable MVCC row-version chains and visibility; and Sprint 01-12 transaction-wide Snapshot Isolation, write-conflict aborts, snapshot lifecycle and conservative vacuum safety.

Changed production classes: QueryExecutor, RecordManager, MvccSnapshot and new MvccWriteConflictException. Core/launcher version metadata and packaging defaults are 1.0.23. Snapshot conflicts roll back the complete transaction, including earlier writes, and release snapshots and locks even if rollback throws. Snapshots expose process-local IDs and timestamps while preserving the prior constructor.

MvccSqlIntegrationTest covers dirty reads, repeatable reads, own writes, all four UPDATE/DELETE conflict combinations, phantom protection, write skew, prior-write rollback/lock release, historical JOIN and concurrent vacuum. Existing suites exercise WAL, checkpoint, recovery, storage/index/planner/JOIN regressions and snapshot cleanup on rollback failures.

## Validation

| Check | Result |
|---|---|
| Baseline core tests | 2,154 passed; zero failures/errors/skips |
| Final clean test | 2,163 passed; zero failures/errors/skips |
| Final clean verify | 2,163 passed; zero failures/errors/skips |
| Final clean package | 2,163 passed; zero failures/errors/skips; v1.0.23 JAR built |
| Launcher clean verify | 14 passed; four platform-dependent skips; zero failures/errors |
| GitHub core and launcher jobs | Passed |
| GitHub Windows x64 EXE and macOS arm64 DMG builds | Passed |
| Release SHA256 verification | Passed for JAR, EXE and DMG |

Local Windows jpackage rejected its sandbox destination; packaging was subsequently completed and verified on GitHub's Windows runner. Platform GUI installation was not interactively exercised in this session.

## Measured benchmark

Four workers, 80 attempts per workload, one smoke run without warm-up. Read-only: 103.97 attempt TPS, mean 37.318 ms, P95 49.386 ms. Mixed: 51.69 TPS, mean 59.372 ms, P95 90.442 ms. Different rows: 33.08 TPS, mean 118.234 ms, P95 146.159 ms. Same row: 53.71 attempt TPS, mean 71.807 ms, P95 89.206 ms, 60 conflicts/aborts and 20 commits (about 13.43 committed TPS).

50 durable transactions: snapshot creation/BEGIN mean 2.419 ms; COMMIT/release mean 2.056 ms; peak registered snapshots 1, final 0. A pinned reader retained 21 versions during 20 writes (665.425 ms); pinned vacuum took 30.728 ms and retained 21; after reader commit vacuum took 90.207 ms and left one version. These measurements are not production capacity estimates. See CONCURRENCY_BENCHMARK.md for method and limits.

## Known limitations

Snapshot Isolation is selected by REPEATABLE READ on MVCC-enabled databases and permits write skew. Default READ COMMITTED refreshes per statement. Historical reads use visibility scans instead of current-only B+ tree pointers. Vacuum conservatively defers reclamation while any snapshot is active, protecting undo and readers; long readers retain history. One JVM owns a database. Legacy databases retain locking behavior until MVCC activation. Other SQL isolation keywords are not newly certified as separate MVCC implementations by this sprint.

## Git and delivery

- Implementation commit: a33bd16de8249edfefe9d96ea85cb6beacd471bc (parent db38d3273600b8f9ff8e8495e5d2b19dbcec715e).
- [PR #16](https://github.com/EmreBEYS/YEKDB/pull/16), merged as 9b917cccc18e1434cb7fcbec5f55e25557f85c21.
- [Final PR validation](https://github.com/EmreBEYS/YEKDB/actions/runs/49470432977).
- [Release workflow](https://github.com/EmreBEYS/YEKDB/actions/runs/49470638835).
- [v1.0.23 release](https://github.com/EmreBEYS/YEKDB/releases/tag/v1.0.23).
- Assets: yekdb-1.0.23.jar, YEKDB-Setup-1.0.23.exe, YEKDB-1.0.23-arm64.dmg and three SHA256SUMS files.

README, ROADMAP, CHANGELOG and PROGRESS are closed only after verifying successful release publication and assets. No v2.0.0 final release was created.
