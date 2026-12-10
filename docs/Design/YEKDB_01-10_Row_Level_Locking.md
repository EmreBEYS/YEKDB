# YEKDB 01-10 Row-Level Locking

## Scope

Sprint 01-10 introduces transaction-scoped row locking without changing table, row, page, index or
WAL formats. A row resource is identified by the normalized database path, table name and stable
logical `Record.recordId`. Physical page/slot movement therefore does not change the lock identity.

## Multi-granularity protocol

The global in-memory lock manager supports `IS`, `IX`, `S`, `SIX` and `X`. A row read acquires `IS`
on its table followed by row `S`; a row write acquires `IX` followed by row `X`. Standard
multi-granularity compatibility makes legacy table `S` compatible with row readers but not row
writers, while legacy table `X` conflicts with every other owner. The existing table read/write
manager APIs continue to request `S` and `X` exactly as before.

UPDATE and DELETE reserve table `IX` at the statement boundary, discover matching logical record
IDs, and acquire every row `X` before physical mutation. INSERT retains its established table `X`
path because the current append/page allocation pipeline is table-scoped.

## Escalation

`TransactionRowLockManager` tracks locks by owner and table. At 16 distinct rows by default, it
acquires table `S` for an all-read set or table `X` when any row write is present. Only after the
table lock succeeds are row and intention handles released. Failed or timed-out escalation leaves
the original row locks intact. An escalated `S` is upgraded to `X` before a later row write.

Escalated locks remain transaction-scoped even if individual row handles are closed. Commit,
rollback, deadlock-victim rollback, implicit-statement completion, failure cleanup and executor
close all call the same owner-level release path.

## Deadlocks and diagnostics

Row and table requests use the same `InMemoryLockManager`. Its wait queues are rebuilt into one
wait-for graph, so a cycle can include row conflicts, table conflicts and queue-order dependencies.
The request that closes a cycle is rejected and the existing query layer rolls the victim back.
Snapshots retain the V1 S/X counters and additionally report IS/IX/SIX hold counts.

## Compatibility and tests

- V1 table lock constructors, acquisition methods, timeout behavior and S/X compatibility remain
  available.
- Existing snapshot `OwnerState(ownerId, sharedCount, exclusiveCount)` construction remains source
  compatible.
- Parallel coverage verifies different-row writers, same-row conflicts, shared/shared rows,
  escalation, mixed row/table deadlock detection, commit/rollback cleanup and V1 table regressions.
