# YEKDB wire protocol v1

Use a TCP connection to 127.0.0.1 (default port 7417). This version assumes trusted
local peers. Login is mandatory since 1.0.25. There is no TLS. Upgrade both peers together. Send one SQL request at a time. EOF ends
the session and rolls back an open transaction.

All numbers use network byte order. Tags are one byte, versions are unsigned
16-bit integers and all other numbers are signed 32-bit integers. A string is
a byte length followed by that many UTF-8 bytes (maximum 8 MiB). Only a cell
may have length -1, indicating SQL NULL. Length zero represents empty text.

| Direction | Message | Fields in order |
|---|---|---|
| Client | Handshake | ASCII YEKD followed by version 1 (hex 59 45 4B 44 00 01) |
| Server | 7 AUTH | no fields |
| Client | 7 AUTH | username string, password string |
| Server | 1 READY | version 1 |
| Client | 2 QUERY | SQL string, including any embedded newlines |
| Server | 3 META | column count (0–65535), then name and SQL type strings per column |
| Server | 4 ROWS | batch size (1–128), then cells in row-major order using META width |
| Server | 5 DONE | affected count, message string |
| Server | 6 ERROR | numeric code, message string |

Success consists of META, zero or more ROWS, then DONE. Even an empty SELECT
includes its columns. Values use the engine's text representation. For legacy
results without metadata, column names are column1, column2, etc. with type TEXT.
An interrupted response without DONE is incomplete. Reconnect after malformed
data or transport failure and check the transaction outcome before retrying writes.

| Code | Meaning | Connection |
|---|---|---|
| 1001 | Invalid magic or unsupported version | Closed |
| 1002 | Invalid opcode, length or encoding | Closed |
| 2001 | SQL, selection or execution error | Reusable |
| 2002 | Another connection owns the database transaction | Reusable |
| 2800 | Authentication failed | Closed |
| 4250 | Permission denied | Reusable |

## Java 21 client

Run `mvn package` and add the resulting `target/yekdb-*-client.jar` to the
application classpath. The client has no third-party dependencies. With a new
data directory, run the following once inside a method that throws IOException.

```java
try (var db = new com.yekdb.client.YekdbClient("127.0.0.1", 7417, "admin", System.getenv("YEKDB_ADMIN_PASSWORD"))) {
    db.execute("CREATE DATABASE demo");
    db.execute("USE DATABASE demo");
    db.execute("CREATE TABLE items (id INT, label STRING)");
    db.execute("BEGIN");
    db.execute("INSERT INTO items (id, label) VALUES (1, 'İzmir')");
    db.execute("COMMIT");
    var summary = db.stream("SELECT * FROM items", batch -> {
        for (var row : batch) System.out.println(row);
    });
    System.out.println(summary.columns());
}
```

`execute` collects rows into a Result. `stream` passes each immutable batch
to a callback and returns a Summary. Do not issue another query on that connection
from the callback. Catch `YekdbClient.ServerError` and inspect `code()` for SQL
and busy errors. Transport failures are IOExceptions. The engine still builds
the query result in memory before the server sends batches.

## Catalog discovery extension for v1

These authenticated, read-only QUERY strings use the existing META, ROWS and DONE
frames. The handshake stays at 1. Commands ignore case and accept a trailing semicolon.
They never change the selected database or start a transaction.

| Request | STRING fields |
| --- | --- |
| SHOW DATABASES | database_name |
| SHOW TABLES | table_name |
| SHOW CATALOG | kind, database_name, table_name, column_name, data_type, is_current, active_tx |

SHOW DATABASES lists databases visible through CONNECT. SHOW TABLES requires
a selected database. Tables are visible with a database or table grant for
SELECT, INSERT, UPDATE or DELETE. Direct grants and roles both apply. Admin
sees all objects. Visibility alone does not grant read access to table data.

SHOW CATALOG returns one snapshot. DATABASE rows come first and use lowercase
true or false for is_current and active_tx (ownership by this session). Each
visible TABLE in the current database is followed by COLUMN rows in declaration
order. Unused fields are empty strings. No selection yields only DATABASE rows.
Revoking CONNECT hides that database on the next snapshot. A different
transaction owner can return BUSY (2002). The client can refresh once it ends.

YekDBAdmin requests SHOW CATALOG on connect, after successful statements and
on refresh. It falls back to manual names if the initial probe returns SQL
error 2001, as on servers predating this extension.
