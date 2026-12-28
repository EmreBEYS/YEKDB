# YEKDB Roadmap

| Milestone | State |
|---|---|
| V1, 00-01 through 00-40 | Complete baseline |
| V2 storage preparation, 01-00 through 01-06 | Complete baseline |
| Query optimization, 01-07 through 01-09 | Released as Stage 2 |
| Row-level locking, 01-10 | Merged and included in v1.0.23 |
| MVCC row versions, 01-11 | Merged and included in v1.0.23 |
| Snapshot Isolation, 01-12 | Complete; test and benchmark evidence recorded |
| Stage 3 — Transaction & Concurrency Control | Complete; [v1.0.23 published](https://github.com/EmreBEYS/YEKDB/releases/tag/v1.0.23), JAR/EXE/DMG and checksums verified |
| Stage 4 — SQL and programmability, 01-13 through 01-16 | Complete in v1.0.24 |
| Stage 5 — Client-server and security, 01-17 through 01-20 | Complete in v1.0.25 |
| Stage 6 — Operations and V2 integration, 01-21 through 01-24 | [2.0.0 report](docs/V2_REPORT.md) |

Scope and known limits: MVCC activation is per database; historical reads use visibility scans; vacuum conservatively retains history while snapshots are active. Finer vacuum horizons, historical B+ tree access, journal compaction and cross-process concurrency remain follow-up work. Snapshot Isolation permits write skew.

See [Stage 3 report](docs/STAGE_03_REPORT.md), [snapshot policy](docs/SNAPSHOT_ISOLATION.md), [isolation matrix](docs/ISOLATION_MATRIX.md) and [benchmark](docs/CONCURRENCY_BENCHMARK.md).
