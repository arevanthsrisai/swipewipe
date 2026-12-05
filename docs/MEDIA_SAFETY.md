# Media safety

How SwipeWipe guarantees that no swipe can cause immediate, unrecoverable loss —
and where the platform makes that guarantee conditional.

## The core rule

> **A deletion is only ever performed after a verified, recoverable copy of the
> bytes exists in the app-managed bin.**

Concretely, every swipe-left deletion:

1. **Stages** a durable `trash` row (`SECURING`) with the original's full
   identity, a UUID backup path, and the expiry computed from your retention
   settings. Protected albums are rejected here — they are never staged.
2. **Secures a copy:** the original is streamed to a `.part` file while hashing
   and counting bytes in-flight, fsynced, atomically renamed into place, then
   **re-hashed from the committed file** and compared against both the stream
   digest and the expected size. Only then does the row move to
   `PENDING_ORIGINAL_REMOVAL` — the durable gate that permits touching the
   original. The review card advances at this point, not before.
3. **Defers system removal.** Android's required deletion consent is *not*
   requested during review. For media SwipeWipe did not create, the original
   stays visible in the system gallery until you permanently delete it from the
   bin (one grouped approval on Android 11+).

If any step fails — out of space (a 32 MiB free reserve is checked first), I/O
error, process death — the original was never touched and the temporary
`.part` file is reconciled away at next start.

## Permanent deletion safeguards

Purging (individually or "Empty Bin") is the only step that can make data
disappear, and it is armored on every side:

- Each backup is **re-verified** (size + SHA-256) before the purge proceeds.
- Each original is **re-verified against the secured hash** — a file that was
  edited after the deletion was staged is never destroyed; the item stays
  pending.
- Removal consent is grouped via `MediaStore.createDeleteRequest` on Android 11+
  (per-item dialogs on Android 10). **Approval is not treated as proof:** after
  approval, removal is re-attempted and re-queried per URI. Any indeterminate
  outcome (`UNKNOWN` presence) preserves both copies and leaves the item
  pending. Denial retains the recoverable copy.
- The backup file is deleted before the row; row deletion + reclaimed-bytes
  accounting happen in a single Room transaction.

## Restoration safeguards

- Backups are re-verified (size + SHA-256) before any restore attempt.
- Restores never overwrite: conflict-free `"(restored)"` / `"(restored N)"`
  naming with a bounded search.
- The target URI is **persisted before copying**, so a crash resumes against the
  recorded URI instead of inserting a duplicate; each durable phase is recorded
  in the row (`lastError` markers).
- After copying, the restore is verified (size + SHA-256) and only then
  published; the backup and row are deleted last, state-checked.
- Root-level originals are restored to `Pictures/` / `Movies/` (platform
  limitation — media rows cannot exist at the filesystem root) and the result
  honestly reports `restoredToOriginalLocation = false`.
- Undo of a swipe-left deletion is exactly a restore, plus remapping the review
  queue entry to the item's new MediaStore id.

## Interruption is a designed-for state

`reconcileInterruptedOperations()` runs at app start, after consent callbacks,
and in the periodic worker. Every non-quiescent row has a defined, loss-free
outcome:

| Interrupted state | Recovery |
|---|---|
| `SECURING` | Discard the `.part` file; keep the row and the untouched original. |
| `PENDING_ORIGINAL_REMOVAL` | Original `MISSING` in MediaStore → promote to `IN_BIN`; otherwise leave pending (original still present). |
| `RESTORING` without a recorded URI (or target `MISSING`) | Verify the backup and return the item to `IN_BIN`. |
| `RESTORING` with a recorded URI | Resume/finalize the verified restoration. |
| `PURGING` with an undeletable backup file | Return to `IN_BIN`. |

## Automatic deletion is bounded

- Automatic purge (WorkManager, ~12 h cadence) only ever touches
  **app-owned** expired items.
- Expired items from other apps are **retained pending interactive approval** —
  background workers cannot show Android's consent dialog, so they are never
  silently discarded.
- With automatic deletion disabled, expiration never runs. Disabled stays
  disabled.
- Purges can happen *later* than the expiry timestamp (Doze/battery saver), but
  never earlier, and never without your prior decision that created the expiry.

## What can still lose data (platform limits)

Stated plainly, because safety marketing without limits is a lie:

1. **Uninstall / "Clear data" destroys the bin.** Backups are app-internal
   files; Android removes them with the app. `allowBackup="false"` keeps them
   out of cloud backups by design. Items already deleted from the gallery are
   unrecoverable after that point.
2. **Bin contents cost double storage** until restored/purged (backup + still
   present original).
3. **Android 10 non-app-owned deletions are per-item dialogs** — there is no
   batch consent at that API level.
4. **Selected-photo access (Android 14+)** makes unselected media invisible;
   a vanished source is treated as a safe stop, never as proof of deletion.

The full list, including OEM/physical-device caveats, lives in
[`PLATFORM_LIMITATIONS.md`](PLATFORM_LIMITATIONS.md).

## How this is tested

- `app/src/androidTest/.../AppTrashRepositoryInstrumentedTest.kt` — real
  MediaStore files on-device: delete → verified restore → permanent purge;
  root-path fallback; changed-source protection; denied/retied approval;
  path-traversal rejection; interrupted copy never removing the original.
- `app/src/test/...` — host-side coverage of copy verification failure paths,
  restore conflict naming, retention math, purge accounting, and undo.
- The UI end-to-end run described in the README exercised the deferred-approval
  flow on Android 14 with real files.
