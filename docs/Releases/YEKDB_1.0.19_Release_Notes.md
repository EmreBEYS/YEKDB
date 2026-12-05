# YEKDB v1.0.19 — Free Space, Safe VACUUM and Languages

YEKDB 1.0.19 completes Sprint 01-05 with reusable deleted-row space, page lifecycle visibility, a deliberately narrow VACUUM implementation and four-language user preferences.

## Highlights

- Free-space map and logically empty page detection without an on-disk migration.
- Deleted physical slot reuse that prevents repeated delete/insert workloads from growing indefinitely.
- `VACUUM table_name` reclaims tombstone payloads without moving active records.
- Turkish, English, German and Russian selection in Windows setup and launcher settings.
- Shared language preference for setup, launcher and SQL terminal.

## Safety

- VACUUM is rejected inside active transactions.
- Transactional inserts do not reuse tombstones, preserving logical rollback lookup.
- Page/slot IDs and active rows remain stable during VACUUM.
- Physical file truncation is intentionally deferred; reclaimed and empty page capacity is reused in place.

## Verification

- Storage growth and deleted-slot reuse tests.
- Empty-page and free-space map tests.
- Slot stability and active-row preservation tests.
- SQL VACUUM and transaction-boundary integration tests.
- Full core and launcher Maven suites remain release gates.

## Release preparation

Core, CLI, launcher and packaging defaults are aligned to `1.0.19`. The existing release workflow will produce Windows and macOS packages plus checksum manifests when `v1.0.19` is tagged.
