# Concurrency benchmark — 2026-12-15

Java 21.0.11, Windows, four workers and 20 transactions per worker; fresh MVCC database with four rows per scenario. Standalone SnapshotBenchmark main; no warm-up or repeated independent runs. Wall-clock TPS includes worker/session setup; latency covers BEGIN, SELECT, optional UPDATE and completion. These are smoke measurements, not capacity estimates. TPS counts attempts including aborts; conflicts are not retried. Mixed has two read-only workers and two writers.

| Scenario | Attempts | Attempt TPS | Mean ms | P95 ms | Conflicts/aborts |
|---|---:|---:|---:|---:|---:|
| read-only | 80 | 103.97 | 37.318 | 49.386 | 0 |
| mixed | 80 | 51.69 | 59.372 | 90.442 | 0 |
| different-row | 80 | 33.08 | 118.234 | 146.159 | 0 |
| same-row | 80 | 53.71 | 71.807 | 89.206 | 60 |

The same-row run committed 20 of 80 attempts (approximately 13.43 committed TPS). Other scenarios committed every attempt. Counts are expected write-conflict or lock errors; unexpected errors fail the harness.

## Snapshot and vacuum measurements

50 sequential durable transactions: mean BEGIN/snapshot creation 2.419 ms, mean COMMIT/snapshot release 2.056 ms. These include journal force cost and are not isolated object-allocation timings. Peak registered snapshots: 1; final: 0.

A pinned read transaction remained active during 20 committed updates (665.425 ms total). The row's version chain grew to 21 versions. Vacuum while pinned took 30.728 ms and retained all 21. After reader commit, vacuum took 90.207 ms and left one version. The harness asserts the pinned value remains 0 and validates these counts. This is a reproducible example of long readers retaining history; it is not a statistical overhead comparison against a control workload. Current vacuum conservatively skips reclamation while any snapshot is active.

Run after Maven test compilation with `java -cp "target/classes;target/test-classes" com.yekdb.transaction.SnapshotBenchmark` on Windows; use a colon classpath separator on Unix. The harness retains temporary benchmark databases for inspection. Dedicated concurrency tests separately use barriers and latches for correctness.
