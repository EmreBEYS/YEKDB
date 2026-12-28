# Server diagnostics

Use an authenticated admin session. SHOW HEALTH returns session and transaction
counts, command failures, mean execution time in ms, locks, waiters, deadlocks and
the buffer hit ratio. SHOW SESSIONS and SHOW TRANSACTIONS list logged-in clients
and current transaction owners. Session IDs are local to a server lifetime.
SHOW LOCKS and SHOW DEADLOCKS expose the JVM registry snapshot and recent cycles.
SHOW BUFFER POOL aggregates page counters across all engines in this JVM, including
closed pools. Counters are approximate under concurrent updates.

After USE DATABASE, SHOW WAL lists file sizes and modification times.
SHOW CHECKPOINTS reads status and checkpoint LSN from each metadata file.
SHOW SLOW QUERIES retains the latest 100 slow commands in memory, with UTC time,
session, allowlisted verb, duration and outcome. No SQL literals are stored.
Set -Dyekdb.slow.ms=250 before startup to configure the threshold.
The timer excludes lock queue time, authentication, report queries and network I/O.
Metrics reset on restart. Reports wait for the current serialized command to finish.

The embedded terminal supports `\buffers`, `\locks` and `\deadlocks` for its own
JVM. Use a wire client to inspect another server. These read-only reports require
no file migration.
