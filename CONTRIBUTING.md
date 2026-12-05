# Contributing to SwipeWipe

Thank you for considering a contribution. This document covers setup, workflow,
and the standards a pull request is expected to meet.

## Development setup

| Requirement | Version |
|---|---|
| JDK | 17 |
| Android SDK | Platform API 36 (compileSdk/targetSdk) |
| Device/emulator | API 29+ for instrumented tests |
| IDE | Android Studio (latest stable) recommended |

1. Fork and clone the repository.
2. Create `local.properties` with `sdk.dir=<path to your SDK>` (Android Studio
   does this automatically; this file is git-ignored).
3. Let the Gradle wrapper (8.x) pull dependencies — no global Gradle install needed.

```bash
./gradlew assembleDebug          # build
./gradlew testDebugUnitTest      # host-side unit tests
./gradlew lintDebug              # Android Lint (abortOnError is on)
./gradlew connectedDebugAndroidTest  # instrumented tests (device/emulator attached)
```

See [`docs/BUILD.md`](docs/BUILD.md) for detailed build documentation.

## How to contribute

1. **Open or find an issue** first — especially for behavior changes. Use the
   bug report or feature request templates.
2. **Fork & branch** from `main`: `feat/swipe-haptics`, `fix/restore-conflict`,
   `docs/media-safety`, etc.
3. **Make the change** with tests. Bug fixes need a regression test; new
   behavior needs unit coverage. Touching trash/restore/purge logic should
   extend the instrumented MediaStore tests where practical.
4. **Verify locally**: `testDebugUnitTest` and `lintDebug` must pass. CI runs
   both on every PR.
5. **Open a pull request** with a clear description, screenshots/GIFs for UI
   changes, and a note on how you verified media-safety implications (if any).

## Project conventions

### Code

- **Kotlin** following the [official coding conventions](https://kotlinlang.org/docs/coding-conventions.html).
- **Layering** (see [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md)):
  `feature/` (Compose UI + ViewModels) → `domain/repository/` (interfaces) →
  `data/` (MediaStore, Room, trash). Features must not call MediaStore or Room
  directly — go through a repository interface.
- **Compose** for all UI; no new XML layouts. ViewModels expose state via
  `StateFlow`; one-way data flow with sealed UI events.
- **Destructive work** goes through `data/trash/` (`AppTrashRepository`).
  Never call MediaStore delete directly from a feature, and never schedule an
  unattended delete of media SwipeWipe does not own — platform consent is
  interactive by design.
- Keep `docs/` synchronized when behavior changes — especially
  `docs/MEDIA_SAFETY.md` and `docs/PLATFORM_LIMITATIONS.md`.

### Commits

Use [Conventional Commits](https://www.conventionalcommits.org/en/v1.0.0/):

```
feat(clean): add largest-first ordering to session config
fix(trash): reconcile interrupted restores after consent callback
docs: document root-path restore fallback
test(media): cover rename extension preservation
chore: bump paging to 3.3.x
```

### Versioning

Releases follow [SemVer](https://semver.org). Every user-facing change adds a
`CHANGELOG.md` entry under **Unreleased**; maintainers cut `vX.Y.Z` tags, which
trigger the release workflow (build + checksums + GitHub Release).

## Issue triage notes

- **Bug reports about data loss** are triaged first. Please include exact steps,
  device/OS, and whether the item was app-created or imported.
- Feature requests aligned with the product principles in
  [`PRODUCT.md`](PRODUCT.md) (local-first, no accounts, user decides every
  destructive action) are most likely to be accepted.

## Licensing

By contributing, you agree that your contributions are licensed under the
[MIT License](LICENSE) that covers the project.
