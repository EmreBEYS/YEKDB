# YEKDB v1.0.22 — Query Optimization Stage 2

YEKDB 1.0.22 is the combined Sprint 01-07, 01-08 and 01-09 query-optimization release. It includes
durable statistics, cost-based single-table access paths, and cost-based multi-table JOIN planning.
Sprint 01-08 was intentionally not published as a separate release.

## Highlights

- Durable `ANALYZE` table/column/index statistics with recovery-safe persistence.
- Full-scan versus B+ Tree access-path costing with explicit rule-based fallback.
- Nested-loop, eligible index nested-loop and hash JOIN planning and execution.
- Safe multi-JOIN ordering for independent INNER branches.
- JOIN-aware `EXPLAIN ANALYZE` estimates, actual rows, duration and comparison output.

## SQL safety

- NULL equality keys do not match and duplicate matches are preserved.
- LEFT, RIGHT and FULL JOIN unmatched-row semantics remain intact.
- Outer and dependent JOIN chains retain source order.
- Unsupported JOIN shapes use nested loop.

## Verification

- Dedicated planner and executor regression tests cover algorithms, order, fallback, NULLs,
  duplicates, index eligibility and outer JOINs.
- Core regression suite: 2,103 tests passed, 0 failures/errors/skips.
- Launcher regression suite: 18 tests passed with 4 platform-dependent skips.
- Existing JOIN and EXPLAIN suites remain release gates.
- Core, launcher, Windows packaging and macOS packaging must pass before publication.

## Compatibility

- Java 21 remains required.
- Existing database, table, page, index and statistics formats are unchanged.
- Databases without statistics remain usable through safe planner fallbacks.
