<div align="center">

# SwipeWipe

**Swipe through your gallery. Keep what matters. Wipe the rest — recoverably.**

[![CI](https://github.com/revanth/swipewipe/actions/workflows/ci.yml/badge.svg)](https://github.com/revanth/swipewipe/actions/workflows/ci.yml)
[![Release](https://github.com/revanth/swipewipe/actions/workflows/release.yml/badge.svg)](https://github.com/revanth/swipewipe/releases)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Platform: Android 10+](https://img.shields.io/badge/platform-Android%2010%2B-3DDC84.svg?logo=android)](README.md#requirements)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.2-7F52FF.svg?logo=kotlin&logoColor=white)](https://kotlinlang.org)

</div>

---

SwipeWipe is a native Android gallery cleaner for privacy-conscious users with large photo and video libraries. It is a local-first gallery with a swipe-based review workflow: every deletion first creates a verified, recoverable backup in an app-managed recycle bin before the original is removed from MediaStore, so no swipe can cause immediate, unrecoverable loss.

- **Platform:** Android 10 (API 29) and newer
- **Stack:** Kotlin, Jetpack Compose (Material 3), Room, Paging 3, DataStore, WorkManager, Media3, Coil, coroutines/Flow
- **Module layout:** single Gradle module (`:app`), package `com.swipewipe`

## Verification status

Verified evidence as of this writing:

- **39 host-side unit tests pass** (`testDebugUnitTest`, JUnit 4 + Robolectric). They cover review ordering and session accounting, recycle-bin retention and day-boundary math, interrupted-copy and hash/size-mismatch handling, restore conflict naming, purge accounting, and query building.
- **`lintDebug` and `assembleDebug` pass.** Release builds use R8 minification and resource shrinking.
- **Six real MediaStore instrumented tests pass** (`connectedDebugAndroidTest`) on an Android 14 emulator. They create real files on-device through MediaStore and clean up after themselves. Coverage includes delete → verified restore → permanent purge, root-path fallback to Pictures when exact root restoration is disallowed, changed-source protection, denied/retied approval, path-traversal rejection, and interrupted copy never removing the original.
- **A 50,000-row Room/Paging performance benchmark passed on an Android 14 emulator** (`LargeLibraryPerformanceTest`), covering paged gallery loads, forward scrolling, search/sort, album aggregation, and incremental sync writes with bounded query plans.
- **A real UI end-to-end run on Android 14 verified the deferred deletion flow:** indexed MediaStore content, swipe-left advanced without a prompt, non-owned items appeared in Recycle Bin as pending recoverable items, Empty Bin grouped two pending originals into one system approval, and approval purged four items while recording 1.7 MB as actually reclaimed. This was a manual validation run, not a complete automated E2E suite.

Not yet claimed: a complete automated E2E suite, a physical-device test matrix (OEM MediaStore variations, removable storage, very large real libraries), and production release validation. See `docs/TESTING.md` for the intended full matrix and `docs/PLATFORM_LIMITATIONS.md` for known platform constraints.

## Screenshots

Captured from the app running on an Android 14 emulator.

| Gallery | Swipe review | Recycle bin |
|---|---|---|
| ![Gallery](docs/img/screenshots/01-gallery.png) | ![Swipe review](docs/img/screenshots/04-review-card.png) | ![Recycle bin](docs/img/screenshots/05-recycle-bin.png) |

| Albums | Session setup | Settings |
|---|---|---|
| ![Albums](docs/img/screenshots/02-albums.png) | ![Session setup](docs/img/screenshots/03-clean-setup.png) | ![Settings](docs/img/screenshots/06-settings.png) |

![Swipe-to-clean demonstration](docs/img/swipe-demo.gif)

## Download

Installable APKs are published on the [Releases page](https://github.com/revanth/swipewipe/releases) — `swipewipe-<version>-debug.apk` (signed with a debug key, installable) and `swipewipe-<version>-release-unsigned.apk` (minified; sign it yourself or use the debug APK). Each release ships a `SHA256SUMS.txt`; verify before installing:

```
sha256sum --check SHA256SUMS.txt
```

SwipeWipe is not published on Google Play or any app store.

## Quick start

1. **Install and open** SwipeWipe, then grant photo/video access — full library or selected photos (Android 14+; a "Limited access" banner appears and can be extended any time).
2. **Albums** — mark albums as *excluded* (hidden from cleaning) or *protected* (deletions refused outright).
3. **Clean** — pick a source, order, and filters, then swipe: **left deletes, right keeps, up favorites**. Every gesture has a button equivalent, and the last decision can be undone. Sessions persist — close the app any time and resume.
4. **Recycle Bin** — every swipe-left deletion sits here as a verified, restorable copy. Restore any item (never overwrites; conflict-safe naming) or *Empty Bin*, which groups pending originals into a single Android approval. Retention (default 10 days) and automatic deletion are configured in Settings.

## Privacy and local-first

- All media, analysis, and history stay on the device. The manifest declares **no Internet permission**, so the app cannot upload anything; cleartext traffic is disabled.
- No account, no ads, no analytics, no tracking.
- Analysis (duplicate detection, quality scoring) runs on-device. The user makes every destructive decision; analysis only recommends.
- `allowBackup="false"` is deliberate: recycle-bin backups are app-internal and intentionally excluded from platform backup. See `docs/PLATFORM_LIMITATIONS.md` for what this means on uninstall.

## Features

### Gallery and browsing
- Paged gallery timeline over the on-device MediaStore index (Paging 3, page size 60, placeholders disabled), with filters by album, category (camera, screenshots, downloads, screen recordings, favorites, large files, unreviewed), date range, and sort order (date, name, size, duration, type).
- Albums view with per-album item counts and sizes; albums can be marked **excluded** (hidden from cleaning) or **protected** (cleaning refuses to touch them).
- Full-screen viewer for photos and videos (Media3/ExoPlayer playback, autoplay/mute settings).

### Media operations
- Favorite toggling, rename (with filename validation and extension preservation), copy and move between MediaStore folders, and direct deletion.
- Copy/move verify the destination byte-for-byte (SHA-256 and size) before anything destructive happens; a move deletes its source only after the verified copy exists.
- All MediaStore mutations surface Android's consent dialog when required instead of failing silently.

### Swipe-based cleaning
- Configurable review sessions: source (all / photos / videos / screenshots / large files with a size threshold), album, date range, unreviewed-only, and order (chronological, reverse-chronological, random with a stable seed, largest-first).
- Card-based swipe review: **left = delete, right = keep, up = favorite**, plus button equivalents for every gesture; adjustable sensitivity, haptics, spring animations.
- **Persistent, resumable sessions:** the queue, position, and every decision persist in Room; sessions survive process death and can be resumed or reconfigured.
- **Undo:** the last decision (including a deletion) can be undone; a deleted item is restored to the gallery and the review position rolls back.
- Swipe-left never asks for Android deletion approval during review. The card advances only after a byte-verified recoverable copy is in the app bin. Android's required original-removal approval is deferred until permanent bin deletion, where pending items are grouped into one system dialog on Android 11+.
- Session summary and cleaning history with reviewed/kept/deleted/favorites counts, marked bytes, and actually reclaimed bytes.

### App-managed recycle bin
- Every deletion stages a temporary copy and verifies it (streamed SHA-256 + size + fsync + re-hash). Media SwipeWipe did not create remains visible in the original gallery until permanent bin deletion receives Android's required approval; app-created media can be removed from MediaStore without that extra system prompt.
- Bin items are restorable to their original folder (with conflict-safe naming) and can be purged permanently, individually, or as an "empty bin"; purged items are counted as *actual* reclaimed storage.
- Retention policy: per-item expiration timestamps (default 10 days, configurable 1–3650) and optional automatic permanent deletion. App-owned expired media is purged automatically. For non-app-owned media, Android requires interactive approval, so expired pending items are retained safely until approved; they are never silently discarded.
- Crash/process-death recovery: every state transition is a durable Room row, and interrupted operations (copy, removal, restore, purge) are reconciled at app start, after consent callbacks, and by a periodic worker.
- Accurate storage accounting distinguishes *marked for recovery* (bin contents) from *actually reclaimed* (confirmed permanent deletions and restores).

### On-device analysis
- Exact duplicates (SHA-256), visually similar photos (64-bit DCT perceptual hash with Hamming-distance clustering), burst grouping (filename pattern + capture time), blur/quality scores, and smart categories (screenshots, large videos, old downloads, old screen recordings, low quality, potentially unnecessary).
- Analysis results are invalidated when the source file changes and orphaned rows are pruned during sync. Perceptual hashing applies to photos; videos participate in exact-hash and size-based categories.

### Settings
- Themes (system/light/dark/AMOLED), dynamic color, grid columns (2–6), default sort, swipe sensitivity, haptics, animation speed, video autoplay/mute, excluded and protected albums, retention and automatic deletion, expiration/session notifications, cleanup reminders, and optional biometric lock (BiometricPrompt with device-credential fallback).
- Five primary destinations (Gallery, Albums, Clean, Recycle Bin, Settings) plus Storage and Viewer; bottom bar on compact widths, navigation rail from 840 dp.

## Requirements

- **JDK 17** (the build targets Java 17 / JVM 17).
- **Android SDK** with platform **API 36** (compileSdk/targetSdk 36) installed; the Gradle wrapper downloads dependencies from Google/Maven Central on first run.
- A device or emulator on **API 29+** for instrumented tests and manual use; the performance benchmark ran on an Android 14 emulator.
- Windows/macOS/Linux with `gradlew`/`gradlew.bat` from the repository root.

## Build and test

Run from the project root (`gradlew.bat` on Windows):

| Command | What it does |
|---|---|
| `gradlew testDebugUnitTest` | Runs the 39 host-side unit tests (JUnit 4 + Robolectric). |
| `gradlew lintDebug` | Runs Android Lint for the debug variant (`abortOnError` is enabled). |
| `gradlew assembleDebug` | Builds the debug APK. |
| `gradlew assembleRelease` | Builds the minified, resource-shrunk release APK (unsigned unless signing is configured). |
| `gradlew connectedDebugAndroidTest` | Runs instrumented tests on a connected device/emulator (API 29+). Tests create their own MediaStore files and remove them afterwards. |

**Debug APK output:** `app/build/outputs/apk/debug/app-debug.apk`
**Release APK output:** `app/build/outputs/apk/release/app-release-unsigned.apk`

Install on a connected device/emulator:

```
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

The debug build uses the application ID `com.swipewipe.debug` (version `1.0.0-debug`), so it installs alongside a release build. First launch asks for photo/video permissions; on Android 14+ you may grant full or selected-photos access.

## Project layout

```
app/src/main/java/com/swipewipe/
  app/        Application, MainActivity, manual DI container, navigation shell
  core/
    model/    Domain models shared across layers
    database/ Room entities, DAOs, mappers (schema v2, exported to app/schemas)
    datastore/ Settings via Preferences DataStore
    ui/       Theme, shared composables, formatters
  data/
    media/    MediaStore indexing, sync, and file operations
    trash/    App-managed recycle bin, worker, notifications
    review/   Persistent review sessions and undo journal (Room)
    storage/  Storage snapshot and reclaimed-bytes accounting
    analysis/ On-device image analysis and grouping
  domain/
    repository/ Repository interfaces implemented by data/
  feature/    gallery, albums, clean, trash, storage, settings, viewer
app/src/test/        Host-side unit tests (JUnit 4 + Robolectric)
app/src/androidTest/ Instrumented MediaStore/performance tests
docs/                Architecture, media safety, build, features, privacy, roadmap, testing, platform limits
```

## Documentation

**Project:**

- [`CHANGELOG.md`](CHANGELOG.md) — version history.
- [`CONTRIBUTING.md`](CONTRIBUTING.md) — how to contribute and the project's conventions.
- [`SECURITY.md`](SECURITY.md) — security policy and private vulnerability reporting.
- [`CODE_OF_CONDUCT.md`](CODE_OF_CONDUCT.md) — community guidelines.
- [`LICENSE`](LICENSE) — MIT license.
- [`PRODUCT.md`](PRODUCT.md) — product scope, principles, and accessibility commitments.

**Technical (`docs/`):**

- [`ARCHITECTURE.md`](docs/ARCHITECTURE.md) — layering, Room schema, MediaStore sync, review queue, trash state machine, WorkManager, analysis.
- [`MEDIA_SAFETY.md`](docs/MEDIA_SAFETY.md) — recycle-bin implementation, restoration, deletion safeguards, and what the platform limits.
- [`PLATFORM_LIMITATIONS.md`](docs/PLATFORM_LIMITATIONS.md) — Android consent semantics, root-level restore fallback, uninstall behavior, and other platform constraints.
- [`PRIVACY.md`](docs/PRIVACY.md) — privacy practices and every requested permission.
- [`BUILD.md`](docs/BUILD.md) — build, signing, and release instructions.
- [`FEATURES.md`](docs/FEATURES.md) — comprehensive feature reference.
- [`TESTING.md`](docs/TESTING.md) — verification strategy and the intended test matrix.
- [`ROADMAP.md`](docs/ROADMAP.md) — planned improvements.

## Roadmap

See [`docs/ROADMAP.md`](docs/ROADMAP.md) — near-term priorities are the physical-device validation matrix and analysis-driven cleaning entry points.

## Contributing

Contributions are welcome — see [`CONTRIBUTING.md`](CONTRIBUTING.md) for setup, conventions, and the pull-request checklist. Bug reports with exact reproduction steps are the most useful contribution of all; media-loss reports are triaged first.

## Security

See [`SECURITY.md`](SECURITY.md). Please report vulnerabilities privately via GitHub's vulnerability reporting rather than public issues.

## License

Released under the [MIT License](LICENSE).

## Acknowledgments

SwipeWipe is built with [Kotlin](https://kotlinlang.org), [Jetpack Compose](https://developer.android.com/compose), [Room](https://developer.android.com/training/data-storage/room), [Paging 3](https://developer.android.com/topic/libraries/architecture/paging/v3-overview), [DataStore](https://developer.android.com/topic/libraries/architecture/datastore), [WorkManager](https://developer.android.com/topic/libraries/architecture/workmanager), [Media3](https://developer.android.com/media/media3), and [Coil](https://coil-kt.github.io/coil/) — thanks to the Android and open-source communities behind all of them.
