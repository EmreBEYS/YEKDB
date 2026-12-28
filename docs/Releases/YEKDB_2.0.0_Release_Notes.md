# YEKDB 2.0.0 · Operations and V2 release

Java 21 is required. The release provides a standalone server, command-line client,
JDBC driver, embedded terminal and desktop installers. All four Java artifacts are
independent. Use only the driver on the JDBC application's classpath.

## Try it locally

Set YEKDB_ADMIN_PASSWORD to a unique secret for the initial server process.
Use a new directory for this example. Start the server on loopback.

```sh
java -jar yekdb-server-2.0.0.jar --data ./demo-data --port 7417
```

In a second terminal set YEKDB_USER to admin and YEKDB_PASSWORD to the same secret.
The command-line client can also prompt on an interactive console.

```sh
java -jar yekdb-client-2.0.0.jar 7417
```

Enter one command per line. Use a new database name and backup label on repeated runs.

```sql
CREATE DATABASE demo
USE DATABASE demo
CREATE TABLE items (id INT, label STRING)
INSERT INTO items (id, label) VALUES (42, 'hello')
BACKUP DATABASE demo TO 'nightly'
SHOW HEALTH
SHOW WAL
SHOW CHECKPOINTS
```

Use `\q` to exit. To restore, copy the complete .backups/nightly folder into
the .backups directory of an isolated data root. Start a server on that root,
authenticate as its admin and run `RESTORE DATABASE demo FROM 'nightly'`.
The destination must be absent. Verify with USE DATABASE demo and SELECT * FROM items.
Access rules are separate from the physical backup.

Run the [JDBC demo](https://github.com/EmreBEYS/YEKDB/blob/v2.0.0/demo/JdbcDemo.java)
from the checkout with the downloaded JAR in the current directory.

```sh
java -cp yekdb-jdbc-2.0.0.jar demo/JdbcDemo.java 7417
```

## Upgrade and limits

Back up the data root and .yekdb-access separately before upgrading. Stop the old
process first. No new file format or wire version is introduced in Stage 6.
Use a single owner per data root, trusted local clients and OS permissions.
There is no TLS. Server commands serialize and an explicit transaction reserves
its database. Physical backup pauses other commands. No replication, sharding,
automatic failover or PostgreSQL/MySQL protocol compatibility.

The small local SQL benchmark measured slower execution than V1, especially for
bulk writes. Review the [technical report](https://github.com/EmreBEYS/YEKDB/blob/v2.0.0/docs/V2_REPORT.md)
before choosing a workload. This release does not establish production capacity.
