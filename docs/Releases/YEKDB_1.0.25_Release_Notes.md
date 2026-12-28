# YEKDB 1.0.25 — Stage 5 · Client-server and security

- 01-17 introduces the loopback TCP server with session-owned transactions and disconnect rollback.
- 01-18 adds framed results and a standalone Java client.
- 01-19 adds the Java 21 JDBC module, parameter binding and transaction methods.
- 01-20 requires login and checks database, table and role grants on each command.

## Upgrade and first start

Upgrade both ends together. Older clients do not implement the AUTH message.
Use one server per data directory. Protect that directory with OS permissions.
Provide a strong unique YEKDB_ADMIN_PASSWORD through the environment on first start.
Run `java -cp yekdb-1.0.25.jar com.yekdb.server.YekdbServer --data ./data --port 7417`.
After initialization, remove the bootstrap variable from the server environment.
Restarting uses the existing admin account. Back up .yekdb-access with the data.
The catalog stores PBKDF2-HMAC-SHA256 hashes with 600,000 iterations and individual 16-byte salts.

Use only on a trusted local machine. The server binds to 127.0.0.1 and sends credentials
and SQL over unencrypted TCP. Embedded access and direct filesystem access bypass
server permissions. Use the dedicated JDBC JAR or the Java client JAR alongside Java 21.

## Example administration

Connect as admin to a server containing demo.items. Replace the password placeholder
with a unique secret before sending these statements one at a time.

```sql
CREATE USER analyst IDENTIFIED BY '<unique password>'
CREATE ROLE readers
GRANT CONNECT ON DATABASE demo TO readers
GRANT SELECT ON TABLE demo.items TO readers
GRANT readers TO analyst
REVOKE SELECT ON TABLE demo.items FROM readers
REVOKE readers FROM analyst
```

Names are case-sensitive. A login needs CONNECT to select a database.
SELECT, INSERT, UPDATE and DELETE apply to DATABASE demo or TABLE demo.items.
Grants are additive across direct and role permissions. A table revocation does
not cancel a database grant. All joined sources need SELECT. Only admin may
manage accounts, run DDL or call procedures. Views and triggers execute according
to their stored definitions. Review them before granting access. Permissions bind
to names, so revoke stale grants before replacing objects. Catalog updates persist
independently of SQL transactions.

See [wire messages](../WIRE_PROTOCOL.md) and [JDBC examples](../../yekdb-jdbc/README.md).
