## Stage 4 — SQL and programmability

- **01-13** persists the procedure catalog and restores validated definitions on startup.
- **01-14** adds typed locals, IF/ELSE, loops, error handling and OUT parameters.
- **01-15** rewrites populated tables for ADD/DROP COLUMN and ALTER COLUMN TYPE. SET/DROP DEFAULT controls future inserts. Failed conversions preserve existing rows.
- **01-16** adds JSON access (`->`, `->>`), key existence (`?`), containment (`@>`, `<@`), ARRAY overlap (`&&`) and rectangular two-dimensional arrays.

Back up databases before upgrading. Run rewrites offline with enough space for a staged copy and a backup. Remove indexes before physical rewrites and recreate them afterward. Older versions cannot read new default metadata or matrix declarations. Structured predicates use scans.

[Migration plan](https://github.com/EmreBEYS/YEKDB/blob/v1.0.24/docs/SCHEMA_MIGRATIONS.md) · [SQL examples](https://github.com/EmreBEYS/YEKDB/blob/v1.0.24/README.md) · [Index study](https://github.com/EmreBEYS/YEKDB/blob/v1.0.24/docs/STRUCTURED_INDEXES.md)

Choose the Windows x64 installer, Apple Silicon DMG or Java 21 core JAR. Verify the download against its SHA-256 file.
