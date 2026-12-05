# YEKDB 01-05 Free Space and Page Lifecycle

## Scope

Sprint 01-05 prevents append-only growth after logical deletes without changing the current page format. A free-space map is rebuilt from durable page contents and records physical free bytes, reclaimable tombstone payload bytes, active/deleted counts and logically empty pages.

## Slot reuse

Autocommit inserts choose a best-fit candidate page and may replace a deleted record in the same physical slot. The new record receives a new logical record ID while its `pageId + slotId` address reuses the old allocation. During an active SQL transaction reuse is disabled so rollback can still find the deleted logical record by ID.

## Safe VACUUM boundary

`VACUUM table_name` removes only the payload bytes of deleted records. The tombstone header remains, preserving record count, slot order and all active physical pointers. Modified pages use the existing page write, WAL, buffer flush and checkpoint paths. VACUUM is rejected inside active transactions and never processes another table implicitly.

This initial boundary deliberately does not truncate the physical file or renumber pages. Empty pages and reclaimed bytes become immediately reusable by later inserts; physical tail truncation can be added later with a crash-atomic file lifecycle protocol.

## Compatibility and recovery

- No database header, page header or record header version changes.
- Existing data files build their map on open without migration.
- Partial VACUUM progress is logically safe because each compacted tombstone remains deleted and active rows are never moved.
- Index pointers remain stable because page and slot IDs do not change.

## Internationalization

Setup persists `language=tr|en|de|ru` in the per-user YEKDB state directory. Launcher and engine read the same preference and accept `-Dyekdb.language=...` overrides. Setup and the launcher preselect a supported operating-system language; the standalone engine keeps its existing English default until a preference is saved. Unsupported languages fall back to English. Launcher settings can change the preference after installation.
