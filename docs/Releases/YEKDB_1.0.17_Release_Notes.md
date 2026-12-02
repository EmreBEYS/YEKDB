# YEKDB v1.0.17 — Checkpoint System & Recovery Optimization

YEKDB 1.0.17 adds restart-safe manual and automatic checkpoints on top of the v1.0.16 crash
recovery manager.

## Highlights

- SQL `CHECKPOINT` for every physical data file in the selected database.
- Configurable automatic checkpoint interval (`yekdb.checkpoint.auto-records`).
- Active transaction `firstLSN` / `lastLSN` and dirty-page `recLSN` tracking.
- CRC32-protected, versioned checkpoint metadata written atomically.
- WAL force, data flush, metadata publication and retention cleanup in crash-safe order.
- Safe retention of active transaction BEGIN records and complete before-image undo chains.
- Validated checkpoint recovery start with safe full-retained-WAL fallback.

## Measured recovery

On the release verification host, the seven-iteration median for the same 128-update workload moved
from 128 to 1 analyzed WAL records (99.219% reduction) and from 6.608 ms to 2.281 ms recovery
initialization (65.473% reduction). The method and limitations are in
`docs/Benchmarks/YEKDB_1.0.17_Checkpoint_Recovery.md`.

## Reliability and compatibility

- The v1 database header and 4096-byte page layout are unchanged.
- Existing v1.0.15/v1.0.16 WAL records remain readable.
- Missing, corrupt or stale checkpoint metadata triggers a safe complete retained-WAL scan.
- Repeated recovery remains idempotent.
- Core, CLI and launcher versions are aligned to `1.0.17`.

## Verification

- Full core regression suite: 2,066 tests passed, including checkpoint and forced-halt coverage.
- Windows and macOS packaging jobs verify their SHA-256 checksum files before GitHub Release
  publication.

## Packages

- `YEKDB-Setup-1.0.17.exe`
- `YEKDB-1.0.17-arm64.dmg`
- SHA-256 checksum files for both platforms

The macOS package uses ad-hoc signing. Windows code signing depends on the release runner's signing
configuration.
