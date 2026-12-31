# YEKDB 2.2.0
### Yet Another Embedded Key Database

Build with Java 21. Run `mvn clean install` and `mvn -f yekdb-jdbc/pom.xml clean verify`, then `java demo/PackageSmoke.java` to exercise the executable server, CLI and JDBC driver together.

[CI and release guide](docs/CI_RELEASE.md) · [Quick start and upgrade](docs/Releases/YEKDB_2.2.0_Release_Notes.md) · [Technical report](docs/V2_REPORT.md) · [JDBC demo](demo/JdbcDemo.java)

The server requires credentials and runs on loopback without TLS. [Local benchmarks](docs/Benchmarks/V2.md) recorded higher SQL latency than V1, particularly for bulk inserts.

### YekDBAdmin

Open YekDBAdmin from the Launcher. Choose a local folder or sign in to a running loopback server. Double-click a database to load its tables. Filter by database, table or column name. Select a table to inspect its structure or double-click to preview rows without replacing your SQL draft. Use F5 to run SQL and export results to CSV. See [catalog discovery](docs/WIRE_PROTOCOL.md#catalog-discovery-extension-for-v1).

### Sprint 01-23 · Benchmarks

[Reproduce the V1 and V2 comparison](benchmarks/v2/README.md) or inspect [measured latency, crash recovery and regression limits](docs/Benchmarks/V2.md).

### Sprint 01-22 · Operations

Run `SHOW HEALTH`, `SHOW SESSIONS` or `SHOW SLOW QUERIES` as admin. Local terminal commands include `\buffers`, `\locks` and `\deadlocks`. [Report fields and scope](docs/Design/01-22-operations.md).

### Sprint 01-21 · Physical backup

Admin example after USE DATABASE demo — `BACKUP DATABASE demo TO 'nightly'`. Restore to an absent database with `RESTORE DATABASE demo FROM 'nightly'`. [Safety and limitations](docs/Design/01-21-backup.md).

> A relational database management system written from scratch in Java, built sprint by sprint to explore real DBMS internals.

![Java](https://img.shields.io/badge/Java-21-orange)
![Maven](https://img.shields.io/badge/Maven-3.x-blue)
![Platform](https://img.shields.io/badge/Platform-Windows%20%7C%20Linux%20%7C%20macOS-green)
![Status](https://img.shields.io/badge/Status-V2%20Release-blue)
![Sprint](https://img.shields.io/badge/Sprint-01--24-blueviolet)

## Stage 5 — Client-server and security · v1.0.25

Use the [authenticated TCP server](#yekdb-server) with the [Java client](docs/WIRE_PROTOCOL.md)
or [JDBC driver](yekdb-jdbc/README.md). See the [access control guide](docs/Releases/YEKDB_1.0.25_Release_Notes.md)
before upgrading.

## Stage 4 — SQL and programmability · v1.0.24

Sprints 01-13 through 01-16 cover the persistent procedure catalog, [procedural language](docs/sprint-01-14-procedural-language.md), structured queries and offline schema migrations.

### Sprint 01-16 — JSON and ARRAY operators

```sql
CREATE TABLE sample (id INT, doc JSON, tags INT[], grid INT[][]);
INSERT INTO sample (id,doc,tags,grid) VALUES (1,'{"user":{"name":"Ada"}}','{1,2}','{{1,2},{3,4}}');
SELECT doc->'user'->>'name' AS label FROM sample WHERE tags && '{2,9}';
SELECT id FROM sample WHERE doc ? 'user' AND doc @> '{"user":{"name":"Ada"}}';
SELECT id FROM sample WHERE tags @> '{1}' AND tags <@ '{1,2,3}';
```

Use `->` for JSON and `->>` for text. The operators `@>`, `<@` and `&&` test containment, reverse containment and ARRAY overlap. Rectangular arrays support up to two dimensions. See [operator semantics and indexing research](docs/STRUCTURED_INDEXES.md).

### Sprint 01-15 — Schema evolution

Populated tables support physical ADD/DROP COLUMN and ALTER COLUMN TYPE. Literal defaults persist across restarts. See the [migration plan and rollback tests](docs/SCHEMA_MIGRATIONS.md) for offline operation, dependencies and recovery.

```sql
ALTER TABLE orders ADD COLUMN region STRING DEFAULT 'TR';
ALTER TABLE orders ALTER COLUMN quantity TYPE INT;
ALTER TABLE orders ALTER COLUMN region SET DEFAULT 'EU';
ALTER TABLE orders ALTER COLUMN region DROP DEFAULT;
```

## Stage 3 complete — v1.0.23

Sprint 01-10 row locking, Sprint 01-11 MVCC and Sprint 01-12 Snapshot Isolation are integrated and released as [v1.0.23](https://github.com/EmreBEYS/YEKDB/releases/tag/v1.0.23). Core regression: **2,163 passed**, zero failures/errors/skips. Launcher: 14 passed, four platform-dependent skips. GitHub CI verified Windows x64 EXE, macOS arm64 DMG and JAR assets with checksums.

Use BEGIN ISOLATION LEVEL REPEATABLE READ on an MVCC-enabled database for a transaction-wide snapshot. Stale writers abort their complete transaction and must retry with a new BEGIN. Snapshot Isolation permits write skew; historical reads use visibility scans and active snapshots conservatively pin vacuum history.

See [Stage 3 report](docs/STAGE_03_REPORT.md), [snapshot policy](docs/SNAPSHOT_ISOLATION.md), [isolation matrix](docs/ISOLATION_MATRIX.md) and [measured benchmark](docs/CONCURRENCY_BENCHMARK.md).

## Sprint 01-11: MVCC row versions

MVCC is available per database. Start Java with `-Dyekdb.mvcc.enabled=true`, then select
the database with `USE DATABASE`. Its durable `mvcc-transactions.log` remembers activation
on later opens. Existing databases retain Sprint 01-10 locking behavior until enabled.

The existing TransactionManager now shares transaction IDs and decisions across sessions.
MVCC databases persist monotonically increasing IDs and commit/rollback decisions. INSERT,
UPDATE and DELETE use version metadata (`xmin`, `xmax`, previous physical RecordId) through
the existing page, WAL and buffer-pool pipeline. READ COMMITTED refreshes its snapshot per
statement; REPEATABLE READ keeps its BEGIN snapshot. Snapshot readers do not hold row S
locks, while writers retain row X/intention locks and reject stale-snapshot overwrites.

VACUUM preserves all history while any database snapshot is active, then safely detaches and
reclaims obsolete versions. Legacy record flags remain readable; older YEKDB binaries cannot
read the new MVCC flags. In MVCC mode, queries use visibility scans instead of the existing
head-pointer B+ trees. Physical I/O is serialized briefly within one JVM/database; concurrent
multi-process access and finer VACUUM horizons remain outside this sprint.

See [progress](PROGRESS.md), [roadmap](ROADMAP.md),
[technical design in Turkish](docs/Design/YEKDB_01-11_MVCC_Row_Versions.md), and
[validation](docs/Benchmarks/Sprint_01-11_Validation.md). Sprint 01-11 was subsequently merged and included in the Stage 3 release.

---

## About

YEKDB (Yet Another Embedded Key Database) is an educational and research-oriented relational database management system implemented entirely from scratch in Java.

The project is not based on PostgreSQL, MySQL, SQLite, or another database codebase. Storage, record management, metadata, SQL processing, query execution, indexing, recovery-oriented structures, and the command-line interface are developed independently to understand how modern database systems are structured internally.

The long-term goal is a complete page-oriented database engine with durable storage, relational query execution, transactions, indexing, recovery, concurrency control, and client/server support.

YEKDB V1 is complete as of Sprint 00-40. Sprint 01-00 opens the V2 preparation line at
`1.0.13` while keeping every V1 disk format and SQL behavior compatible. The `2.0.0` version
number is reserved for the point at which the complete V2 scope and release gates are satisfied.
The V1 baseline
remains a Java 21 terminal application with persistent storage, relational SQL execution, indexes,
views, triggers, transactions, stored procedures, concurrency control, runtime query inspection,
and a self-contained Apple Silicon macOS application/DMG. V2 begins with an explicit architecture
and compatibility contract before storage or query behavior changes.

---

## Current Capabilities

### Core & Storage

- Configuration and logging infrastructure
- Persistent `.ydb` database files
- Physical page architecture and page serialization
- Binary physical write-ahead log (`<database>.ydb.wal`)
- Monotonic LSN, transaction/page IDs, before/after page images and CRC32 validation
- WAL-before-data ordering with a forced WAL record before every Storage Engine page write
- Page headers and random page access
- Table management and persistent table metadata
- Binary table header format
- Table catalog and schema recovery
- Physical record/page integration
- Record identifiers based on physical page/slot locations
- Record insert/read/update/delete workflows
- Tombstone-based delete behavior
- RecordManager refactor and physical page integration

### Query Layer

- SQL tokenization and parsing infrastructure
- Statement / command mapping
- Query execution pipeline
- Predicate expressions
- `BETWEEN / NOT BETWEEN`
- `IN / NOT IN`
- `LIKE / NOT LIKE`
- `ILIKE / NOT ILIKE`
- Qualified columns and aliases
- `ORDER BY`
- `LIMIT`
- `FETCH`
- `GROUP BY`
- `HAVING`
- `COUNT / SUM / AVG / MIN / MAX`
- `INNER / LEFT / RIGHT / FULL JOIN`
- Multiple JOIN chains
- JOIN + filtering / grouping / aggregation combinations
- Rule-based JOIN optimization foundations
- Persistent storage-backed `SELECT`
- Projection and alias preservation in terminal result output
- DDL and DML execution through the interactive terminal
- `NOT NULL` constraint enforcement
- `UNIQUE` constraint enforcement
- `PRIMARY KEY` constraint enforcement
- Composite `UNIQUE` constraints
- Composite `PRIMARY KEY` constraints
- Constraint-aware `CREATE TABLE` parsing
- Constraint persistence and recovery through table metadata
- `FOREIGN KEY` constraints
- Foreign key schema validation
- Foreign key enforcement during `INSERT`
- Foreign key enforcement during `UPDATE`
- Parent-row protection with `DELETE RESTRICT`
- Referential actions: `ON DELETE RESTRICT / CASCADE / SET NULL`
- Referential actions: `ON UPDATE RESTRICT / CASCADE / SET NULL`
- Recursive and self-referencing cascade handling
- Composite foreign key referential actions
- Pre-mutation validation for mixed referential actions
- Foreign key metadata persistence and recovery
- `ALTER TABLE` parsing and execution
- `ADD COLUMN` / `DROP COLUMN` for populated tables
- `RENAME COLUMN` and `RENAME TO` with data preservation
- `ALTER COLUMN ... SET/DROP NOT NULL`
- Named `PRIMARY KEY`, `UNIQUE`, and `FOREIGN KEY` constraints through `ALTER TABLE`
- `DROP CONSTRAINT` for named constraints
- Backward-compatible named constraint metadata persistence
- Constraint dependency protection during destructive schema changes
- Scalar SQL functions: `LOWER`, `UPPER`, `LENGTH`, `TRIM`, `ABS`
- Function calls in `SELECT` projection and `WHERE`
- Nested scalar function evaluation
- Function-aware logical predicates
- Case-insensitive built-in function registry and runtime resolution
- Character types: `CHAR(n)`, `VARCHAR(n)`, `TEXT`
- Boolean types: `BOOLEAN`, `BOOL`
- Numeric types: `INTEGER`, `FLOAT`, `FLOAT(n)`, `REAL`, `DOUBLE`, `NUMERIC`, `DECIMAL(p,s)`
- Identifier and temporal types: `UUID`, `DATE`, `TIME`, `TIMESTAMP`, `INTERVAL`
- Structured types: one- and two-dimensional `ARRAY`, `JSON`, `HSTORE`
- User Defined Type (`UDT`) foundation and registry
- Centralized extended-type validation for `INSERT` and `UPDATE`
- Extended type metadata persistence and recovery
- B+ Tree based index core
- Ordered key lookup and range traversal
- SQL `CREATE INDEX` integration
- Existing-row index backfill
- Equality predicate index access
- Range / `BETWEEN` index access
- Automatic index maintenance on `INSERT`
- Old-key / new-key index maintenance on `UPDATE`
- Index cleanup on `DELETE`
- `DROP INDEX` execution
- Full-table-scan fallback when an index is unavailable
- `ANALYZE table_name` table and column statistics collection
- Persistent row count, NULL fraction, distinct count, min/max and equi-depth histograms
- Persistent B+ Tree index selectivity measurements
- SQL `SHOW STATISTICS [FROM] table_name` and terminal `\\statistics` / `\\stats`
- SQL `CREATE VIEW` integration
- View metadata lifecycle and recovery
- Live view resolution against current base-table data
- `CREATE TRIGGER` / `DROP TRIGGER` integration
- `BEFORE` and `AFTER` trigger timing
- Trigger events for `INSERT`, `UPDATE`, and `DELETE`
- Trigger pseudo-row access through `NEW.*` and `OLD.*`
- Trigger body DML execution
- Rule-based Query Optimization V2 pipeline
- SQL `EXPLAIN SELECT ...` integration
- Query plan reporting with `FULL_TABLE_SCAN` and `INDEX_SCAN`
- Index-selection trace through `ACCESS_PREDICATE` and `RESIDUAL_PREDICATE`
- Original vs optimized WHERE expression tracing
- Optimization-rule reporting
- `EXPLAIN` support for view-backed queries
- Full-table-scan fallback after index removal
- Session-scope transaction lifecycle with `BEGIN`, `COMMIT`, and `ROLLBACK`
- Statement-level atomicity for `INSERT`, `UPDATE`, and `DELETE`
- Transaction-aware undo actions for committed rollback paths
- Named savepoints with rollback and release support
- Transaction metadata inspection through `SHOW TRANSACTION`
- Savepoint inspection through `SHOW SAVEPOINTS`
- Transaction access modes: `READ ONLY` and `READ WRITE`
- Runtime transaction isolation policies: `READ UNCOMMITTED`, `READ COMMITTED`, `REPEATABLE READ`, and `SERIALIZABLE`
- ACID durability log with transaction begin and completion records
- Row-level write isolation for concurrent UPDATE/DELETE operations
- Recovery log parsing for incomplete transaction detection
- Automatic recovery rollback decision logging on database selection
- End-to-end ACID integration regression coverage
- Stored procedure catalog and metadata registry
- SQL `CREATE PROCEDURE` / `DROP PROCEDURE` / `SHOW PROCEDURES` / `SHOW PROCEDURE` / `DESCRIBE PROCEDURE` / `CALL` integration
- Atomic persistent procedure catalog, startup recovery, and schema/dependency validation
- `CREATE OR REPLACE PROCEDURE` and `CREATE PROCEDURE IF NOT EXISTS`
- `DROP PROCEDURE IF EXISTS`
- Procedure parameters with positional and named argument binding
- Procedure body parameter substitution through `:parameter` references
- Non-recursive nested procedure execution
- Procedure lifecycle and execution regression coverage
- Shared and exclusive table-level locking across concurrent sessions
- Shared and exclusive row locks keyed by table and stable logical record ID
- IS/IX/SIX multi-granularity compatibility with V1 table S/X locks
- Configurable row-to-table lock escalation
- Reentrant lock acquisition with owner-level hold counts
- Statement-scoped and transaction-scoped read-lock lifecycles
- Configurable lock timeout and interrupt-aware waiting
- Fair lock wait queues with writer-starvation protection
- Wait-for graph based deadlock detection
- Automatic rollback and lock release for deadlock-victim transactions
- Shared-to-exclusive lock upgrade and exclusive-to-shared downgrade
- Immutable concurrency diagnostics with lock, queue, and dependency snapshots
- Bounded deadlock incident history with victim, resource, mode, cycle, and sequence diagnostics
- Multi-threaded concurrency stress and resource-leak regression coverage

---

## Constraints — Sprint 00-24

Sprint 00-24 introduces persistent relational constraint support across the SQL, query, metadata, storage, and terminal layers.

Implemented constraint types:

- `NOT NULL`
- `UNIQUE`
- `PRIMARY KEY`
- Composite `UNIQUE`
- Composite `PRIMARY KEY`

The constraint pipeline provides:

- `NULL` values throughout the statement / command / row / serialization pipeline
- centralized validation through `ConstraintValidator`
- INSERT enforcement before physical writes
- UPDATE enforcement before physical mutation
- self-record exclusion during UPDATE duplicate checks
- SQL parsing for inline and table-level constraint declarations
- persistent constraint metadata and recovery
- terminal-visible constraint errors
- constraint information in table descriptions

Example:

```sql
CREATE TABLE users (
    id INT PRIMARY KEY,
    username STRING UNIQUE,
    email STRING NOT NULL
);

INSERT INTO users (id, username, email)
VALUES (1, 'emre', 'emre@example.com');
```

Composite key example:

```sql
CREATE TABLE enrollments (
    student_id INT,
    course_id INT,
    grade INT,
    PRIMARY KEY (student_id, course_id)
);
```

## Foreign Keys — Sprint 00-25

Sprint 00-25 extends the constraint subsystem introduced in Sprint 00-24 with persistent foreign key support and runtime referential integrity enforcement.

Implemented capabilities:

- `FOREIGN KEY (...) REFERENCES ...(...)` parsing in `CREATE TABLE`
- Foreign key metadata through `ForeignKeyConstraint`
- Persistence and recovery through table schema metadata
- Referenced table validation
- Referenced column validation
- Local / referenced data type compatibility checks
- Referenced `PRIMARY KEY` / `UNIQUE` validation
- Composite foreign key metadata support
- `INSERT` foreign key enforcement
- SQL-compatible nullable foreign key behavior
- `UPDATE` foreign key enforcement
- Parent-row protection through `DELETE RESTRICT`
- Terminal-visible foreign key violation messages

Example:

```sql
CREATE TABLE users (
    id INT PRIMARY KEY,
    username STRING UNIQUE
);

CREATE TABLE orders (
    id INT PRIMARY KEY,
    user_id INT,
    FOREIGN KEY (user_id) REFERENCES users(id)
);
```

Valid child insert:

```sql
INSERT INTO users (id, username)
VALUES (1, 'emre');

INSERT INTO orders (id, user_id)
VALUES (100, 1);
```

Invalid child insert:

```sql
INSERT INTO orders (id, user_id)
VALUES (101, 999);
```

YEKDB rejects the insert because the referenced row does not exist:

```text
ERROR: FOREIGN KEY constraint violation. Columns [user_id] with values [999] reference missing row users[id]
```

The invalid row is not persisted.

Foreign key checks are also applied before updates:

```sql
UPDATE orders
SET user_id = 999
WHERE id = 100;
```

If the referenced parent row does not exist, the update is rejected before the physical mutation occurs.

Parent rows are protected with `DELETE RESTRICT`:

```sql
DELETE FROM users
WHERE id = 1;
```

The delete is rejected while a child row still references `users.id = 1`.

Current Sprint 00-25 referential action policy:

- `DELETE RESTRICT` / `NO ACTION` behavior is implemented
- `ON DELETE CASCADE` is not yet implemented
- `ON DELETE SET NULL` is not yet implemented
- `ON UPDATE CASCADE` is not yet implemented

Foreign key schema persistence uses entries such as:

```text
FOREIGN_KEY:user_id->users:id
FOREIGN_KEY:country_code,city_code->cities:country_code,city_code
```

---

## ALTER TABLE — Sprint 00-26

Sprint 00-26 introduces schema evolution through `ALTER TABLE`, extending YEKDB beyond table creation into controlled post-creation schema changes.

Implemented capabilities:

- `ALTER TABLE ... ADD COLUMN ...`
- `ALTER TABLE ... DROP COLUMN ...`
- `ALTER TABLE ... RENAME COLUMN ... TO ...`
- `ALTER TABLE ... RENAME TO ...`
- `ALTER TABLE ... ALTER COLUMN ... SET NOT NULL`
- `ALTER TABLE ... ALTER COLUMN ... DROP NOT NULL`
- `ALTER TABLE ... ADD PRIMARY KEY (...)`
- `ALTER TABLE ... ADD UNIQUE (...)`
- `ALTER TABLE ... ADD FOREIGN KEY (...) REFERENCES ...(...)`
- Named constraint syntax with `ADD CONSTRAINT <name> ...`
- `DROP CONSTRAINT <name>`
- Existing-row validation before adding `PRIMARY KEY`, `UNIQUE`, or `FOREIGN KEY` constraints
- Backward-compatible persistence for legacy unnamed constraint metadata
- Dependency checks that prevent referenced key constraints from being dropped while foreign keys depend on them
- Interactive terminal integration and end-to-end regression coverage
- Data preservation during table and column rename operations

Examples:

```sql
ALTER TABLE users RENAME COLUMN username TO display_name;

ALTER TABLE users ADD CONSTRAINT uq_users_email UNIQUE (email);

ALTER TABLE orders ADD CONSTRAINT fk_orders_user
FOREIGN KEY (user_id) REFERENCES users(id);

ALTER TABLE users DROP CONSTRAINT uq_users_email;

ALTER TABLE users RENAME TO customers;
```

Current physical-schema limitation:

- `ADD COLUMN` and `DROP COLUMN` use the offline migration procedure described above.
- `SET NOT NULL` on a non-empty table is conservatively rejected until safe existing-row validation/rewrite support is completed.
- These operations fail explicitly instead of risking existing record loss.
- `RENAME COLUMN`, constraint operations, and `RENAME TO` preserve existing row data.

Sprint 00-26 also added regression protection for a data-preservation issue discovered through live terminal testing: table rename now moves the associated `.data` file together with table metadata, and schema-change emptiness checks inspect real persisted table data rather than relying on stale header row counts.

---


## Referential Actions — Sprint 00-27

Sprint 00-27 extends YEKDB foreign keys with configurable referential actions for parent-row deletion and referenced-key updates.

Implemented actions:

- `ON DELETE RESTRICT`
- `ON DELETE CASCADE`
- `ON DELETE SET NULL`
- `ON UPDATE RESTRICT`
- `ON UPDATE CASCADE`
- `ON UPDATE SET NULL`

Foreign keys without an explicit referential action remain backward compatible and default to `RESTRICT`.

Example:

```sql
CREATE TABLE users (
    id INT PRIMARY KEY,
    name STRING NOT NULL
);

CREATE TABLE orders (
    id INT PRIMARY KEY,
    user_id INT,
    FOREIGN KEY (user_id)
        REFERENCES users(id)
        ON DELETE CASCADE
        ON UPDATE CASCADE
);
```

Deleting a referenced parent row now follows the configured action:

```sql
DELETE FROM users
WHERE id = 1;
```

With `ON DELETE CASCADE`, dependent child rows are automatically removed. Cascades can continue recursively through multiple relationship levels.

`SET NULL` preserves the child row while clearing the foreign key:

```sql
FOREIGN KEY (user_id)
    REFERENCES users(id)
    ON DELETE SET NULL
```

If the target foreign-key column is `NOT NULL`, the operation is rejected before any mutation occurs.

Referenced-key updates also support referential actions:

```sql
UPDATE users
SET id = 2
WHERE id = 1;
```

With `ON UPDATE CASCADE`, matching child foreign-key values are moved from the old referenced key to the new key. With `ON UPDATE SET NULL`, matching child keys become `NULL`. With `ON UPDATE RESTRICT`, the parent-key update is rejected while dependent rows exist.

Sprint 00-27 also adds:

- `ReferentialAction` metadata for foreign keys
- Parser support for `ON DELETE` and `ON UPDATE`
- Explicit and default referential action handling
- Composite foreign key action support
- Recursive delete cascade planning
- Recursive update cascade planning
- Mixed `CASCADE`, `SET NULL`, and `RESTRICT` handling
- Pre-mutation validation to prevent partial statement effects
- Self-referencing foreign key support
- Cycle-safe cascade traversal
- `NOT NULL` protection for `SET NULL`
- Terminal-visible `DELETE RESTRICT` and `UPDATE RESTRICT` failures
- Final unit, integration, regression, and live terminal verification

Live terminal validation confirmed all six action families:

```text
ON DELETE RESTRICT   PASS
ON DELETE CASCADE    PASS
ON DELETE SET NULL   PASS
ON UPDATE RESTRICT   PASS
ON UPDATE CASCADE    PASS
ON UPDATE SET NULL   PASS
```

---

## Functions & Extended Data Types — Sprint 00-28

Sprint 00-28 expands YEKDB in two major directions: scalar SQL function execution and a substantially broader SQL data type system.

### Scalar SQL Functions

Implemented built-in scalar functions:

- `LOWER(text)`
- `UPPER(text)`
- `LENGTH(text)`
- `TRIM(text)`
- `ABS(number)`

The function subsystem includes:

- `SqlFunction` contract
- `FunctionParameter`
- `FunctionRegistry`
- centralized built-in registration
- case-insensitive function lookup
- argument-count validation
- type validation
- `NULL` propagation
- nested function evaluation
- function-aware expression resolution
- function calls in `SELECT`
- function calls in `WHERE`
- function calls inside logical predicates
- terminal-visible function errors
- recovery after failed function queries without terminating the REPL

Examples:

```sql
SELECT
    LOWER(city),
    UPPER(name),
    LENGTH(name),
    TRIM(name),
    ABS(balance)
FROM users;
```

Function predicates:

```sql
SELECT id, name
FROM users
WHERE LOWER(city) = 'malatya'
AND ABS(balance) >= 75;
```

Nested functions:

```sql
SELECT id, LENGTH(TRIM(name))
FROM users;
```

Unknown functions fail cleanly:

```sql
SELECT UNKNOWN_FUNC(name)
FROM users;
```

The terminal remains usable immediately after the error.

### Extended SQL Data Types

Sprint 00-28 also introduces an expanded type system across parsing, schema metadata, validation, persistence, recovery, DML, and terminal execution.

Implemented character and boolean types:

- `CHAR(n)`
- `VARCHAR(n)`
- `TEXT`
- `BOOLEAN`
- `BOOL`

Implemented numeric types:

- `INTEGER`
- `FLOAT`
- `FLOAT(n)`
- `REAL`
- `DOUBLE`
- `NUMERIC`
- `DECIMAL`
- `NUMERIC(p)`
- `NUMERIC(p,s)`
- `DECIMAL(p,s)`

Implemented identifier and temporal types:

- `UUID`
- `DATE`
- `TIME`
- `TIMESTAMP`
- `INTERVAL`

Implemented structured and extensible types:

- one- and two-dimensional `ARRAY`
- `JSON`
- `HSTORE`
- `UDT(name)` foundation

Example:

```sql
CREATE TABLE datatype_demo (
    id INT PRIMARY KEY,
    name VARCHAR(20),
    code CHAR(5),
    description TEXT,
    active BOOLEAN,
    price NUMERIC(8,2),
    ratio FLOAT(24)
);
```

Temporal example:

```sql
CREATE TABLE temporal_demo (
    id UUID,
    event_date DATE,
    start_time TIME,
    created_at TIMESTAMP,
    duration INTERVAL
);
```

Structured type example:

```sql
CREATE TABLE structured_demo (
    id INT PRIMARY KEY,
    tags TEXT[],
    scores INTEGER[],
    names VARCHAR(10)[],
    prices NUMERIC(6,2)[],
    metadata JSON
);
```

HSTORE example:

```sql
CREATE TABLE hstore_demo (
    id INT PRIMARY KEY,
    attributes HSTORE
);
```

### Validation & Storage

Extended-type validation is centralized so `INSERT` and `UPDATE` share the same rules.

Implemented validation includes:

- `CHAR(n)` / `VARCHAR(n)` length limits
- `NUMERIC(p,s)` precision and scale validation
- `FLOAT(n)` precision bounds
- UUID syntax validation
- calendar-valid `DATE`
- valid `TIME`
- `TIMESTAMP` validation
- textual and ISO interval validation
- JSON syntax validation
- rectangular ARRAY element validation
- nested element type checks for arrays
- VARCHAR / NUMERIC element constraints inside arrays
- HSTORE key/value syntax validation
- duplicate HSTORE key rejection
- UDT metadata and registry support

Extended type metadata is preserved through:

- `CREATE TABLE`
- `ALTER TABLE ADD COLUMN`
- column rename operations
- table metadata serialization
- schema recovery
- projection
- persistent row serialization / deserialization

### Terminal Validation

Live terminal verification confirmed:

```text
Scalar SELECT functions                         PASS
Nested scalar functions                         PASS
Function predicates in WHERE                    PASS
Function + logical AND                          PASS
Unknown function error recovery                 PASS
ABS(NUMERIC)                                    PASS
CHAR / VARCHAR / TEXT                           PASS
BOOLEAN                                         PASS
NUMERIC / FLOAT                                 PASS
UUID                                            PASS
DATE / TIME / TIMESTAMP / INTERVAL              PASS
ARRAY                                           PASS
JSON                                            PASS
HSTORE                                          PASS
HSTORE duplicate-key rejection                  PASS
Extended projection metadata preservation       PASS
```

Two integration issues discovered during live testing were fixed before closing the sprint:

1. `ABS(NUMERIC)` projection type inference now recognizes `NUMERIC` as a valid numeric input.
2. Projected `VARCHAR(n)` columns preserve their length metadata through SELECT execution and function-aware filtering.

Current V1 limitations:

- `INSERT INTO table VALUES (...)` without an explicit column list is not yet supported.
- ARRAY declarations support up to two dimensions.
- `JSON[]` and `HSTORE[]` are not yet supported.
- full `CREATE TYPE / ALTER TYPE / DROP TYPE` SQL DDL is not yet implemented.
- UDT support is currently an infrastructure / registry foundation.


---

## B+ Tree Index Integration — Sprint 00-29

Sprint 00-29 introduces a B+ Tree based index access path and integrates it with YEKDB's SQL, query execution, mutation, metadata, and terminal layers.

The sprint moves YEKDB beyond an index abstraction by making indexes participate in the complete table lifecycle: creation, backfill, lookup, range access, mutation maintenance, removal, and fallback execution.

### B+ Tree Core

Implemented B+ Tree capabilities:

- ordered key storage
- leaf-node key / record-reference entries
- internal-node routing
- child traversal
- node splitting
- split propagation
- exact-key lookup
- duplicate-safe lookup behavior
- ordered leaf traversal
- range scanning

Conceptual access flow:

```text
SQL Predicate
     |
     v
Suitable index?
   /      \
 yes      no
  |        |
  v        v
B+ Tree   Full Table Scan
  |
  +--> equality lookup
  |
  +--> range / BETWEEN scan
  |
  v
Candidate record references
  |
  v
Executor validation
  |
  v
Result Set
```

### CREATE INDEX & Backfill

`CREATE INDEX` now builds a usable B+ Tree index for both future and existing rows.

When an index is created on a table that already contains records, YEKDB scans the persisted rows and backfills the index before it becomes the active access path.

```text
CREATE INDEX
    |
    v
Create index metadata
    |
    v
Scan existing rows
    |
    v
Insert key -> record reference
    |
    v
Index ready
```

This ensures that indexes created after data insertion immediately represent the complete table state.

### Equality Lookup

Indexed equality predicates can use the B+ Tree instead of scanning the full table.

Example:

```sql
SELECT *
FROM users
WHERE age = 25;
```

When a compatible index exists, the query layer resolves matching record references through the index and continues normal executor validation.

### Range & BETWEEN Access

The ordered nature of the B+ Tree is also used for range-oriented predicates.

Examples:

```sql
SELECT *
FROM users
WHERE age >= 20 AND age <= 30;
```

```sql
SELECT *
FROM users
WHERE age BETWEEN 20 AND 30;
```

The index layer can produce ordered candidate records for compatible range conditions while preserving SQL result semantics.

### INSERT Index Maintenance

After a successful row insert, YEKDB automatically adds the corresponding index entries for indexed columns.

```text
INSERT row
    |
    v
Persist record
    |
    v
Add index entries
```

This keeps newly inserted rows immediately visible through indexed queries.

### UPDATE Index Maintenance

When an indexed column changes, YEKDB updates the index by removing the old key entry and inserting the new key entry.

```text
old key -> remove
new key -> insert
```

This prevents stale lookups after indexed-key updates.

### DELETE Index Maintenance

Deleted records are removed from the corresponding index structures.

This prevents stale index entries from resolving to records that no longer exist.

### DROP INDEX

`DROP INDEX` removes the index access path and associated metadata.

After an index is removed, compatible queries continue to work through the normal full-table-scan path.

### Full-Table-Scan Fallback

Index usage is an optimization, not a correctness requirement.

If:

- no compatible index exists
- an index was dropped
- the query is not index-eligible

YEKDB safely falls back to normal table scanning without changing query semantics.

### Terminal Validation

Live terminal verification confirmed the complete Sprint 00-29 lifecycle:

```text
CREATE INDEX on populated table                  PASS
Existing-row backfill                            PASS
Equality lookup                                  PASS
Range lookup                                     PASS
BETWEEN lookup                                   PASS
INSERT index maintenance                         PASS
UPDATE old-key / new-key maintenance             PASS
DELETE index cleanup                             PASS
DROP INDEX                                       PASS
Full-table-scan fallback after DROP INDEX        PASS
```

The observed terminal results matched the expected behavior across all scenarios.


---

## Views & Triggers — Sprint 00-30

Sprint 00-30 introduces SQL view support and the first trigger execution pipeline, extending YEKDB with derived relational projections and event-driven mutation hooks.

The sprint integrates views and triggers across parsing, metadata, query execution, mutation workflows, persistence, recovery, and terminal validation.

### Views

Implemented view capabilities:

- `CREATE VIEW ... AS SELECT ...`
- View metadata model
- View catalog registration
- View metadata persistence
- View recovery after database restart
- View resolution through normal `SELECT`
- Projection preservation from view queries
- Live base-table data visibility
- Terminal-visible view creation and querying

Example:

```sql
CREATE VIEW it_employees AS
SELECT id, name, salary
FROM employees
WHERE department = 'IT';

SELECT *
FROM it_employees;
```

Views are resolved dynamically. When the base table changes, subsequent view queries reflect the current table state rather than a stale materialized snapshot.

### Triggers

Implemented trigger capabilities:

- `CREATE TRIGGER`
- `DROP TRIGGER`
- `BEFORE INSERT`
- `BEFORE UPDATE`
- `BEFORE DELETE`
- `AFTER INSERT`
- `AFTER UPDATE`
- `AFTER DELETE`
- Trigger metadata model
- Trigger catalog registration
- Trigger metadata persistence
- Trigger recovery after database restart
- `NEW.*` pseudo-row access for insert/update workflows
- `OLD.*` pseudo-row access for update/delete workflows
- Trigger body DML execution
- Query Optimization V2 rule pipeline
- `EXPLAIN SELECT` execution-plan inspection
- Full-table-scan / index-scan plan reporting
- Access / residual predicate tracing
- View-aware EXPLAIN planning
- Index-removal fallback verification
- Terminal-visible trigger execution failures

Example:

```sql
CREATE TRIGGER employees_after_insert_log
AFTER INSERT ON employees
BEGIN
    INSERT INTO employee_log (id, employee_name, action)
    VALUES (NEW.id, NEW.name, 'INSERT')
END;
```

When a matching mutation occurs, YEKDB executes the trigger body through the normal DML pipeline.

### Terminal Validation

Live terminal verification confirmed the complete Sprint 00-30 view and trigger workflow:

```text
CREATE VIEW                                      PASS
SELECT from view                                 PASS
Live view update after base-table INSERT         PASS
Live view update after base-table UPDATE         PASS
AFTER INSERT trigger                             PASS
AFTER UPDATE trigger                             PASS
AFTER DELETE trigger                             PASS
BEFORE INSERT trigger                            PASS
BEFORE UPDATE trigger                            PASS
BEFORE DELETE trigger                            PASS
NEW.id / NEW.name access                         PASS
OLD.id / OLD.name access                         PASS
Trigger body DML                                 PASS
DROP TRIGGER                                     PASS
Trigger removal prevents future execution        PASS
```

The live workflow confirmed that views remain connected to current base-table data and that triggers can observe row state through `NEW.*` / `OLD.*` while executing DML against another table.

Current V1 limitations:

- Trigger execution is not transaction-atomic yet. If an `AFTER` trigger fails, the main mutation and earlier `BEFORE` trigger side effects may remain applied instead of being rolled back as a single atomic statement.
- `INSERT INTO table VALUES (...)` without an explicit column list is not yet supported.


---

## Query Optimization V2 & EXPLAIN — Sprint 00-31

Sprint 00-31 extends YEKDB's query engine with a second-stage rule-based optimization pipeline and terminal-visible execution-plan inspection through `EXPLAIN`.

The sprint connects SQL parsing, optimizer context construction, B+ Tree index selection, predicate classification, view resolution, query execution, and terminal output into one explainable planning workflow.

### EXPLAIN

YEKDB now supports:

```sql
EXPLAIN SELECT id, name
FROM users
WHERE age > 18;
```

A plan can expose information such as:

```text
PLAN: INDEX_SCAN
INDEX: idx_users_age
ORIGINAL_WHERE: age GREATER_THAN 18
OPTIMIZED_WHERE: age GREATER_THAN 18
ACCESS_PREDICATE: age GREATER_THAN 18
RESIDUAL_PREDICATE: NONE
RULES: EXPRESSION_OPTIMIZATION, INDEX_SELECTION
DETAIL: B+ Tree index 'idx_users_age' will be used for column 'age'.
```

When no compatible index exists, the optimizer falls back safely:

```text
PLAN: FULL_TABLE_SCAN
INDEX: NONE
ACCESS_PREDICATE: NONE
RESIDUAL_PREDICATE: age GREATER_THAN 18
RULES: EXPRESSION_OPTIMIZATION
```

### Access vs Residual Predicates

For compound predicates, YEKDB distinguishes the part used to access the index from the part that still needs row-level filtering.

Example:

```sql
EXPLAIN SELECT id, name
FROM users
WHERE id = 3 AND age > 18;
```

With an index on `id`, the observed plan is:

```text
PLAN: INDEX_SCAN
INDEX: idx_users_id
ACCESS_PREDICATE: id EQUALS 3
RESIDUAL_PREDICATE: age GREATER_THAN 18
RULES: EXPRESSION_OPTIMIZATION, INDEX_SELECTION
```

This keeps index access and post-access filtering explicit instead of hiding both inside a single WHERE representation.

### View-Aware EXPLAIN

`EXPLAIN` also resolves view-backed queries.

Example:

```sql
CREATE VIEW adult_users AS
SELECT id, name, age
FROM users
WHERE age >= 18;

EXPLAIN SELECT name
FROM adult_users;
```

The resulting plan reports the view, its source query, and the selected access path for the underlying base table.

Observed live output included:

```text
VIEW: adult_users
VIEW_SOURCE: SELECT id, name, age FROM users WHERE age >= 18
PLAN: INDEX_SCAN
INDEX: idx_users_age
ACCESS_PREDICATE: age GREATER_THAN_OR_EQUALS 18
RESIDUAL_PREDICATE: NONE
RULES: EXPRESSION_OPTIMIZATION, INDEX_SELECTION
```

### EXPLAIN Scope

Sprint 00-31 intentionally limits `EXPLAIN` to `SELECT` statements.

For example:

```sql
EXPLAIN INSERT INTO users (id, name, age)
VALUES (5, 'Test', 40);
```

is rejected during parsing with a terminal-visible error indicating that `EXPLAIN` currently supports `SELECT` statements only.

### Terminal Validation

Live terminal verification confirmed:

```text
EXPLAIN without WHERE                            PASS
FULL_TABLE_SCAN without compatible index        PASS
INDEX_SCAN after CREATE INDEX                    PASS
Equality predicate index selection              PASS
Access / residual predicate separation          PASS
View-backed EXPLAIN                              PASS
Invalid EXPLAIN INSERT rejection                 PASS
DROP INDEX -> FULL_TABLE_SCAN fallback           PASS
Query-result correctness with optimizer enabled PASS
```

The final live workflow also verified that removing `idx_users_age` immediately changes the same `age > 18` query plan from `INDEX_SCAN` back to `FULL_TABLE_SCAN` without changing query semantics.

Current V1 notes:

- `EXPLAIN` currently supports `SELECT` statements only.
- The optimizer is rule-based; cost-based planning is a later roadmap item.
- Complex logical expressions are functionally supported, while their human-readable pretty-printing can be improved further.


The interactive terminal from Sprint 00-23 remains fully integrated with the query and storage layers.

The terminal provides:

- REPL-style command loop
- `yekdb>` prompt
- Database-aware prompt such as `yekdb[my_database]>`
- Multi-line SQL input with continuation prompt
- SQL statement buffering until `;`
- Direct integration with `QueryExecutor`
- Persistent storage-backed `SELECT`
- ASCII table rendering for query results
- DDL / DML result formatting
- Session command history
- Centralized terminal error handling
- Metadata commands for tables and schemas
- Graceful EOF and quit handling
- Recovery after SQL errors without terminating the session

Example:

```text
YEKDB Interactive SQL Terminal
Type \help for help.

yekdb> CREATE DATABASE demo;
Database created successfully: demo

yekdb> USE DATABASE demo;
Database selected successfully: demo

yekdb[demo]> CREATE TABLE users (
...> id INT PRIMARY KEY,
...> name STRING UNIQUE,
...> age INT NOT NULL
...> );
Table created successfully: users

yekdb[demo]> INSERT INTO users (id, name, age)
...> VALUES (1, 'Emre', 21);

yekdb[demo]> SELECT name, age FROM users;
+-------+-----+
| name  | age |
+-------+-----+
| Emre  | 21  |
+-------+-----+
1 row
```

---

## Terminal Meta-Commands

The interactive terminal supports the following meta-commands:

```text
\help, \h             Show terminal help
\q, \quit             Quit terminal
\clear                Clear terminal
\history              Show command history
\history clear        Clear command history
\tables               List tables in the active database
\describe <table>     Describe a table
\d <table>            Alias for \describe
```

Examples:

```text
yekdb[demo]> \tables
Tables in database 'demo':
1  users

yekdb[demo]> \describe users
Table: users
Columns:
1  id    INT     PRIMARY KEY
2  name  STRING  UNIQUE
3  age   INT     NOT NULL
```

Invalid metadata operations are reported without terminating the terminal:

```text
yekdb[demo]> \describe missing_table
ERROR: Table not found: missing_table
```

---

## Terminal Architecture

```text
                         InteractiveSqlTerminal
                                   |
            +----------------------+----------------------+
            |                      |                      |
            v                      v                      v
     TerminalCommandParser   SqlStatementBuffer    TerminalSession
            |                      |
            v                      v
      Meta-Commands            Completed SQL
            |                      |
            |                      v
            |              SqlTerminalExecutor
            |                      |
            |                      v
            |                QueryExecutor
            |                      |
            +-----------+----------+----------+
                        |                     |
                        v                     v
              TerminalMetadataService   StorageQueryDataSource
                        |                     |
                        +----------+----------+
                                   |
                                   v
                         Table / Record / Page
                                   |
                                   v
                           Persistent Storage
```

The CLI layer does not directly manage low-level page operations. SQL execution is delegated to the query engine, while metadata commands use controlled metadata services over the active database catalog.

---

## Project Structure

```text
src/
├── main/java/com/yekdb/
│   ├── cli/
│   │   ├── command/
│   │   ├── executor/
│   │   ├── metadata/
│   │   ├── output/
│   │   └── terminal/
│   ├── constraint/
│   │   └── exception/
│   ├── core/
│   ├── database/
│   ├── index/
│   ├── logging/
│   ├── query/
│   │   ├── datasource/
│   │   ├── evaluator/
│   │   ├── executor/
│   │   ├── expression/
│   │   ├── optimizer/
│   │   ├── parser/
│   │   ├── result/
│   │   └── statement/
│   └── storage/
│       ├── file/
│       ├── page/
│       ├── record/
│       └── table/
│
└── test/java/com/yekdb/
    ├── cli/
    │   ├── command/
    │   ├── integration/
    │   ├── metadata/
    │   ├── output/
    │   └── terminal/
    └── ...
```

The exact package tree continues to evolve as the engine is refactored, but subsystem boundaries remain intentionally separated.

---

## Running the Terminal

Requirements:

- JDK 21
- Maven 3.9 or newer

Build the tested, runnable V1 package:

```bash
mvn clean package
```

Start the terminal:

```bash
java -jar target/yekdb-1.0.22.jar
```

The default data directory is:

```text
data
```

It can be overridden with the JVM property:

```bash
-Dyekdb.data.dir=/path/to/yekdb/data
```

Example:

```bash
java -Dyekdb.data.dir=/path/to/yekdb/data \
     -jar target/yekdb-1.0.22.jar
```

For a repeatable V1 walkthrough, start with an empty data directory and pipe or paste `demo/YEKDB_V1_Demo.sql` into the terminal.

---

## Example SQL Session

```sql
CREATE DATABASE demo;
USE DATABASE demo;

CREATE TABLE users (
    id INT PRIMARY KEY,
    name STRING UNIQUE,
    age INT NOT NULL
);

INSERT INTO users (id, name, age)
VALUES (1, 'Emre', 21);

INSERT INTO users (id, name, age)
VALUES (2, 'Ahmet', 25);

SELECT * FROM users;

SELECT name, age
FROM users;

UPDATE users
SET age = 22
WHERE id = 1;

DELETE FROM users
WHERE id = 2;

SELECT * FROM users;
```

The same session can be combined with terminal commands:

```text
\tables
\describe users
\history
\help
\q
```

---

## Error Handling

Terminal errors are centralized through `TerminalErrorHandler`.

Expected user-facing errors are reported in a concise form:

```text
ERROR: Table not found: users
ERROR: Column not found: age
ERROR: SQL parsing failed: ...
ERROR: NOT NULL constraint violated for column: email
ERROR: UNIQUE constraint violated for column(s): username
ERROR: PRIMARY KEY constraint violated for column(s): id
ERROR: FOREIGN KEY constraint violation. Columns [user_id] with values [999] reference missing row users[id]
```

A failed SQL statement does not terminate the REPL. The user can immediately execute another statement or meta-command.

Unexpected runtime failures remain distinguishable from expected query, validation, metadata, and state errors.

---

## Result Formatting

### SELECT

`SELECT` results are rendered as ASCII tables while preserving projected column names and aliases.

```text
+----------+-----+
| username | age |
+----------+-----+
| Emre     | 21  |
+----------+-----+
1 row
```

Zero-row results preserve the result columns.

### DML

Mutation results expose affected-row information for operations such as:

```text
UPDATE 1
DELETE 1
```

### DDL

Database and table lifecycle operations return descriptive messages such as:

```text
Database created successfully: demo
Database selected successfully: demo
Table created successfully: users
```

---

## History

The terminal maintains an in-memory command history for the current session.

```text
\history
```

Multi-line SQL statements are stored as a single history entry and displayed as one normalized line.

The history can be cleared with:

```text
\history clear
```

The `\history` command itself is intentionally not added to history.

---

## Testing

YEKDB uses JUnit 5 with regression testing after every development phase.

Current V1-compatible status after Sprint 01-03 Checkpoint System:

```text
Compile: SUCCESS
Package: SUCCESS (runnable JAR)
Tests:   2066 / 2066 PASSED
V1 final integration: PASSED
```

The complete regression suite covers:

- shared/exclusive compatibility and reentrant hold counting
- concurrent DML write isolation and SELECT read locks
- `READ UNCOMMITTED` parsing and dirty-read behavior
- centralized isolation-level read-lock policies
- `READ COMMITTED`, `REPEATABLE READ`, and `SERIALIZABLE` lock lifecycles
- timeout and interrupt propagation through query and transaction layers
- fair wait queues and writer-starvation protection
- wait-for graph cycle detection and cleanup
- automatic rollback of deadlock-victim transactions
- lock upgrade/downgrade and concurrent upgrade deadlocks
- immutable lock-manager snapshots
- immutable bounded deadlock incident diagnostics
- high-contention reader/writer stress and resource-leak checks

The complete legacy regression suite remains green.

Run the complete suite with:

```bash
mvn clean test
```

Or compile and test separately:

```bash
mvn clean compile
mvn test
```

---

## Development Timeline

Recent completed sprints:

- **00-17** — Architecture Cleanup & Query Engine Refactoring
- **00-18** — Persistent Table Catalog & Schema Recovery
- **00-19** — Binary Table Header
- **00-20** — Physical Table / Storage Integration
- **00-21** — RecordManager Refactor / Physical Record-Page Integration
- **00-22** — CLI Infrastructure / Command Layer
- **00-23** — Interactive SQL Terminal
- **00-24** — Primary Key / Unique / Not Null Constraints
- **00-25** — Foreign Key Constraints
- **00-26** — ALTER TABLE / Schema Evolution
- **00-27** — Foreign Key Referential Actions: CASCADE / RESTRICT / SET NULL
- **00-28** — Scalar SQL Functions & Extended Data Types
- **00-29** — B+ Tree Index Integration
- **00-30** — Views & Triggers
- **00-31** — Query Optimization V2 & EXPLAIN
- **00-32** — Transaction Management
- **00-33** — ACID Durability, Write Isolation, and Recovery Hooks
- **00-34** — Stored Procedure Foundation
- **00-35** — Concurrency Control, Deadlock Detection, and Lock Diagnostics
- **00-36** — Isolation Policies and Deadlock Hardening
- **00-37** — EXPLAIN ANALYZE Runtime Query Inspection
- **00-38** — Final Integration & Cleanup / V1 Closure

---

## Sprint 00-24 Summary

Sprint 00-24 added the first full relational constraint subsystem to YEKDB.

Implemented areas:

1. Constraint domain model
2. `ConstraintType`
3. `NotNullConstraint`
4. `UniqueConstraint`
5. `PrimaryKeyConstraint`
6. Centralized `ConstraintValidator`
7. Constraint-specific exception hierarchy
8. `NULL` support in `Row`
9. `NULL` support in binary row serialization
10. `NULL` propagation through statements and commands
11. `NOT NULL` INSERT / UPDATE enforcement
12. Single-column `UNIQUE`
13. Composite `UNIQUE`
14. SQL-compatible nullable `UNIQUE` behavior
15. UPDATE self-record exclusion during duplicate checks
16. Single-column `PRIMARY KEY`
17. Composite `PRIMARY KEY`
18. Primary-key NULL rejection
19. Constraint-aware `CREATE TABLE` parsing
20. Persistent constraint metadata
21. Constraint recovery after database restart
22. Backward compatibility for legacy table metadata
23. Interactive terminal constraint error handling
24. Constraint-aware table description
25. Full unit / integration / regression verification

Final verification:

```text
1231 / 1231 tests passed
Compile successful
Constraint terminal regression successful
```

---

## Sprint 00-25 Summary

Sprint 00-25 introduced persistent foreign key constraints and referential integrity enforcement between YEKDB tables.

Implemented areas:

1. `ConstraintType.FOREIGN_KEY`
2. `ForeignKeyConstraint`
3. Single-column foreign key metadata
4. Composite foreign key metadata representation
5. Foreign key terminal formatting
6. Foreign key schema persistence
7. Foreign key schema recovery
8. `FOREIGN KEY (...) REFERENCES ...(...)` SQL parsing
9. Referenced table validation
10. Referenced column validation
11. Local / referenced column count validation
12. Data type compatibility validation
13. Referenced `PRIMARY KEY` validation
14. Referenced `UNIQUE` validation
15. INSERT referential integrity enforcement
16. SQL-compatible nullable foreign key INSERT behavior
17. UPDATE referential integrity enforcement
18. SQL-compatible nullable foreign key UPDATE behavior
19. Composite foreign key runtime validation
20. Dedicated foreign key violation exception handling
21. Parent-row protection through `DELETE RESTRICT`
22. Child-first / parent-second delete workflow
23. Foreign key integration through the mutation execution pipeline
24. Backward compatibility with existing constraint metadata
25. Interactive terminal live foreign key verification
26. Full unit / integration / regression verification

Final verification:

```text
1274 / 1274 tests passed
Compile successful
Foreign key terminal live test successful
```

Live terminal verification included:

```sql
CREATE TABLE users (
    id INT PRIMARY KEY,
    username STRING UNIQUE
);

CREATE TABLE orders (
    id INT PRIMARY KEY,
    user_id INT,
    FOREIGN KEY (user_id) REFERENCES users(id)
);

INSERT INTO users (id, username)
VALUES (1, 'emre');

INSERT INTO orders (id, user_id)
VALUES (100, 1);

INSERT INTO orders (id, user_id)
VALUES (101, 999);
```

The final statement was correctly rejected because `users.id = 999` did not exist.

---

## Sprint 00-26 Summary

Sprint 00-26 introduced ALTER TABLE support and the first schema-evolution workflow in YEKDB.

Implemented areas:

1. `AlterTableCommand` and ALTER action model
2. Management command parser integration
3. `ADD COLUMN` execution for empty tables
4. `DROP COLUMN` execution for empty tables
5. `RENAME COLUMN`
6. `RENAME TABLE`
7. `ALTER COLUMN ... SET NOT NULL`
8. `ALTER COLUMN ... DROP NOT NULL`
9. `ADD PRIMARY KEY (...)`
10. `ADD UNIQUE (...)`
11. `ADD FOREIGN KEY (...) REFERENCES ...(...)`
12. Existing-row validation for newly added constraints
13. Named constraint metadata
14. `ADD CONSTRAINT <name> ...` parsing
15. Named constraint persistence and recovery
16. `DROP CONSTRAINT <name>`
17. Foreign-key dependency protection while dropping referenced constraints
18. Backward compatibility with Sprint 00-24 / 00-25 constraint metadata
19. Interactive SQL Terminal integration
20. Terminal-visible ALTER TABLE results and validation failures
21. Real persisted-data emptiness checks for schema-changing operations
22. `.data` file preservation during table rename
23. Data-preservation regression coverage
24. End-to-end terminal-style ALTER TABLE regression test
25. Full unit / integration / regression verification

Final verification:

```text
1301 / 1301 tests passed
Compile successful
ALTER TABLE terminal live test successful
Data-preservation regression successful
```

Live terminal verification covered:

```sql
CREATE TABLE users (
    id INT PRIMARY KEY,
    username STRING,
    email STRING
);

INSERT INTO users (id, username, email)
VALUES (1, 'emre', 'emre@example.com');

INSERT INTO users (id, username, email)
VALUES (2, 'ahmet', 'ahmet@example.com');

ALTER TABLE users RENAME COLUMN username TO display_name;

ALTER TABLE users ADD CONSTRAINT uq_users_email UNIQUE (email);

ALTER TABLE users DROP CONSTRAINT uq_users_email;

ALTER TABLE users RENAME TO customers;

SELECT * FROM customers;
```

The final query preserved all existing rows across rename operations. The live session also verified UNIQUE enforcement before `DROP CONSTRAINT` and successful insertion after the constraint was removed.

---

## Sprint 00-27 Summary

Sprint 00-27 completed configurable foreign key referential actions across parsing, validation, execution, recursive mutation planning, and terminal workflows.

Implemented areas:

1. `ReferentialAction`
2. Default `RESTRICT` behavior for backward compatibility
3. Foreign key `onDelete` metadata
4. Foreign key `onUpdate` metadata
5. `ON DELETE RESTRICT` parsing
6. `ON DELETE CASCADE` parsing
7. `ON DELETE SET NULL` parsing
8. `ON UPDATE RESTRICT` parsing
9. `ON UPDATE CASCADE` parsing
10. `ON UPDATE SET NULL` parsing
11. Invalid / duplicate referential action rejection
12. Runtime `ON DELETE RESTRICT`
13. Recursive `ON DELETE CASCADE`
14. Multiple-child cascade planning
15. `ON DELETE SET NULL`
16. Composite foreign key `SET NULL`
17. `NOT NULL + SET NULL` protection
18. Mixed delete referential actions
19. Pre-mutation delete validation
20. Dedicated `ON UPDATE RESTRICT` handling
21. Runtime `ON UPDATE CASCADE`
22. Recursive update cascades
23. Runtime `ON UPDATE SET NULL`
24. Composite foreign key update actions
25. Mixed update referential actions
26. Self-referencing foreign key schema validation
27. Self-referencing delete cascades
28. Self-referencing update cascades
29. Cycle-safe recursive traversal
30. Final edge-case and regression suite
31. Interactive terminal live verification
32. Full unit / integration / regression verification

Final verification:

```text
1340 / 1340 tests passed
Compile successful
Referential action terminal live tests: 6 / 6 passed
```

Live terminal verification covered:

```sql
FOREIGN KEY (user_id)
    REFERENCES users(id)
    ON DELETE RESTRICT;

FOREIGN KEY (user_id)
    REFERENCES users(id)
    ON DELETE CASCADE;

FOREIGN KEY (user_id)
    REFERENCES users(id)
    ON DELETE SET NULL;

FOREIGN KEY (user_id)
    REFERENCES users(id)
    ON UPDATE RESTRICT;

FOREIGN KEY (user_id)
    REFERENCES users(id)
    ON UPDATE CASCADE;

FOREIGN KEY (user_id)
    REFERENCES users(id)
    ON UPDATE SET NULL;
```

Observed terminal behavior matched the configured action in all six cases. `RESTRICT` preserved both parent and child rows, `CASCADE` propagated delete/update operations to dependent rows, and `SET NULL` preserved child rows while clearing their foreign key values.


---

---

## Sprint 00-29 Summary

Sprint 00-29 completed the first fully integrated B+ Tree index workflow in YEKDB.

Implemented areas:

1. B+ Tree index core
2. Ordered key entry model
3. Leaf-node insertion and search
4. Internal-node routing
5. Child traversal
6. Node splitting
7. Split propagation
8. Exact-key lookup
9. Duplicate-safe lookup behavior
10. Ordered leaf traversal
11. Range scan infrastructure
12. Integration with YEKDB index abstractions
13. Index metadata / catalog lifecycle
14. `CREATE INDEX`
15. Existing-row index backfill
16. Equality predicate index lookup
17. Range predicate index lookup
18. `BETWEEN` index lookup
19. `INSERT` index maintenance
20. `UPDATE` old-key removal
21. `UPDATE` new-key insertion
22. `DELETE` index cleanup
23. `DROP INDEX`
24. Full-table-scan fallback
25. Query correctness preservation with and without indexes
26. Interactive terminal live verification
27. Full unit / integration / regression verification

Final verification:

```text
1723 / 1723 tests passed
Compile successful
B+ Tree index terminal live test successful
```

Live terminal verification covered:

```sql
CREATE INDEX idx_users_age
ON users(age);

SELECT *
FROM users
WHERE age = 25;

SELECT *
FROM users
WHERE age >= 20 AND age <= 30;

SELECT *
FROM users
WHERE age BETWEEN 20 AND 30;

INSERT INTO users (id, name, age)
VALUES (4, 'New User', 28);

UPDATE users
SET age = 29
WHERE id = 4;

DELETE FROM users
WHERE id = 4;

DROP INDEX idx_users_age;
```

The live workflow confirmed existing-row backfill, indexed equality and range access, automatic mutation maintenance, index removal, and correct full-table-scan fallback after the index was dropped.


---

## Sprint 00-30 Summary

Sprint 00-30 completed YEKDB's first integrated view and trigger workflow.

Implemented areas:

1. View metadata model
2. View catalog lifecycle
3. `CREATE VIEW ... AS SELECT ...`
4. View metadata persistence
5. View metadata recovery
6. View resolution through `SELECT`
7. Projection preservation for view queries
8. Live view evaluation against current base-table data
9. Trigger metadata model
10. Trigger catalog lifecycle
11. `CREATE TRIGGER`
12. `DROP TRIGGER`
13. Trigger metadata persistence
14. Trigger metadata recovery
15. `BEFORE INSERT`
16. `BEFORE UPDATE`
17. `BEFORE DELETE`
18. `AFTER INSERT`
19. `AFTER UPDATE`
20. `AFTER DELETE`
21. `NEW.*` pseudo-row support
22. `OLD.*` pseudo-row support
23. Trigger body DML execution
24. Trigger execution integration with table mutations
25. Terminal-visible trigger failure behavior
26. Interactive terminal live verification
27. Full unit / integration / regression verification

Final verification:

```text
1830 / 1830 tests passed
Compile successful
Views and triggers terminal live test successful
```

Live terminal verification covered:

```sql
CREATE VIEW it_employees AS
SELECT id, name, salary
FROM employees
WHERE department = 'IT';

CREATE TRIGGER employees_after_insert_log
AFTER INSERT ON employees
BEGIN
    INSERT INTO employee_log (id, employee_name, action)
    VALUES (NEW.id, NEW.name, 'INSERT')
END;

CREATE TRIGGER employees_before_delete_log
BEFORE DELETE ON employees
BEGIN
    INSERT INTO employee_log (id, employee_name, action)
    VALUES (OLD.id, OLD.name, 'BEFORE_DELETE')
END;

DROP TRIGGER employees_after_insert_log;
```

The live workflow confirmed `CREATE VIEW`, live view updates, `BEFORE` and `AFTER` triggers for `INSERT`, `UPDATE`, and `DELETE`, `NEW.*` and `OLD.*` pseudo-row access, trigger body DML, and `DROP TRIGGER`.

Observed V1 limitation:

- Trigger execution is not transaction-atomic yet. If an `AFTER` trigger fails, the main mutation and earlier `BEFORE` trigger side effects may remain applied instead of being rolled back as a single atomic statement.


---

## Sprint 00-31 Summary

Sprint 00-31 completed YEKDB's Query Optimization V2 and first terminal-visible query-plan explanation workflow.

Implemented areas:

1. `EXPLAIN SELECT` SQL parsing
2. EXPLAIN statement / command mapping
3. Query-plan explanation pipeline
4. Optimizer context integration
5. Original WHERE tracing
6. Optimized WHERE tracing
7. Rule-based expression optimization reporting
8. `FULL_TABLE_SCAN` plan reporting
9. `INDEX_SCAN` plan reporting
10. B+ Tree index selection reporting
11. Access-predicate extraction
12. Residual-predicate preservation
13. Equality predicate index planning
14. Range-compatible predicate index planning
15. No-WHERE plan handling
16. No-index fallback handling
17. View source resolution for EXPLAIN
18. View-backed index-plan reporting
19. Unsupported EXPLAIN statement rejection
20. DROP INDEX fallback regression
21. Query-result correctness regression
22. Edge-case and hardening tests
23. Interactive terminal live verification
24. Full unit / integration / regression verification

Final verification:

```text
1870 / 1870 tests passed
Compile successful
Query Optimization V2 terminal live tests passed
```

Live terminal verification covered:

```sql
EXPLAIN SELECT id, name
FROM users;

EXPLAIN SELECT id, name
FROM users
WHERE age > 18;

CREATE INDEX idx_users_age
ON users(age);

EXPLAIN SELECT id, name
FROM users
WHERE age > 18;

CREATE INDEX idx_users_id
ON users(id);

EXPLAIN SELECT name
FROM users
WHERE id = 3;

EXPLAIN SELECT id, name
FROM users
WHERE id = 3 AND age > 18;

CREATE VIEW adult_users AS
SELECT id, name, age
FROM users
WHERE age >= 18;

EXPLAIN SELECT name
FROM adult_users;

DROP INDEX idx_users_age;

EXPLAIN SELECT id, name
FROM users
WHERE age > 18;
```

The observed plans matched the expected access paths throughout the lifecycle: full scan without an index, B+ Tree index scan after index creation, access/residual predicate separation for compound conditions, view-aware planning, and automatic fallback after index removal.


## Sprint 00-32 Summary

Sprint 00-32 added the first transaction management subsystem to YEKDB.

Implemented areas:

1. Session-scope transaction context
2. Transaction status lifecycle
3. `BEGIN`
4. `START TRANSACTION`
5. `COMMIT`
6. `ROLLBACK`
7. Long-form `COMMIT TRANSACTION`
8. Long-form `ROLLBACK TRANSACTION`
9. Transaction command parsing and command mapping
10. DML undo registration for `INSERT`
11. DML undo registration for `UPDATE`
12. DML undo registration for `DELETE`
13. Statement-level atomic rollback for failed DML
14. Implicit single-statement transactions for DML outside explicit transactions
15. Trigger failure rollback integration
16. DDL and database-management boundary protection inside active transactions
17. Executor close-time rollback for active transactions
18. Named `SAVEPOINT`
19. `ROLLBACK TO SAVEPOINT`
20. `ROLLBACK TO`
21. `RELEASE SAVEPOINT`
22. `SHOW TRANSACTION`
23. Transaction access mode metadata
24. `READ ONLY` DML protection
25. `READ WRITE` transaction mode
26. Transaction isolation level metadata
27. `READ COMMITTED`
28. `REPEATABLE READ`
29. `SERIALIZABLE`
30. `SHOW SAVEPOINTS`
31. Transaction manager unit coverage
32. Query executor integration coverage

Final verification:

```text
1936 / 1936 tests passed
Compile successful
```

Supported transaction workflow examples:

```sql
BEGIN;
INSERT INTO users (id, name) VALUES (1, 'Yunus');
SAVEPOINT after_first_insert;
UPDATE users SET name = 'YEKDB' WHERE id = 1;
ROLLBACK TO SAVEPOINT after_first_insert;
COMMIT;

START TRANSACTION READ ONLY ISOLATION LEVEL SERIALIZABLE;
SHOW TRANSACTION;
SHOW SAVEPOINTS;
ROLLBACK;
```

Known limitations:

- Isolation levels are metadata-only in this sprint; concurrency and MVCC semantics are later roadmap work.
- Transaction state is session-scope and in-memory.
- Durability through WAL is not part of Sprint 00-32.


## Sprint 00-33 Summary

Sprint 00-33 strengthened YEKDB's transaction layer with ACID-oriented durability, table-level write isolation, and recovery-ready transaction logging.

Implemented areas:

1. Table-level write lock manager
2. Per-executor write lock ownership
3. Concurrent write rejection for locked tables
4. Lock release after explicit commit
5. Lock release after explicit rollback
6. Lock release after implicit transaction completion
7. Transaction durability exception model
8. Persistent `transaction.log` file per database
9. Transaction `ACTIVE` begin log records
10. Transaction `COMMITTED` completion log records
11. Transaction `ROLLED_BACK` completion log records
12. Implicit DML transaction durability logging
13. Explicit transaction durability logging
14. Close-time rollback durability logging
15. Transaction log entry parsing
16. Recovery detection for incomplete `ACTIVE` transactions
17. Idempotent recovery rollback decision logging
18. Automatic recovery hook during `USE DATABASE`
19. ACID integration regression coverage
20. Full compile and Maven regression verification

Final verification:

```text
1950 / 1950 tests passed
Compile successful
```

Supported ACID workflow examples:

```sql
USE DATABASE acid_db;

BEGIN;
INSERT INTO users (id, name) VALUES (1, 'Yunus');
COMMIT;

BEGIN;
INSERT INTO users (id, name) VALUES (2, 'Ali');
ROLLBACK;
```

Recovery-oriented behavior:

- each database can keep a `transaction.log` durability file
- transaction begin records are written as `ACTIVE`
- completed transactions are closed as `COMMITTED` or `ROLLED_BACK`
- incomplete active records are detected during recovery
- database selection runs recovery and appends rollback decisions for incomplete transactions
- recovery is idempotent and does not repeatedly close the same transaction

Known limitations:

- Recovery currently records rollback decisions for incomplete transactions; physical redo/undo WAL replay is future work.
- Isolation levels beyond write-lock protection remain metadata foundations for later concurrency/MVCC work.
- Durability logging is transaction-decision oriented and is not yet a full WAL implementation.

## Sprint 00-34 Summary

Sprint 00-34 added the first stored procedure subsystem to YEKDB with procedure cataloging, SQL lifecycle commands, procedure execution, parameter binding, metadata inspection, and regression hardening.

Implemented areas:

1. Procedure domain model
2. Procedure name validation
3. Procedure parameter model and value validation
4. In-memory procedure catalog per active database
5. Procedure metadata with creation timestamp and version
6. `CREATE PROCEDURE ... BEGIN ... END` parsing
7. Multi-statement procedure body support
8. `DROP PROCEDURE` parsing and execution
9. `SHOW PROCEDURES` catalog listing
10. `SHOW PROCEDURE procedure_name` detail inspection
11. `CALL procedure_name(...)` execution
12. Positional argument binding
13. Named argument binding with `param => value`
14. SQL literal rendering for procedure argument substitution
15. `CREATE OR REPLACE PROCEDURE` replacement flow
16. `CREATE PROCEDURE IF NOT EXISTS` idempotent create flow
17. `DROP PROCEDURE IF EXISTS` idempotent drop flow
18. `SHOW PROCEDURES LIKE 'pattern'` filtering
19. Non-recursive nested procedure calls
20. Procedure execution depth and recursion protection
21. Transaction-boundary validation for DDL inside procedure bodies
22. Parser, catalog, executor, and final lifecycle regression coverage
23. Full compile and Maven regression verification

Final verification:

```text
1991 / 1991 tests passed
Compile successful
```

Supported stored procedure workflow examples:

```sql
CREATE PROCEDURE create_user(user_id INT, user_name STRING)
BEGIN
    INSERT INTO users (id, name) VALUES (:user_id, :user_name)
END;

CALL create_user(1, 'Ada');
CALL create_user(user_name => 'Ada', user_id => 1);

SHOW PROCEDURES;
SHOW PROCEDURES LIKE 'create_%';
SHOW PROCEDURE create_user;

CREATE OR REPLACE PROCEDURE create_user(user_id INT, user_name STRING)
BEGIN
    INSERT INTO users (id, name) VALUES (:user_id, :user_name)
END;

DROP PROCEDURE IF EXISTS create_user;
```

Runtime behavior:

- procedure definitions are scoped to the selected database instance
- procedure names are normalized through the procedure validator
- duplicate procedure creation is rejected unless `OR REPLACE` or `IF NOT EXISTS` changes the lifecycle semantics
- named arguments are matched by parameter name and may be passed in any order
- procedure body placeholders use `:parameter_name` and are converted to SQL literals before statement execution
- nested procedure calls are allowed when they are not recursive
- direct recursive procedure execution is rejected before the body runs

Known limitations:

- Procedure definitions are in-memory for this sprint; persistent procedure catalog storage is future work.
- Procedure bodies currently execute SQL text after parameter substitution; richer procedural language constructs are not part of this foundation.
- Procedure-level transaction semantics reuse the existing statement execution boundaries and do not yet provide autonomous transactions.
- OUT parameters, return values, variables, conditional blocks, and loops are future extensions.

## Sprint 00-35 Summary

Sprint 00-35 added JVM-local table-level concurrency control to YEKDB while preserving the existing transaction, query execution, and storage architecture.

Implemented areas:

1. Generic lock resource and lock-mode model
2. Shared and exclusive lock compatibility
3. Reentrant owner-level hold counting
4. Global lock-manager registry shared by query sessions
5. Transaction table read-lock and write-lock adapters
6. DML write locking and isolation-aware SELECT read locking
7. Statement-scoped `READ COMMITTED` read locks
8. Transaction-scoped `REPEATABLE READ` and `SERIALIZABLE` read locks
9. Configurable timeout and interrupt-aware acquisition
10. Wait-for graph based deadlock detection
11. Automatic rollback and lock release for deadlock-victim transactions
12. Fair FIFO-oriented wait queues and writer-starvation protection
13. Shared/exclusive lock conversion with upgrade and downgrade support
14. Immutable lock, owner, queue, and dependency diagnostics
15. Concurrent reader/writer stress and resource-leak regression coverage

Final verification:

```text
2030 / 2030 tests passed
Compile successful
```

Concurrency behavior:

- compatible shared locks may be held by different owners at the same time
- exclusive locks conflict with locks held by other owners
- lock requests can fail immediately or wait for a configured timeout
- interrupted waiters preserve the thread interrupt flag and leave no queue entry behind
- waiting writers prevent newly arriving readers from repeatedly bypassing the queue
- wait-for graph cycles select the request that closes the cycle as the deadlock victim
- an active victim transaction is rolled back and releases all transaction-scoped locks
- failed lock upgrades preserve the original shared lock
- diagnostic snapshots are detached from the live lock table and cannot be mutated

Known limitations:

- Locking is JVM-local and is not distributed across processes or machines.
- This V1 concurrency baseline was table-granular; Sprint 01-10 adds row locking while page locking remains future work.
- MVCC and snapshot isolation are not part of Sprint 00-35.
- Locks are runtime state and are not persisted across process restarts.

## Sprint 00-36 Summary

Sprint 00-36 turns YEKDB isolation levels into executable policies and keeps
deadlock evidence available after runtime queue cleanup.

Implemented areas:

1. `READ UNCOMMITTED` SQL parsing and transaction metadata
2. Centralized read-lock policy on `TransactionIsolationLevel`
3. Dirty-read behavior for `READ UNCOMMITTED`
4. Statement-scoped `READ COMMITTED` read locks
5. Transaction-scoped `REPEATABLE READ` and `SERIALIZABLE` read locks
6. Monotonic deadlock detection count
7. Bounded recent deadlock incident history
8. Victim owner, resource, mode, cycle, and sequence diagnostics
9. Immutable diagnostic snapshot history
10. Backward-compatible `LockManagerSnapshot` construction

Final verification:

```text
2034 / 2034 tests passed
Compile successful
```

Known limitations:

- `READ UNCOMMITTED` intentionally permits dirty reads.
- Locking and deadlock history remain JVM-local and in-memory.
- SELECT isolation remains table-granular; row reads in the lock API, page locks, MVCC and snapshot isolation are future extensions.

## Sprint 00-37 Summary

Sprint 00-37 extends the existing plan-only `EXPLAIN SELECT` support with
runtime-aware `EXPLAIN ANALYZE SELECT` inspection.

Implemented areas:

1. Backward-compatible `ExplainMode` model
2. `EXPLAIN ANALYZE SELECT` parsing
3. Statement-to-command mode preservation
4. Execution through the normal SELECT pipeline
5. Actual result-row count reporting
6. Nanosecond execution-time reporting
7. View-aware runtime analysis
8. Isolation-aware read-lock reuse
9. Plan-only EXPLAIN compatibility coverage
10. Phase-oriented compile and test boundaries

Example:

```sql
EXPLAIN ANALYZE SELECT id, name
FROM users
WHERE age >= 18;
```

Runtime rows are appended to the existing optimizer plan:

```text
ANALYZE: TRUE
ACTUAL_ROWS: 2
EXECUTION_TIME_NANOS: 123456
```

See `docs/Design/YEKDB_00-37_Explain_Analyze.md` for the phase plan,
compatibility contract, and focused verification commands.

Final verification:

```text
2042 / 2042 tests passed
Compile successful
```

## Sprint 00-38 Summary

Sprint 00-38 closes the YEKDB V1 baseline without changing database behavior.

Completed areas:

1. Clean Java 21 compile and complete regression verification
2. Stable `1.0.0` Maven version and executable terminal JAR manifest
3. README release, build, run, test, and roadmap alignment
4. Repeatable end-to-end SQL demonstration script
5. V1 closure notes with scope and known limitations
6. Generated build/log artifact exclusion from future commits

Final verification:

```text
2042 / 2042 tests passed
Runnable JAR package successful
V1 demo workflow passed
```

See `docs/Design/YEKDB_00-38_Final_Integration.md` for the closure record and
`demo/YEKDB_V1_Demo.sql` for the final terminal walkthrough.

## Sprint 01-00 Summary

Sprint 01-00 opens the V2 preparation line without changing database behavior or V1 storage
formats.

Completed areas:

1. Maven and CLI development version advanced to `1.0.13`
2. V1 baseline anchored to tag `v1.0.12` and commit `8a1b7a7`
3. Database header version 1 compatibility locked by an automated binary-layout test
4. Table header version 1 and database metadata `0.0.6` retained
5. Module boundaries and V2 dependency order documented
6. Storage migration rules and sprint completion gates established
7. Full V1 regression suite preserved

Final verification target:

```text
2045 / 2045 tests passed
Clean package successful
Runnable 1.0.13 JAR successful
```

See `docs/Design/YEKDB_01-00_V2_Architecture.md` for the complete architecture and compatibility
contract.

## Sprint 01-01 Status

Core, CLI, configuration and launcher versions are aligned to `1.0.14`.
Windows launcher updates require a published matching EXE release asset.
macOS launcher updates now stage a verified architecture-specific DMG and replace
the installed application after launcher exit, keeping the previous bundle.
See `docs/Design/YEKDB_01-01_1.0.14_Patch_Notes.md` for prerequisites and limits.
Committing source does not publish a release.

Sprint 01-01 verified the clean MacBook V1 baseline against GitHub, fast-forwarded the local
repository to the merged 01-00 architecture baseline, and opened the
`sprint/01-01-core-stabilization` branch.

The first stabilization increment hardened the existing UTF-8 transaction decision log without
changing its V1 format. Log appends are locked and forced to stable storage, empty logs are
repaired, invalid headers are rejected, and recovery runs before the table catalog is loaded.

The Physical WAL increment adds a separate binary log next to each Storage Engine data file. The
existing `transaction.log` and transaction recovery contract remain unchanged. Every page mutation
that passes through the Storage Engine's `PageManager` now follows this order:

1. Serialize the complete before and after page images.
2. Append a versioned binary record with a strictly increasing LSN, transaction ID and page ID.
3. Validate record boundaries and protect the record with CRC32.
4. Force the WAL channel to stable storage with `FileChannel.force(true)`.
5. Only then write the page and related page-count header mutation to the data file.

The WAL reader keeps the last complete, valid prefix after a torn tail and rejects complete records
whose structure, LSN sequence or CRC32 is invalid. LSN allocation resumes monotonically after a
restart. New pages use an empty before image; updates store a complete 4096-byte before image and a
complete 4096-byte after image.

Sprint 01-02 adds startup analysis, committed-update redo, incomplete-transaction undo and durable
rollback completion on top of the physical WAL. Recovery runs before page-count validation and
reports winners, losers, applied images, idempotent skips and torn-tail repair. Recovery-aware
callers use `beginWalTransaction()`, `writePage(transactionId, page)` and
`commitWalTransaction(transactionId)`.

The core suite passes 2,059 tests, including separate-JVM forced halts, repeated recovery,
torn-record repair, corrupted-record rejection, restart durability, Storage Engine integration,
transaction recovery and the complete V1 regression suite. See
`docs/Design/YEKDB_01-02_Crash_Recovery_Manager.md` and the draft 1.0.16 release notes for details.

The verified architecture, recovery limitations, GUI readiness findings, and remaining 01-01
backlog are recorded in `docs/Design/YEKDB_01-01_Core_Stabilization.md`.

The Sprint 01-02 release is `v1.0.16`, combining the 01-01 physical WAL foundation with startup
analysis, redo and undo recovery. Windows and Apple Silicon packages are produced by the dedicated
v1.0.16 release workflow after the full regression suite succeeds.

Sprint 01-03 is released as `v1.0.17`. It adds manual SQL and configurable automatic checkpoints,
active transaction (`firstLSN` / `lastLSN`) and dirty-page (`recLSN`) tracking, atomic CRC32
checkpoint metadata, checkpoint-aware recovery, and safe WAL retention. Corrupt or stale metadata
never blocks recovery: the engine falls back to the complete retained WAL. The measured checkpoint
comparison is documented in `docs/Benchmarks/YEKDB_1.0.17_Checkpoint_Recovery.md`.

Sprint 01-04 is released as `v1.0.18`. It integrates a fixed-capacity LRU buffer pool into the
real page I/O path, adds pin/unpin and dirty-frame lifecycle management, persists page LSNs, and
enforces WAL-before-data at eviction, page flush, checkpoint and shutdown. Runtime statistics expose
cache hits/misses plus physical page reads/writes. The repeatable disk-access comparison is in
`docs/Benchmarks/YEKDB_1.0.18_Buffer_Pool.md`.

### Sprint 01-05 — Free space and page lifecycle

Sprint 01-05 is prepared as `v1.0.19`. Deleted row slots are reused, the engine exposes a derived
free-space map and logically empty pages, and `VACUUM table_name` safely removes tombstone payloads
without moving active records or changing page/slot IDs. VACUUM is intentionally table-scoped,
cannot run inside an active transaction and does not truncate the physical file in this first
release; reclaimed capacity is reused by later inserts.

Windows setup and launcher settings support Turkish, English, German and Russian. The persisted
per-user choice is shared with the SQL terminal and can be overridden with
`-Dyekdb.language=tr|en|de|ru`. A standalone engine without a saved preference defaults to English. See
`docs/Design/YEKDB_01-05_Free_Space_and_Page_Lifecycle.md` and
`docs/Releases/YEKDB_1.0.19_Release_Notes.md`.

### Sprint 01-06 — Persistent B+ Tree indexes

Sprint 01-06 targets `v1.0.20`. B+ Tree catalogs survive clean restarts in a dedicated,
checksummed index file whose header records the root page and generation. Structural split and
merge generations are written to an index WAL before the page image is atomically published.
Startup replays an interrupted publication idempotently and rejects corrupt metadata, page chains
or checksums instead of silently rebuilding an index.

`USE DATABASE` now loads the durable catalog after table recovery. Physical page and logical tree
integrity can be checked through `IndexManager.verifyPersistentIntegrity()`. See
`docs/Design/YEKDB_01-06_Persistent_B_Plus_Tree_Indexes.md` and
`docs/Releases/YEKDB_1.0.20_Release_Notes.md`.

### Sprint 01-07 — Table and column statistics

Sprint 01-07 targets `v1.0.21`. `ANALYZE table_name` performs a consistent full scan and stores
the table row count plus per-column NULL fraction, exact distinct count, non-NULL minimum/maximum
and up to ten equi-depth histogram buckets. Persistent B+ Tree indexes contribute distinct-key and
indexed-row counts; selectivity is recorded as distinct keys divided by indexed rows.

Each database owns `statistics/catalog.yks` and a forced full-image
`statistics/catalog.yks.wal`. Generation checks, CRC32C validation, forced WAL-before-catalog
publication and atomic replacement make an interrupted catalog update retry-safe. `SHOW STATISTICS
table_name` (or `SHOW STATISTICS FROM table_name`) displays the durable values; the interactive
terminal exposes the same result through `\\statistics <table>` and `\\stats <table>`. Schema
changes invalidate existing statistics, while DML intentionally leaves them unchanged until the
next explicit `ANALYZE`. See `docs/Design/YEKDB_01-07_Table_and_Column_Statistics.md` and
`docs/Releases/YEKDB_1.0.21_Release_Notes.md`.

### Sprint 01-08 — Cost-based query optimizer

Sprint 01-08 connects persisted table and column statistics to single-table planning. When a valid
`ANALYZE` snapshot exists, the optimizer estimates predicate selectivity and output rows, costs the
full scan and eligible B+ Tree scans, and chooses the cheapest candidate. `EXPLAIN` reports the
planner mode, estimates, alternatives and selected plan. Missing statistics or estimation failures
safely fall back to the V1 rule-based planner with an explicit reason.

See `docs/Design/YEKDB_01-08_Cost_Based_Query_Optimizer.md` for the formulas and compatibility
guarantees.

### Sprint 01-09 — JOIN order and physical algorithms

Sprint 01-09 completes the second query-optimization stage for `v1.0.22`. Equality JOINs compare
nested-loop, eligible B+ Tree index nested-loop and hash JOIN costs. Independent INNER JOIN branches
may be reordered by estimated cardinality; dependent JOIN chains and every outer JOIN retain their
original order. Unsupported shapes safely use the established nested-loop path.

JOIN-aware `EXPLAIN` reports the selected order, algorithm, index, estimated rows and cost for every
step. `EXPLAIN ANALYZE` appends actual row count, duration, row-estimation error and a cost/time
comparison. See `docs/Design/YEKDB_01-09_JOIN_Optimization.md`,
`docs/Benchmarks/YEKDB_1.0.22_JOIN_Algorithms.md` and
`docs/Releases/YEKDB_1.0.22_Release_Notes.md`.

### Sprint 01-10 — Row-level locking

Sprint 01-10 adds stable table-plus-record row resources, shared/exclusive row locks, IS/IX/SIX
multi-granularity compatibility, transaction-scoped lock cleanup and configurable escalation to
table S/X locks. UPDATE and DELETE acquire matching row X locks before physical mutation, allowing
transactions that change different rows to proceed independently. The global wait-for graph now
captures cycles that cross row and table resources while the V1 table-lock APIs and S/X behavior
remain source compatible. See `docs/Design/YEKDB_01-10_Row_Level_Locking.md`.

## Roadmap

### Completed / Established

- Project architecture
- Configuration and logging
- Persistent storage engine
- Page-oriented storage
- Record management
- Table catalog and schema recovery
- Binary table metadata
- SQL parsing foundations
- Advanced SELECT execution
- JOIN execution and optimization foundations
- CLI command infrastructure
- Interactive SQL terminal
- Persistent query execution through the terminal
- Terminal metadata inspection
- Terminal unit and integration regression coverage
- `NOT NULL` constraints
- `UNIQUE` constraints
- `PRIMARY KEY` constraints
- Composite key / uniqueness constraints
- Constraint metadata persistence and recovery
- `FOREIGN KEY` constraints
- Foreign key schema validation
- Foreign key INSERT / UPDATE enforcement
- `DELETE RESTRICT` parent-row protection
- `ALTER TABLE` schema evolution foundation
- Named constraints and `DROP CONSTRAINT`
- ALTER TABLE terminal integration
- Schema rename data-preservation safeguards
- Foreign key `ON DELETE RESTRICT / CASCADE / SET NULL`
- Foreign key `ON UPDATE RESTRICT / CASCADE / SET NULL`
- Recursive / self-referencing referential action handling
- Scalar SQL function subsystem
- Function projection and function-aware WHERE predicates
- Extended character / boolean / numeric types
- UUID and temporal data types
- ARRAY / JSON / HSTORE structured types
- UDT registry foundation
- Centralized extended-type DML validation
- B+ Tree index core
- Ordered equality and range index access
- `CREATE INDEX` with existing-row backfill
- Index maintenance across `INSERT / UPDATE / DELETE`
- `DROP INDEX`
- Full-table-scan fallback after index removal
- `CREATE VIEW` and live view resolution
- View metadata persistence and recovery
- `CREATE TRIGGER` and `DROP TRIGGER`
- `BEFORE / AFTER` trigger execution
- `INSERT / UPDATE / DELETE` trigger events
- `NEW.*` and `OLD.*` pseudo-row support
- Trigger body DML execution
- Transaction manager
- DML rollback through transaction undo actions
- Named savepoints and savepoint inspection
- Transaction durability logging
- Table-level write isolation for DML
- Recovery-ready transaction log parsing
- Automatic rollback decision logging for incomplete transactions
- Stored procedure catalog and metadata foundation
- Stored procedure lifecycle commands
- Procedure execution with positional and named arguments
- JVM-local table-level concurrency control
- Shared/exclusive locking and isolation-aware read-lock lifecycles
- Fair lock wait queues and writer-starvation protection
- Deadlock detection with automatic victim rollback
- Lock upgrade/downgrade and immutable concurrency diagnostics
- Runtime `READ UNCOMMITTED` support and centralized isolation policies
- Bounded post-cleanup deadlock incident diagnostics
- Runtime `EXPLAIN ANALYZE` query inspection
- Physical WAL checkpoints, safe retention and checkpoint-aware recovery
- Fixed-capacity LRU buffer pool, page pin/unpin and dirty-frame flushing
- Persistent page LSN and WAL-before-data buffer eviction
- Cache hit/miss and physical page-I/O metrics

### Post-V1 Directions

- Positional `INSERT INTO table VALUES (...)` syntax without an explicit column list
- Full SQL `CREATE TYPE / ALTER TYPE / DROP TYPE` support
- Further physical storage and free-space management
- Persistent index storage / recovery improvements
- Page-level locking and MVCC
- Client/server architecture
- Cost-based query planning, statistics, and optimization improvements
- Additional terminal commands and administration features

---

## Technologies

- Java 21
- Maven
- JUnit 5
- IntelliJ IDEA
- Git
- GitHub

---

## Documentation

Development is documented sprint-by-sprint with technical developer notes covering:

- Sprint objectives
- Architecture changes
- New classes and responsibilities
- Design decisions
- Testing and regression results
- Known limitations
- Follow-up work

Latest documentation:

**Release Notes — Sprint 00-38: Final Integration & Cleanup**

---

## License

This project is licensed under the MIT License.

---

## Author

**Yunus Emre KUL**  
Computer Engineering

Developing YEKDB from scratch as a long-term database systems engineering project.

### Sprint 01-12 delivery

Stage 3 is released as v1.0.23; see [Stage 3 status](docs/STAGE_03_REPORT.md), [snapshot policy](docs/SNAPSHOT_ISOLATION.md) and [isolation matrix](docs/ISOLATION_MATRIX.md).

## yekdb-server

Build with Java 21 and `mvn package`. Run `./yekdb-server --port 7417 --data ./data`
or `yekdb-server.cmd --port 7417 --data .\data` on Windows. These are the defaults.
Port 0 selects a free port. Use a dedicated data directory and stop with Ctrl+C.
Only trusted local clients should connect. The server requires authentication on 127.0.0.1. Set YEKDB_ADMIN_PASSWORD for the first startup. Traffic is unencrypted.

Each connection selects its own database with `USE DATABASE name`. Commands execute
serially. An explicit transaction reserves its database until commit, rollback or
disconnect. Other clients can work on other databases. Up to 128 connections are
accepted with a five-minute socket read timeout. Shutdown closes connections,
waits for running statements and rolls back unfinished transactions.

See [wire protocol v1 and Java client examples](docs/WIRE_PROTOCOL.md).
