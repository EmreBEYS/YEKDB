# YEKDB 01-09 JOIN Order and Algorithms

## Scope

Sprint 01-09 extends the Sprint 01-08 cost-based planner from single-table access paths to
left-deep multi-table plans. It uses Sprint 01-07 `ANALYZE` snapshots when present and keeps actual
row counts as an execution-time fallback. No persistent format changes are required.

## Algorithms

- **Nested loop** is the compatibility path for every supported JOIN type and the safe fallback for
  non-equality or unresolved conditions.
- **Index nested loop** is considered only for an equality condition whose right-side key has a
  catalogued B+ Tree index. The executor probes a materialized lookup while retaining the catalog
  eligibility decision and selected index in the plan.
- **Hash JOIN** builds the right-side equality key lookup and probes it from the current left input.

The executor always rechecks the ON condition. NULL equality keys are excluded from the lookup,
duplicate key buckets retain every matching row, and LEFT/RIGHT/FULL unmatched-row production is
shared with the established row assembler.

## JOIN order

The planner may reorder only two or more independent INNER JOIN branches that each connect directly
to the base table. Dependent chains, non-column conditions and all outer JOIN chains preserve source
order. The resulting plan records original clause positions so row sources remain aligned after a
safe reorder.

## Cost and cardinality

Nested-loop cost is proportional to `left_rows * right_rows`. Hash cost charges a right-side build
and left-side probes. Index nested-loop cost charges an index probe plus expected matches for every
left row. Distinct count and NULL fraction refine equality matches when statistics exist. Each plan
step records left, right and output cardinalities, selected algorithm, optional index and fallback
reason.

## EXPLAIN ANALYZE

JOIN-aware `EXPLAIN` emits the order decision, statistics usage, total estimated rows/cost and one
`JOIN_STEP` line per operator. `EXPLAIN ANALYZE` adds actual rows, elapsed nanoseconds, absolute row
estimation error and an estimated-cost/actual-time comparison.

## Safety and compatibility

- Existing SQL result semantics and public executor overloads remain available.
- Unsupported algorithm shapes fall back to nested loop instead of failing the query.
- Outer JOIN order is never changed.
- Table, row, page, index and statistics file formats are unchanged.
