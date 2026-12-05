# Features

A comprehensive, implementation-accurate reference for everything SwipeWipe
does. The [README](../README.md) is the summary; this is the detail.

## Gallery

- **Timeline** over the on-device MediaStore index served through Room + Paging 3
  (page size 60, prefetch 90, placeholders disabled) — scrolling stays smooth on
  large libraries (benchmark: 50,000 rows).
- **Filters:** album, category (camera, screenshots, downloads, screen
  recordings, favorites, large files, unreviewed), date range.
- **Sorting:** date, name, size, duration, type.
- **Albums view** with per-album item counts and sizes. Albums can be marked
  *excluded* (hidden from cleaning sessions) or *protected* (the trash layer
  refuses to stage deletions from them, even programmatically).
- **Viewer** for photos and videos (Media3/ExoPlayer) with autoplay/mute
  preferences.

## Media operations

- **Favorite** toggling, **rename** (filename validation: illegal characters and
  traversal segments rejected, extension preserved), **copy/move** between
  MediaStore folders, and **direct deletion**.
- Copy/move insert with `IS_PENDING = 1`, stream bytes, verify size **and**
  SHA-256 against the source, then publish; a move re-hashes the source
  immediately before deleting it.
- All operations that Android requires consent for surface the system dialog
  (`RecoverableSecurityException` → `IntentSender` → retry on approval) instead
  of failing silently or attempting workarounds.

## Swipe-based cleaning

- **Session configuration:** source (all / photos / videos / screenshots / large
  files with a size threshold), album, optional date range, unreviewed-only, and
  order — chronological, reverse-chronological, random (stable per-session
  seed), largest-first.
- **Gestures:** left = delete, right = keep, up = favorite — with button
  equivalents, adjustable sensitivity (0.5–1.75), haptics, and animation speed.
- **Persistent sessions:** the queue, position, and every decision live in Room.
  Sessions survive process death and can be resumed or reconfigured; the queue
  is materialized once, so ordering is stable across restarts.
- **Undo:** the last decision — including a deletion — is undoable. A delete
  undo restores the item from the bin and remaps the review key (restored items
  receive a new MediaStore id).
- **No mid-review interruptions:** swipe-left never requests Android's deletion
  approval. The card advances only after a byte-verified recoverable copy exists
  in the app bin. Android's required original-removal consent is deferred to
  permanent bin deletion and grouped into one system dialog on Android 11+.
- **Decision fingerprinting:** recorded decisions store the source's
  dateModified + size; modified files become eligible again under
  "unreviewed only".
- **Session summary** with reviewed/kept/deleted/favorites counts, marked bytes,
  and actually reclaimed bytes; history of past sessions on the Storage screen.

## App-managed recycle bin

- Every deletion: `stage()` → **verified copy** (streamed SHA-256 + size, fsync,
  atomic rename, re-hash of the committed file) → durable state gate
  (`PENDING_ORIGINAL_REMOVAL`) → original removal deferred.
- Media SwipeWipe did not create remains visible in the system gallery until
  permanent bin deletion collects Android's approval; app-created media can be
  removed from MediaStore without an extra prompt.
- **Restore** to the original folder (root-level originals fall back to
  `Pictures/` / `Movies/` per platform limits) with conflict-safe
  `"(restored)"` naming — never overwrites existing media. Restores are
  resumable: the target URI is persisted before copying, so a crash resumes
  instead of duplicating.
- **Purge** (individual or empty-bin): re-verifies each backup, re-verifies each
  original still matches the secured hash (a concurrently edited original is
  never destroyed), groups pending originals into one
  `MediaStore.createDeleteRequest` on API 30+, and counts confirmed deletions as
  *actually reclaimed* bytes.
- **Retention:** per-item expiry (default 10 days, configurable 1–3650) with
  optional automatic permanent deletion via WorkManager. App-owned expired items
  are purged automatically; non-app-owned expired items are retained pending
  interactive approval — never silently discarded.
- **Crash recovery:** every state transition is a durable Room row;
  `reconcileInterruptedOperations()` runs at app start, after consent callbacks,
  and in the periodic worker, and every interrupted state has a defined,
  loss-free outcome.
- **Honest accounting:** bin contents are *marked for recovery*; only confirmed
  purges (and restores) count as *actually reclaimed*.

## On-device analysis

- **Exact duplicates** by streamed SHA-256, grouped with a recommended keep and
  reclaimable bytes.
- **Visually similar photos** via a 64-bit DCT perceptual hash + 8×8 average
  hash, clustered by Hamming distance (union-find).
- **Burst grouping** from filename patterns (`IMG_1234`, `IMG_1234 (1)`, …) and
  capture-time proximity.
- **Quality scoring:** Laplacian-variance blur detection and a blended
  sharpness/resolution score.
- **Smart categories:** screenshots, large videos (≥ 100 MB), old downloads,
  old screen recordings, low quality, potentially unnecessary.
- Analysis is **recommendation only** — the user performs every destructive
  action. Rows are invalidated when the source file changes; orphans are pruned
  during sync. Videos participate in exact-hash and size-based categories
  without bitmap decoding.

## Storage screen

- Device totals/available, photo vs. video bytes, recycle-bin bytes, all-time
  reclaimed bytes (ledger-based), top-10 albums by size, largest items, and
  cleaning history.

## Settings & shell

- Themes (system/light/dark/AMOLED), dynamic color (Material You, Android 12+),
  grid columns (2–6), default sort, swipe sensitivity, haptics, animation speed,
  video autoplay/mute, excluded and protected albums, retention and automatic
  deletion, expiration/session notifications, cleanup reminders, and optional
  **biometric lock** (BiometricPrompt with device-credential fallback).
- Five primary destinations (Gallery, Albums, Clean, Recycle Bin, Settings) plus
  Storage and Viewer; bottom bar on compact widths, navigation rail from 840 dp.
- Permission gate per API level, re-checked on every resume; on Android 14+,
  partial (selected-photo) access is supported with a "Limited access" banner.

## Explicit non-features

- No cloud sync, accounts, ads, analytics, or telemetry (no Internet permission).
- No automatic deletion of anything the user did not decide on — analysis
  recommends, the user disposes.
- No location display: GPS coordinates are never persisted or shown.
