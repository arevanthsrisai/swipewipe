# Privacy

SwipeWipe is **local-first by architecture, not by policy**: the app has no
network capability at all.

## No network access

The manifest declares **no Internet permission**. Android cannot grant a
permission that is not declared, so the app is incapable of opening network
connections. Cleartext traffic is additionally disabled
(`usesCleartextTraffic="false"`). There are no accounts, ads, analytics,
crash reporting services, or telemetry of any kind.

## Permissions requested, and why

| Permission | Why |
|---|---|
| `READ_MEDIA_IMAGES` / `READ_MEDIA_VIDEO` | Core function: index and display the gallery so you can review it. |
| `READ_MEDIA_VISUAL_USER_SELECTED` (Android 14+) | Supports partial (selected-photos) access; SwipeWipe then only sees what you selected. |
| `READ_EXTERNAL_STORAGE` (max SDK 32) | Same read role on Android 10–12L. |
| `ACCESS_MEDIA_LOCATION` | Declared because MediaStore may require it to read unstripped media metadata. SwipeWipe **does not persist or display GPS coordinates** — location columns stay null and the viewer shows no location. |
| `POST_NOTIFICATIONS` (Android 13+) | Optional "item expiring soon" and session notifications; only posted when you enable them. |
| `USE_BIOMETRIC` | Only for the optional biometric lock. |

No permission is used for background data collection. There is no
`WRITE_EXTERNAL_STORAGE` request on modern Android: all writes go through
MediaStore's scoped-storage APIs and system consent dialogs.

## Where your data lives

- **Media index, review history, session state, analysis results, and the
  storage ledger** — Room database (`swipewipe.db`) in the app's private
  internal storage.
- **Recycle-bin backups** — app-internal files under
  `filesDir/recoverable-media/`. They are ordinary local files; no other app can
  read them, and they never leave the device.
- **Preferences** — Preferences DataStore locally.

`android:allowBackup="false"` is deliberate: bin backups describe *deleted*
media, and intentionally excluded from platform auto-backup so deleted media
never silently reappears in cloud backups or on a new device.

## Who sees your decisions

Only you. Every destructive action (delete, purge, restore) is either performed
by you in the app or explicitly approved by you in an Android system dialog.
Analysis features only *recommend* — nothing is deleted automatically except
app-owned bin items whose retention **you** configured expires (and only when
automatic deletion is enabled).

## Removing your data

- Restoring or permanently purging bin items removes the backup and its
  metadata.
- Uninstalling the app — or Android's "Clear data" — removes the database,
  preferences, and every recoverable backup. This is the platform's behavior for
  app-internal storage; see [`MEDIA_SAFETY.md`](MEDIA_SAFETY.md) for why this
  trade-off exists and [`PLATFORM_LIMITATIONS.md`](PLATFORM_LIMITATIONS.md) for
  the details.
- The media index is a *mirror* of MediaStore: deleting the app's data never
  touches your actual gallery files.

## Third-party components

The app uses standard open-source Android libraries (Compose, Room, Paging 3,
DataStore, WorkManager, Media3, Coil, kotlinx-coroutines). All run on-device;
none adds network endpoints for user data. Attribution is covered by the
project's [MIT license](../LICENSE) and each library's own license in the
transitive dependency graph.
