# YEKDB 2.0.0 technical report

## Scope and verification

The V2 line builds on V1 storage with crash recovery, checkpointing, buffering,
query planning, row locks, MVCC, procedures, schema tools, structured types,
the authenticated TCP service and JDBC. Stage 6 adds operational tooling and
a reproducible release check. See the [roadmap](../ROADMAP.md) for earlier stages.

| Sprint | Verification on Java 21 | Design |
|---|---|---|
| 01-21 | 2,192 core tests. TCP backup of an indexed table, failed restore after metadata damage, successful restore and SELECT | [Physical copy](Design/01-21-backup.md) |
| 01-22 | 2,194 core tests. Two authenticated sessions, rollback visibility, permissions, bounded slow log and three live terminal commands | [Diagnostics](Design/01-22-operations.md) |
| 01-23 | 2,196 core tests. Separate JVM crash and rollback, hit ratio, concurrent clients, V1 database read | [Benchmark and limitations](Benchmarks/V2.md) |
| 01-24 | Client alias and redirected input tests. PackageSmoke starts the executable server and launches the client and JDBC demo in distinct JVMs. It restores a disposable database and reads back 98765. | [Runbook](Releases/YEKDB_2.0.0_Release_Notes.md) |

The v1.0.12 tag passed 2,042 original tests unmodified. Its POM declares 1.0.0.
A separate pre-V2 snapshot a8783e7 had the same engine but three stale version
assertions expecting 1.0.0 instead of 1.0.12. These are distinct from the tagged
suite and current tests. V2BaselineCompatibilityTest checks V1 header round trips,
database format 1, table format 1 and metadata 0.0.6. No Stage 6 migration is required.

## Build and operate

Use a clean Java 21 environment. From the root run:

```sh
mvn clean install
mvn -f yekdb-jdbc/pom.xml clean verify
mvn -f yekdb-launcher/pom.xml clean verify
java demo/PackageSmoke.java
```

The root target contains the embedded terminal plus server and client JARs.
The shaded JDBC artifact lives in yekdb-jdbc/target. [Wire messages](WIRE_PROTOCOL.md)
and [JDBC examples](../yekdb-jdbc/README.md) describe the public client subset.
The release workflow checks SHA-256 for the four JARs and Windows and macOS installers.

## Operational boundaries

One process per data directory. Restrict filesystem access and use loopback only.
The TCP protocol has no TLS. Sessions share a command monitor. Diagnostics cannot
interrupt a running command. Restores require an absent database and trusted backup.
Bulk write and query latency regressed against the V1 workload. Investigate repeated
engine setup and WAL processing first. Neither production capacity nor unattended
long-term availability is established. Distributed operation, replication, sharding,
cluster failover, multi-region services and complete third-party SQL wire compatibility
remain out of scope.
