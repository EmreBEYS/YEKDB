# YEKDB Roadmap

This file tracks the current sprint boundary; the historical plan remains in README.md.

| Milestone | State |
| --- | --- |
| V1, Sprints 00-01–00-40 | Existing completed baseline |
| V2 preparation and storage, 01-00–01-06 | Existing baseline: WAL, recovery, checkpoint, buffer pool, free space and persistent indexes |
| Query optimization, 01-07–01-09 | Existing baseline: statistics, cost planning and JOIN planning |
| Row-level locking, 01-10 | Merged base, commit `e7ac3c1` |
| MVCC row versions, 01-11 | Implemented on the isolated feature branch; validation recorded in PROGRESS.md |

Sprint 01-11 includes durable transaction decisions, row-version chains, snapshots, visibility,
concurrent reader/writer behavior, rollback/savepoints and conservative VACUUM. Activation is
per database. Historical B+ tree access, finer VACUUM horizons, journal compaction and parallel
physical I/O remain follow-up work; they are not marked complete by this sprint.

No new release version is assigned. The feature branch is not merged by this task.

See [the Turkish technical document](docs/Design/YEKDB_01-11_MVCC_Row_Versions.md).

### Sprint 01-12 release gates

Stage 3 remains pending final benchmark, packaging and CI gates. Current evidence and remaining work: [STAGE_03_REPORT.md](docs/STAGE_03_REPORT.md).
