# YEKDB 2.1.0 · YekDBAdmin

Open **YekDBAdmin** from the Launcher sidebar to browse a local data directory or connect to a running YEKDB server on 127.0.0.1. The interface is in Turkish.

- Double-click a database to load its tables and column types. Double-click a table to preview up to 100 rows.
- Press F5 or Ctrl+Enter to run a single SQL statement or selection. Export the result grid to CSV.
- Use the server menu to inspect health, sessions, locks and slow queries with an administrator account.
- Use SHOW DATABASES, SHOW TABLES and SHOW CATALOG over the existing v1 protocol. Discovery respects direct and role-based permissions. Refresh to see changes made by other sessions.

## Installation and upgrade

Choose the Windows x64 installer or the Apple silicon DMG for the graphical client. The server, CLI, JDBC driver and embedded engine are separate Java 21 downloads. Verify downloads against the accompanying SHA-256 files.

Back up your data and stop the previous process before upgrading. Never open the same data directory in the local editor and another process simultaneously. Use the server connection for a server-managed directory.

To start a new server, set YEKDB_ADMIN_PASSWORD to a unique secret in the process environment for first startup. From the download directory run

    java -jar yekdb-server-2.1.0.jar --data ./server-data --port 7417

Connect as admin from YekDBAdmin. The server listens on loopback without TLS. Existing accounts are preserved when reopening an existing server directory. Upgrade the server as well as the Launcher for automatic discovery. Older servers still support manual entry. No on-disk format change is required.
