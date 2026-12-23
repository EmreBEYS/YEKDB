# Sprint 01-16 · Structured query and index study

YEKDB stores JSON and ARRAY as UTF-8 strings. The parser lowers infix expressions into scalar calls before it builds SELECT and predicate trees. Evaluation scans candidates and parses the text. JSON fields use a string key or a zero-based integer index. Missing keys produce SQL NULL. JSON null produces the string `null` with `->` and SQL NULL with `->>`. JSON containment recursively checks object fields and array membership. Numbers compare by decimal value. Ordinary equality on extracted text remains a string comparison.

PostgreSQL-style arrays use braces. Membership compares decoded element text, ignores duplicates and excludes unquoted NULL from matches. A rectangular matrix supports two dimensions and flattens for membership tests. The runtime chooses JSON containment if both operands parse as JSON, otherwise ARRAY containment. Use matching operand formats. This implementation does not provide schema-directed casts for structured operators.

## Index options

| Predicate | Candidate design | Cost and verification |
| --- | --- | --- |
| `doc->>'city' = 'Paris'` | B+ tree on a fixed extracted path | One key per row. Record the path, text collation and missing-key policy. Recheck the expression. |
| `doc ? 'city'` | Inverted index on top-level keys | One posting per distinct key per document. Include keys with JSON null. |
| JSON containment | Postings for typed path/value pairs | Intersect the rarest postings first. Recheck nested arrays and empty objects to reject false positives. |
| ARRAY containment / overlap | Postings for distinct non-null members | Intersect for containment and union for overlap. Empty containment needs all non-null rows. |

A B+ tree over serialized JSON cannot answer semantic containment because whitespace and object order vary. Start with extracted paths for frequently queried scalar fields. Before enabling planner selection, measure candidate count, latency, index bytes and write amplification on selective and common keys. Compare exact result sets with scans after updates, deletes, rollback, schema rewrite, restart and MVCC visibility changes. Postings must resolve logical row IDs under the reader's snapshot. No structured index is enabled in this release.
