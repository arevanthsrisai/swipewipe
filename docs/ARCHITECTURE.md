# Architecture

SwipeWipe is a single-module (`:app`) Kotlin Android application built with Jetpack Compose and organized as MVVM over three horizontal layers. There is no dependency-injection framework; wiring is explicit in one place. Package `com.swipewipe` is split by layer and feature:

```
feature/*  ──▶  domain/repository (interfaces)  ◀──  data/*  ──▶  core/* (Room, DataStore, MediaStore)
    ▲
app/ (Application, MainActivity, AppContainer, navigation shell)
```

- **`app/`** — `SwipeWipeApplication` (creates the container, schedules the recycle-bin worker, reconciles interrupted operations, kicks off the first MediaStore sync), `MainActivity` (a `FragmentActivity` because BiometricPrompt requires one), `AppContainer` (manual DI: constructs the database, settings, and all five repositories), `SwipeWipeApp` (permission gate, biometric lock, Navigation-Compose shell with five bottom destinations plus Storage and Viewer routes).
- **`domain/repository/`** — interfaces (`MediaRepository`, `ReviewRepository`, `TrashRepository`, `StorageRepository`, `SettingsRepository`, `AnalysisRepository`) implemented by `data/`. Feature code depends only on these interfaces.
- **`data/`** — MediaStore indexing and file operations (`media/`), the app-managed recycle bin (`trash/`), persistent review sessions (`review/`), storage accounting (`storage/`), on-device analysis (`analysis/`).
- **`core/`** — `model/` (domain models and enums shared across layers), `database/` (Room entities, DAOs, mappers), `datastore/` (Preferences DataStore settings), `ui/` (theme, shared composables, formatters).
- **`feature/`** — one package per screen: `gallery`, `albums`, `clean`, `trash`, `storage`, `settings`, `viewer`. Each screen is a Compose `Screen` plus a `ViewModel` exposing a `StateFlow<UiState>`.

## MVVM data flow

1. Compose screens collect ViewModel `StateFlow`s via `collectAsState` and never touch repositories directly.
2. ViewModels are constructed with repository interfaces (created on demand through `AppContainer` inside navigation composable factories) and serialize state-changing work through an `actionMutex`, so concurrent user actions cannot interleave a transaction.
3. Repositories own all I/O on `Dispatchers.IO` and expose either `Flow` (queries) or `suspend` functions (commands). Room `Flow`s and Paging `Flow`s stream updates reactively.

### Navigation

`SwipeWipeApp` hosts a `NavHost` with destinations `gallery?bucket=&category=`, `albums`, `clean?category=`, `bin`, `settings`, `storage`, and `viewer/{key}`. Bottom `NavigationBar` on compact widths; `NavigationRail` from 840 dp. A `MediaPermissionGate` composable requests the right permission set per API level and re-checks access on every `ON_RESUME`; a "Limited access · add photos" banner appears when only selected-photo access is granted. When biometric protection is enabled, a `BiometricPrompt` (strong biometric or device credential) gates the whole UI.

## Room database (schema v2)

`SwipeWipeDatabase` (file `swipewipe.db`) is version **2** with `exportSchema = true` (JSON schemas under `app/schemas/`) and a single `AutoMigration(from = 1, to = 2)` (adds the `sourceModifiedSeconds`, `sourceIsFavorite`, `lastError` defaults to `trash`). Entities:

| Table | Purpose | Key indices |
|---|---|---|
| `media` | Mirror of MediaStore images/videos (one row per item, primary key `key = volume:id`) | `dateAddedSeconds`, `bucketKey`, `type`, `sizeBytes`, `isFavorite`, `displayName` |
| `review_state` | Latest decision per media key, with the source fingerprint (dateModified + size) that made the decision valid | — |
| `review_session` | Session config snapshot, counters, position, marked vs. actual reclaimed bytes | — |
| `review_queue` | The stable, persisted review order (PK `sessionId`+`position`) | `mediaKey` |
| `review_action` | Append-only decision journal used for undo; stores previous favorite and previous review-state values | `sessionId`, `mediaKey` |
| `trash` | One row per deletion with the full original identity, backup file path, SHA-256, durable `state`, expiry, and `restoredUri` | `state`, `expiresAtMillis`, `mediaKey`, `sessionId` |
| `media_analysis` | Exact hash, perceptual/average hash, blur and quality scores, burst group | `exactSha256`, `perceptualHash`, `burstGroup` |
| `cleaning_history` | Completed-session summaries | — |
| `storage_event` | Reclaimed-bytes ledger (`PERMANENT_TRASH_DELETION`, `RESTORE`) | `createdAtMillis`, `sessionId` |

DAO queries are state-checked for destructive transitions (`deleteStaged` only deletes `SECURING`/`PENDING_ORIGINAL_REMOVAL` rows, `deleteRestoring` only `RESTORING`, `deletePurging` only `PURGING`), so a state change between check and delete fails loudly instead of corrupting the machine.

## DataStore

`SettingsDataStore` (Preferences DataStore file `swipewipe_settings`) holds all user preferences as a `Flow<AppSettings>`: retention days (default 10, range 1–3650), automatic deletion (default on), theme (system/light/dark/AMOLED), dynamic color, grid columns (2–6), default sort, swipe sensitivity (0.5–1.75), haptics, animation speed, video autoplay/mute, excluded/protected album key sets, expiration/session notifications, cleanup reminders, and biometric protection. Media-sync bookkeeping (last MediaStore generation, last sync time) lives in a small `SharedPreferences` (`media_sync`) because it is cache metadata, not user preference.

## MediaStore synchronization

`MediaStoreMediaRepository` keeps the Room `media` table consistent with MediaStore:

- **Change detection:** a `ContentObserver` on `MediaStore.Files` (external volume) emits into a `MutableSharedFlow`; requests are debounced 700 ms and trigger `synchronize()`. The observer is registered in the repository's `init`.
- **Generation short-circuit:** on API 30+, `MediaStore.getGeneration(VOLUME_EXTERNAL)` is compared to the stored generation; an unchanged generation with existing fingerprints skips the scan entirely. On API 29 every sync performs the fingerprint pass (still keyset-paginated).
- **Keyset pagination:** rows are queried from `MediaStore.Files` with `MEDIA_TYPE IN (IMAGE, VIDEO)` and `_ID > lastId`, sorted ascending by `_ID`, 750 per page — no offset queries, stable under concurrent inserts. Each page is diffed against stored fingerprints (`dateModifiedSeconds`, `sizeBytes`, `generation`) and only changed rows are upserted.
- **Removals:** keys not seen during the pass are deleted in chunks of 500; orphaned `media_analysis` rows are pruned afterwards.
- **Projection:** id, type, display name, MIME type, size, date added/modified/taken, dimensions, duration, orientation, bucket id/name, relative path, favorite flag, volume name. Location columns are not persisted (latitude/longitude stay null).
- **Query layer:** gallery and album queries are built by `MediaQueryBuilder` into raw SQLite (supporting settings like excluded/protected albums) and served through Room's Paging integration: `PagingConfig(pageSize = 60, prefetchDistance = 90, enablePlaceholders = false)`.

### File operations and consent

`rename`, `setFavorite`, `copyTo`, `moveTo`, and `deleteDirect` all go through `ContentResolver`. Anything that can raise `RecoverableSecurityException` maps it to `MediaOperationResult.NeedsConsent(intentSender)`; the UI launches the sender via `StartIntentSenderForResult` and retries on approval. Copy and move insert with `IS_PENDING = 1`, stream the bytes, verify size **and** SHA-256 against the source, publish with `IS_PENDING = 0`, and delete the pending row on any failure; `moveTo` additionally re-hashes the source immediately before deleting it. Rename and relative-path inputs are validated (illegal characters, traversal segments, path length) before touching MediaStore.

## Review queue, decisions, and undo (`RoomReviewRepository`)

- **Start:** a `ReviewSessionConfig` (filter + order + random seed) is snapshotted into `review_session`; matching media (respecting unreviewed-only semantics and source fingerprints) is materialized into `review_queue` in the chosen order. The queue is the stable review order across process restarts; random uses a per-session seed.
- **Decisions:** KEEP/FAVORITE/SKIP write `review_state` + a `review_action` journal entry and advance `currentPosition`. DELETE is *not* recorded until the trash flow confirms the original is gone (see below); only then is the decision recorded with the `trashId`.
- **Undo:** the newest journal entry is reversed — review position rolls back, the previous decision state is restored, a favorite undo rewrites `IS_FAVORITE` on MediaStore (consent-aware), and a delete undo restores the trash item and remaps the review key (`remapRestoredMedia`) because a restored item gets a new MediaStore id.
- **Fingerprinting:** a stored decision is only valid while the source's `dateModified`/`size` match; modified files become eligible again when "unreviewed only" is enabled.
- **Completion:** when position reaches total, the session completes into a summary (kept/deleted/favorites counts, marked bytes, actual reclaimed bytes) and a `cleaning_history` row. The Clean screen can always resume the latest incomplete session.

## Trash: recoverable deletion (state machine)

`AppTrashRepository` treats recoverability as a transactional property. Backups live under `context.filesDir/recoverable-media/` (app-internal storage, with a 32 MiB free-space safety reserve checked before any copy). A repository-wide mutex serializes mutations.

```
            stage()            secureCopy()                       restore() / undo
  ┌──────────────────┐   ┌─────────────────────────┐   ┌───────────────────────────────┐
  │     SECURING     │──▶│ PENDING_ORIGINAL_REMOVAL │──▶│            IN_BIN             │
  └──────────────────┘   └─────────────────────────┘   └──────────────┬────────────────┘
          │  copy fails / cancelled                    restore()      │ permanentlyDelete(),
          ▼  original never touched                    ▼              │ emptyBin(), purgeExpired()
      row deleted (original intact)              RESTORING ◀──────────┤
                                                 (durable phases:     ▼
                                                  copy-pending /     PURGING
                                                  publish-pending)   (file deleted, then row +
                                                                     storage event, one transaction)
```

**Delete (stage → secure → defer system removal):**
1. `stage()` creates the `trash` row (`SECURING`) with a UUID backup path and computes `expiresAtMillis` from the retention settings (null when automatic deletion is off). Protected albums are rejected here.
2. `secureCopy()` streams the original to a `.part` file, hashing and counting bytes in-flight, fsyncs, atomically renames it into place, then re-hashes the committed file and compares against both the stream digest and the expected size. It transitions to `PENDING_ORIGINAL_REMOVAL` — the durable gate that permits original removal. Swipe review advances at this point.
3. During swipe cleaning, `RecoverableSecurityException` is deliberately deferred: the verified copy stays in the bin and no system dialog interrupts the card flow. App-owned media (or media whose original is already gone) can be removed immediately; other apps' originals remain visible until purge.
4. At permanent deletion, `preparePermanentDeletion()` re-verifies each backup, verifies each original still matches the secured SHA-256 (so a concurrently edited original is never destroyed), and groups pending originals into one `MediaStore.createDeleteRequest` on API 30+. Removal is then re-queried per URI; presence is tri-state (`EXISTS`/`MISSING`/`UNKNOWN`), and `UNKNOWN` always preserves both copies. Approval is followed by a fresh removal attempt + verification; denial retains the pending recoverable copy. The review decision may be recorded while the original is still present because the recoverable copy is durable.

**Restore:** restores verify the backup again (size + SHA-256), then insert into the item's original collection and relative path with `IS_PENDING = 1`, pick a conflict-free display name (`"(restored)"` suffixes), persist the target URI *before* copying (durable resume point), copy + verify (size + SHA-256), publish (`IS_PENDING = 0`) and verify publication. Each phase is recorded in the row (`lastError` markers "restore copy pending"/"restore publish pending") so a crash resumes against the recorded URI instead of re-inserting. `finalizeRestore()` deletes the backup and the row last (state-checked). Items originally stored at the filesystem root are restored to a platform-supported default folder — see `PLATFORM_LIMITATIONS.md`.

**Purge:** only verified `IN_BIN` items (or pending items whose original is definitively gone after approval) can be permanently deleted. Actual on-disk bytes are snapshotted before the row is marked `PURGING`; the backup file is deleted, then row deletion + `storage_event` accounting happen in one Room transaction — this is where *actual* reclaimed bytes are counted.

**Crash recovery — `reconcileInterruptedOperations()`:** run at app start, after consent callbacks, and in the periodic worker; every non-quiescent row has a defined outcome:

| Interrupted state | Recovery |
|---|---|
| `SECURING` | Discard the temporary `.part` file; keep the row and the untouched original. |
| `PENDING_ORIGINAL_REMOVAL` | If MediaStore says the original is `MISSING`, promote the row to `IN_BIN`; otherwise leave it pending (the original is still there). |
| `RESTORING` (no recorded URI, or target `MISSING`) | Verify the backup and return the item to `IN_BIN`. |
| `RESTORING` (recorded URI exists) | Resume/finalize the verified restoration. |
| `PURGING` | If the backup file still exists and can't be deleted, return to `IN_BIN`; otherwise complete the row deletion + accounting. |

**Retention:** `applyRetentionPolicy()` recomputes `expiresAtMillis` for all bin items when the user changes retention days or toggles automatic deletion. `purgeExpired()` is a no-op while automatic deletion is disabled — disabled stays disabled.

## WorkManager

`RecycleBinWorker` (CoroutineWorker) does three things per run: reconcile interrupted operations, post the "expiring soon" notification for items expiring within 36 hours (when notification setting is on and permission granted), and purge expired items (no-op if automatic deletion is off). Failures retry up to 4 times.

`RecycleBinScheduler` (called from `Application.onCreate`) enqueues:
- a unique periodic job every **12 hours** (1-hour flex) with a battery-not-low constraint, policy `KEEP`;
- a unique one-time startup reconcile, policy `KEEP`.

Timing is therefore approximate by design — Android may defer work (Doze, battery saver); correctness never depends on the worker firing on time. See `PLATFORM_LIMITATIONS.md`.

## Analysis

`LocalAnalysisRepository` runs entirely on-device over the Room index:

- **Exact duplicates:** streamed SHA-256 per item, grouped by hash.
- **Visually similar / bursts (photos only):** 32×32 grayscale DCT-based 64-bit perceptual hash plus an 8×8 average hash; similarity clusters photos by Hamming distance (union-find). Burst groups combine filename patterns (`IMG_1234`, `IMG_1234 (1)`, …) and capture-time proximity. Bitmaps are decoded with `inSampleSize` and recycled deterministically.
- **Quality:** Laplacian-variance blur score and a blended quality score (0.6 · sharpness + 0.4 · resolution) drive the BLURRY / LOW_QUALITY categories; size thresholds drive LARGE_VIDEOS (≥ 100 MB), and path/name heuristics drive SCREENSHOTS, DOWNLOADS, and SCREEN_RECORDINGS categories. `DuplicateGroup`s carry a recommended keep and reclaimable bytes.
- **Freshness:** analysis rows remember `sourceModifiedSeconds`; changed sources are re-analyzed on demand, and sync removes orphaned rows. Perceptual work is lazily re-run, so a fresh sync stays cheap; videos get exact-hash and category analysis without bitmap decoding.

## Storage accounting

`RoomStorageRepository` combines Room aggregates with `StatFs` on internal data: device totals/available, photo vs. video bytes, recycle-bin bytes (IN_BIN + PENDING_ORIGINAL_REMOVAL = *marked for recovery*), all-time *actually reclaimed* bytes from the `storage_event` ledger, top-10 albums by size, largest items, and cleaning history. Marked and reclaimed are deliberately separate numbers: bytes count as reclaimed only after a confirmed permanent deletion (or are excluded when a restore succeeds).

## Testing architecture

- **Host (JVM) tests** (`app/src/test`, JUnit 4 + Robolectric, `returnDefaultValues` enabled) cover review ordering/persistence/skip/undo accounting, retention timestamps and day boundaries, copy verification failure paths, restore conflict naming, purge accounting, and query building — with hand-written fakes (`CleanTestFakes.kt`) instead of a mocking framework.
- **Instrumented tests** (`app/src/androidTest`) use a real device/emulator: `AppTrashRepositoryInstrumentedTest` creates real MediaStore files (app-owned, so no system consent needed), exercises delete→restore→purge plus safety scenarios, and cleans up in `@After`; `LargeLibraryPerformanceTest` seeds 50,000 synthetic rows and benchmarks Paging/sync/album queries with query-plan logging.
- The intended full matrix (device checks, process-death/reboot scenarios, accessibility) is tracked in `docs/TESTING.md`; current verified evidence is summarized in the README.

## Build configuration notes

- AGP 8.13.2 / Kotlin 2.2.21 (KSP) / compileSdk 36 / minSdk 29 / targetSdk 36; Java 17 toolchain.
- Room via KSP with `room.schemaLocation` (schemas exported) and incremental KSP.
- Unit tests: `isIncludeAndroidResources = true`, `isReturnDefaultValues = true` (Robolectric-friendly).
- Lint: `abortOnError = true`, `checkReleaseBuilds = true`.
- Release: R8 minify + resource shrinking; the debug variant appends `.debug` to the application ID and `-debug` to the version name.
