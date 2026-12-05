# Changelog

All notable changes to SwipeWipe are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [1.0.0] - 2026-12-06

First public release.

### Added

- **Gallery** — paged MediaStore timeline (Paging 3) with filters (album, category,
  date range) and sorting (date, name, size, duration, type); albums view with
  per-album counts and sizes, plus per-album *excluded* and *protected* flags.
- **Swipe-based cleaning sessions** — configurable source (all / photos / videos /
  screenshots / large files), album, date range, unreviewed-only, and order
  (chronological, reverse-chronological, seeded random, largest-first); gestures
  (left = delete, right = keep, up = favorite) with button equivalents, adjustable
  sensitivity, haptics, and animation speed.
- **Persistent, resumable sessions** — queue, position, and decisions persist in
  Room; sessions survive process death. The last decision, including a deletion,
  can be undone.
- **App-managed recycle bin** — every deletion stages a byte-verified copy
  (streamed SHA-256 + size + fsync + re-hash) before MediaStore removal; restore
  to the original folder with conflict-safe naming; individual or bulk purge;
  retention policy (1–3650 days) with optional automatic deletion via WorkManager;
  crash/process-death reconciliation at app start, after consent callbacks, and
  by a periodic worker.
- **Deferred Android approval** — swipe-left never prompts during review;
  Android's required original-removal consent is collected once, when permanently
  emptying the bin, grouped across pending items on Android 11+.
- **Media operations** — favorite toggling, validated rename, copy/move between
  MediaStore folders with byte-for-byte verification before any destructive step,
  and direct deletion, all surfacing Android consent dialogs when required.
- **On-device analysis** — exact duplicates (SHA-256), visually similar photos
  (64-bit DCT perceptual hash with Hamming-distance clustering), burst grouping,
  blur/quality scores, and smart categories; results invalidated on source change
  and pruned during sync.
- **Storage accounting** — distinguishes *marked for recovery* (bin contents)
  from *actually reclaimed* (confirmed purges and restores).
- **Settings** — themes (system/light/dark/AMOLED), dynamic color, grid columns
  (2–6), default sort, swipe sensitivity, haptics, animation speed, video
  autoplay/mute, excluded and protected albums, retention, notifications,
  cleanup reminders, and optional biometric lock.
- **Verification** — 39 host-side unit tests, Android Lint clean, six real
  MediaStore instrumented tests on Android 14, and a 50,000-row Room/Paging
  performance benchmark on an Android 14 emulator.

### Platform notes

- Requires Android 10 (API 29)+; compiled against API 36.
- No Internet permission; cleartext traffic disabled; `allowBackup="false"`
  by design (bin contents stay app-internal).
- Known platform constraints are documented in
  [`docs/PLATFORM_LIMITATIONS.md`](docs/PLATFORM_LIMITATIONS.md).

[Unreleased]: https://github.com/revanth/swipewipe/compare/v1.0.0...HEAD
[1.0.0]: https://github.com/revanth/swipewipe/releases/tag/v1.0.0
