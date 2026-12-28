# Physical backup and restore

Admin sessions use a label under DATA/.backups, never an arbitrary path.
Select the source with USE DATABASE demo, then run BACKUP DATABASE demo TO 'nightly'.
Use RESTORE DATABASE demo FROM 'nightly' on a server where demo is absent.
Copy the complete nightly directory to another server's .backups for disaster recovery.
Keep an independent off-host copy. Server accounts live outside the database.

The server serializes commands, refuses an active owner and checkpoints the selected
engine. The copy contains the whole database directory including metadata, table,
index, transaction, checkpoint and WAL files. It rehashes the copy before publishing.
Restore compares paths, sizes and SHA-256 hashes against the manifest, validates
the staged copy and opens its metadata before an atomic rename. Existing destinations
are refused. Use the same database name and filesystem. No data format changes.

Only one process may own the data root. The exclusive operation pauses other sessions.
Trust the local filesystem and protect the manifest separately. Hashes detect accidental
damage, not a malicious rewrite of both payload and manifest. A crash may leave a
hidden staging directory. No incremental backups, point-in-time replay or encryption.
