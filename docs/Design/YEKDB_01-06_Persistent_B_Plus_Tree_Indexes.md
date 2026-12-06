# YEKDB 01-06 Persistent B+ Tree Indexes

## Scope

Sprint 01-06 removes the session-only index lifecycle. Each database owns an `indexes/catalog.yki`
file and an `indexes/catalog.yki.wal` recovery log. Existing table files and physical data-page
formats are not changed.

## Persistent page format

The index file starts with a versioned 64-byte metadata header. It stores the current generation,
root page ID, page count, serialized catalog length, catalog checksum and metadata checksum. The
root is page `0`. Catalog bytes continue through a linked sequence of fixed 4 KiB pages. Every page
stores its physical page ID, next-page ID, generation, used length and CRC32C checksum.

The serialized catalog contains the index metadata and the existing B+ Tree node graph. Loading
validates the physical metadata and page chain first, then checks index-name agreement, strict key
ordering, non-empty value buckets and pointer counts.

## WAL and publication

Every catalog mutation creates the next immutable page image. The complete image is appended to
the index WAL and forced before it can replace the index file. The WAL record classifies node-count
growth as `SPLIT`, node-count contraction as `MERGE`, and other changes as `MUTATION` or `CATALOG`.
The index file is written to a temporary sibling, forced, and atomically moved into place. A forced
commit marker completes the generation.

If a process stops after the WAL force but before publication or commit, startup selects the latest
valid image and republishes it only when the durable file has an older generation. Repeating
recovery therefore does not duplicate keys or pointers.

## Startup lifecycle

Physical table recovery still runs first. `USE DATABASE` then opens `IndexManager` with the selected
database path. The manager replays the index WAL, verifies the index file, deserializes the catalog
and reattaches mutation listeners to every restored index. New sessions can use the durable index
without scanning the table to rebuild it.

## Failure policy

- Torn WAL tails are truncated to the last complete checksummed record.
- An interrupted, valid WAL image is redone.
- Invalid metadata magic/version/checksum or root metadata fails startup.
- Invalid page identity, chain, generation or checksum fails startup.
- Invalid logical ordering or pointer counts fail startup.

## Verification

The Sprint 01-06 tests cover clean restart, SQL catalog reload, split recovery, repeated idempotent
recovery, merge/root contraction, corrupt metadata and corrupt pages. The full core and launcher
regression suites remain release gates for `v1.0.20`.
