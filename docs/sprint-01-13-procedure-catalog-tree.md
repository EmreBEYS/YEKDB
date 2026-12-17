# Sprint 01-13 — Persistent Procedure Catalog Tree

```text
YEKDB/
├── src/main/java/com/yekdb/
│   ├── database/
│   │   └── DatabaseManager.java              # catalog recovery on USE DATABASE
│   ├── procedure/
│   │   ├── ProcedureCatalog.java             # in-memory catalog
│   │   ├── ProcedureCatalogStore.java        # atomic persistence/recovery
│   │   ├── ProcedureDefinition.java          # persisted definition
│   │   ├── ProcedureMetadata.java            # persisted version/timestamp
│   │   └── ProcedureParameter.java           # persisted parameter schema
│   └── query/
│       ├── command/
│       │   └── DescribeProcedureCommand.java # DESCRIBE PROCEDURE model
│       └── executor/
│           ├── ManagementCommandParser.java  # SQL parsing
│           ├── ProcedureDependencyValidator.java
│           └── QueryExecutor.java            # durable create/replace/drop + SHOW/DESCRIBE
├── src/test/java/com/yekdb/
│   ├── procedure/
│   │   └── ProcedureCatalogStoreTest.java
│   └── query/executor/
│       ├── ManagementCommandParserProcedureTest.java
│       └── ProcedureCatalogRecoveryTest.java
├── README.md
└── CHANGELOG.md
```

Recovery path:

```text
USE DATABASE
  └── DatabaseManager
      └── ProcedureCatalogStore.load(procedures.catalog)
          └── ProcedureCatalog
              └── ProcedureDependencyValidator
                  ├── parameter/schema validation
                  ├── table/view dependency validation
                  └── nested procedure dependency validation
```
