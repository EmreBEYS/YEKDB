# Isolation matrix

## Theoretical behavior

| Anomaly | Read Uncommitted | Read Committed | SQL Repeatable Read | Snapshot Isolation | Serializable |
|---|---|---|---|---|---|
| Dirty read | Possible | Prevented | Prevented | Prevented | Prevented |
| Non-repeatable read | Possible | Possible | Prevented | Prevented | Prevented |
| Phantom read | Possible | Possible | Possible | Prevented | Prevented |
| Write skew | Possible | Possible | Possible | Possible | Prevented |

## YEKDB verification

These claims apply to an MVCC-enabled database using REPEATABLE READ.

| Behavior | Evidence in MvccSqlIntegrationTest |
|---|---|
| Dirty reads prevented | uncommittedInsertAndDeleteAreInvisibleToOtherSessions |
| Stable row values | readerKeepsSnapshotWhileWriterCommits |
| Active-at-capture commit excluded | transactionActiveAtSnapshotRemainsInvisibleAfterItsCommit |
| Insert/delete phantoms prevented | snapshotPreventsInsertAndDeletePhantoms |
| Four UPDATE/DELETE conflict combinations abort | committedRowChangeAbortsStaleWriter |
| Earlier writes rolled back and locks released | conflictRollsBackEarlierWritesAndReleasesLocks |
| Own writes visible | rollbackAndSavepointsPreserveEarlierOwnVersions |
| Pinned history survives vacuum | vacuumRetainsPinnedHistoryThenReclaimsItAndReusesSpace |
| Write skew possible | differentRowWritesCanProduceWriteSkew |
| Read Committed refreshes | readCommittedRefreshesPerStatement |

MvccTransactionTest covers snapshot cleanup and rollback failures; MvccRestartTest and recovery suites cover restart decisions. This table does not certify all SQL isolation keywords as separate MVCC implementations.
