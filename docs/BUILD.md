# Building SwipeWipe

Instructions for building, testing, and releasing the app from source.

## Prerequisites

| Requirement | Version | Notes |
|---|---|---|
| JDK | **17** | The build uses a Java 17 toolchain. Newer JDKs may work for running Gradle but 17 is what CI and the verified builds use. |
| Android SDK | Platform **API 36** | Install via Android Studio → SDK Manager (SDK Platform 36 + Build-Tools). |
| Gradle | — | Use the wrapper (`./gradlew` / `gradlew.bat`); it downloads Gradle 9.x automatically. |
| Device/emulator | API 29+ | Only needed for instrumented tests and manual use. |

The Gradle wrapper pulls all dependencies from Google Maven and Maven Central on
first run; no other services are needed. A fresh clone builds with no
machine-specific configuration beyond `local.properties`.

## First build

```bash
git clone https://github.com/revanth/swipewipe.git
cd swipewipe
./gradlew assembleDebug
```

`local.properties` (git-ignored) must point at your SDK — Android Studio creates
it automatically:

```properties
sdk.dir=/path/to/android-sdk
```

**Output:** `app/build/outputs/apk/debug/app-debug.apk` (application ID
`com.swipewipe.debug`, version `1.0.0-debug`, so it installs alongside a
release build).

## Build variants

| Task | What it produces |
|---|---|
| `assembleDebug` | Installable debug APK signed with the debug key. |
| `assembleRelease` | Minified (R8) + resource-shrunk release APK. **Unsigned** unless a signing config is provided (below). |
| `testDebugUnitTest` | 39 host-side unit tests (JUnit 4 + Robolectric). |
| `lintDebug` | Android Lint; `abortOnError` is enabled, so lint failures break the build. |
| `connectedDebugAndroidTest` | Instrumented tests on a connected device/emulator (creates real MediaStore files and cleans up after itself). |
| `connectedDebugAndroidTest` (`LargeLibraryPerformanceTest`) | 50,000-row Room/Paging benchmark; same task, filtered by class if needed. |

## Release signing

Release signing credentials are **never committed**. To produce a signed
release locally, add the keystore outside the repository (or git-ignored) and
wire it via `~/.gradle/gradle.properties` or environment variables:

```properties
SWIPEWIPE_UPLOAD_STORE_FILE=/absolute/path/to/upload-keystore.jks
SWIPEWIPE_UPLOAD_STORE_PASSWORD=***
SWIPEWIPE_UPLOAD_KEY_ALIAS=upload
SWIPEWIPE_UPLOAD_KEY_PASSWORD=***
```

Without those properties `assembleRelease` yields
`app-release-unsigned.apk`, which must be signed (`apksigner`) before
installation. CI treats the same way; see `.github/workflows/release.yml`.

## Releasing

1. Update `CHANGELOG.md` (move **Unreleased** into the new version) and the
   `versionName`/`versionCode` in `app/build.gradle.kts`.
2. Tag and push:

   ```bash
   git tag vX.Y.Z && git push origin vX.Y.Z
   ```

3. The `release.yml` GitHub Actions workflow builds the debug and release APKs,
   computes SHA-256 checksums, and publishes a GitHub Release with the
   artifacts. Signing secrets, if configured, come from repository secrets —
   never from files in the tree.

## Common issues

- **`SDK location not found`** — create `local.properties` with `sdk.dir`.
- **`Unsupported class file major version`** — you are running Gradle with a JDK
  other than 17; point `JAVA_HOME` at a JDK 17 install.
- **Lint failures** — `lintDebug` is fatal by design (`abortOnError = true`);
  fix the issue or, for false positives, add a targeted `lint.xml` exclusion
  with a comment explaining why.
- **Emulator API level** — instrumented tests need API 29+; the verified runs
  used an Android 14 (API 34) emulator.
- **Windows paths** — pass native tools forward-slash paths
  (`C:/Users/...`); MSYS-style `/c/Users/...` paths are not translated for
  native Windows programs.
