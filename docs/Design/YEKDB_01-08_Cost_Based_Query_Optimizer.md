# YEKDB 01-08 Cost-Based Query Optimizer

## Scope

Sprint 01-08 connects the durable `ANALYZE` snapshots from Sprint 01-07 to single-table access-path
planning. It does not change table, row, index or statistics file formats. The optimizer compares a
full scan with every eligible B+ Tree access path and selects the lowest estimated cost.

## Estimates

The cost model uses table row count, column NULL fraction, distinct count and numeric bounds:

- equality selectivity is `(1 - null_fraction) / distinct_count`;
- range selectivity uses observed numeric minimum and maximum, with a conservative fallback;
- `AND` multiplies selectivities and `OR` uses `left + right - left * right`;
- estimated output rows are the snapshot row count multiplied by predicate selectivity.

Full scans charge one sequential unit per input row plus predicate CPU. Index scans charge B+ Tree
traversal, random row lookup for the access predicate and residual predicate CPU. Constants are kept
in `CostModel` so storage measurements can tune them without changing planner integration.

## Plan candidates and fallback

The candidate set contains the full scan and every usable index predicate. `QueryPlan` records the
selected candidate, estimated rows, selectivity and total cost. Missing statistics never prevent a
query from running: the optimizer invokes the V1 rule-based planner and records the fallback reason.
Unexpected estimation failures follow the same safe path. Existing public entry points remain
backward compatible.

## EXPLAIN

Cost-aware `EXPLAIN SELECT` adds `PLANNER`, `ESTIMATED_ROWS`, `ESTIMATED_SELECTIVITY`,
`ESTIMATED_COST` and one `CANDIDATE` line per alternative. V1 fallback output uses
`PLANNER: RULE_BASED_V1` plus `FALLBACK_REASON`. Existing plan, index, predicate, rule and detail
lines remain present.

## Verification

Unit coverage verifies selective index choice, full-scan choice for low-cardinality predicates,
candidate reporting and missing-statistics fallback. SQL integration coverage verifies that persisted
statistics collected by `ANALYZE` feed cost-aware `EXPLAIN`. No release, tag or version change is
part of this branch.
