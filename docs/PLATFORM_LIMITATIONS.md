# Platform limitations

These are real Android platform constraints and how SwipeWipe behaves because of them. They are stated as behavior guarantees, not marketing. Anything marked *needs validation* has not been confirmed on physical hardware yet (see the verification status in the README).

## API 29 deletion consent semantics

- A swipe-left does **not** request deletion approval. It creates and verifies an internal recoverable copy, then the review advances. For media SwipeWipe did not create, the original remains in the system gallery until permanent bin deletion.
- On **Android 10 (API 29)**, an app cannot silently delete media it does not own. Permanent deletion of user-owned media raises a `RecoverableSecurityException`, and SwipeWipe surfaces Android's per-item approval dialog. There is no batch grant on this level, so clearing many pending non-app-owned items can involve one dialog per item.
- On **Android 11 (API 30) and newer**, SwipeWipe uses `MediaStore.createDeleteRequest` at permanent-deletion time, letting Android show one system approval for all pending originals in the selected bin batch.
- **Approval is not treated as proof.** After the user approves, SwipeWipe re-attempts removal and re-queries MediaStore to confirm each item is actually gone. An indeterminate state (permission/provider errors) never advances the trash state machine — both the original and the verified backup are preserved and the item stays pending. Denial retains the recoverable copy and does not purge it.
- The same consent semantics apply to favorite toggles, renames, and direct deletions of media owned by other apps.
- The same consent semantics apply to favorite toggles, renames, and direct deletions of media owned by other apps.

## Root-level restore fallback

Android's `MediaStore.Images` / `MediaStore.Video` providers cannot insert a new row with a root (empty) `RELATIVE_PATH` — media rows must live inside a top-level collection directory. When SwipeWipe restores an item that was originally stored at the storage root (or with an otherwise blank root path), it therefore falls back to the platform default folder for that type:

- photos → `Pictures/`
- videos → `Movies/`

In that case the restore succeeds and the backup is verified as usual, but the item does not return to its exact original location; the restore result reports `restoredToOriginalLocation = false` so the UI can say so honestly. Items restored from any normal subfolder return to that same relative path. A dedicated Android 14 instrumented test covers this root-path fallback and idempotent restore/finalization.

## Selected-photo access (Android 14+)

On Android 14 (API 34)+, users can grant `READ_MEDIA_VISUAL_USER_SELECTED` instead of full library access. Consequences:

- SwipeWipe only sees — and can only clean — the photos the user selected in the system picker. Everything else is invisible to the app, not merely locked.
- A "Limited access · add photos" banner lets the user extend the selection at any time; access state is re-checked whenever the app resumes, so changes made in system settings (including revocation) are reflected immediately.
- Revoking or narrowing access mid-session can make queued items disappear from the index. Review and trash flows treat a vanished source as a safe stop, never as proof of deletion.
- Sync scope, album lists, and storage numbers all reflect only the granted scope. There is no mechanism in the platform for SwipeWipe to enumerate unselected media.

## Rename, copy, and move require consent too

Deletion is not the only consented operation. On API 29+, modifying or relocating media the app does not own (rename, `IS_FAVORITE` writes, copy-then-move into new folders is insert-only and allowed, but the move's source deletion is consented) can raise `RecoverableSecurityException` per operation. SwipeWipe never attempts to bypass this; it launches the system approval and retries on success. Practical effect: renaming or un-favoriting many other apps' files can involve repeated dialogs, and moving an item still requires separate approval for removing the source after the verified copy exists.

## The app-managed recycle bin is lost on uninstall (and on "clear data")

Bin backups are ordinary files inside the app's internal storage (`filesDir/recoverable-media/`) described by rows in the app's Room database. This means:

- **Uninstalling SwipeWipe, or using Android's "Clear storage / Clear data" for the app, permanently destroys every recoverable copy and its metadata.** Items already deleted from the gallery cannot be recovered afterwards.
- `android:allowBackup="false"` is deliberate: bin backups are intentionally excluded from platform auto-backup so deleted media does not silently reappear in cloud backups or on new devices. There is no cloud component to the bin.
- Restores and purges can only happen while the app and its data exist. The periodic "expiring soon" notification exists partly so users are not surprised by automatic expiration.

## Duplicate storage costs while items are in the bin

Until an item is restored or permanently purged, its bytes exist twice: the verified backup in internal storage plus the original. For non-app-owned media, the original intentionally remains in the system gallery until Android approves permanent bin deletion. Peak disk usage per item is therefore up to ~2× its size, and the app additionally reserves 32 MiB of free space before any copy. Staging a deletion fails cleanly with "Not enough free storage" when the reserve cannot be met. The storage screen accounts for this honestly: bin contents are shown as *marked for recovery*, and only confirmed purges count as *actually reclaimed*.

## WorkManager timing is approximate

Automatic expiration and notifications run in a periodic `RecycleBinWorker` (every ~12 hours with a 1-hour flex window, battery-not-low constraint). Android may defer work indefinitely under Doze, app standby, or battery saver, and OEMs may further delay background work. Consequences:

- Purges may happen **later** than the expiration timestamp — never earlier. App-owned expired items are purged automatically; non-app-owned expired items remain safely pending because Android requires an interactive approval and background workers cannot show one.
- Expiry notifications (posted for items expiring within 36 hours) may arrive late or be skipped if the worker is deferred.
- If automatic deletion is disabled, expiration never runs, regardless of worker timing — disabled stays disabled.
- Correctness does not depend on the worker: interrupted-operation reconciliation also runs at every app start and after consent callbacks, catching up on anything the worker missed (including reboots).

## EXIF and location constraints

- The manifest declares `ACCESS_MEDIA_LOCATION`, but SwipeWipe currently **does not persist or display GPS coordinates**: latitude/longitude columns in the local index are always null, and location metadata is not shown in the viewer.
- Capture time (`DATE_TAKEN`) is preserved when copying or restoring items when MediaStore reports it; `DATE_MODIFIED`/`DATE_ADDED` come from MediaStore and follow its rules.
- EXIF edits are not supported: rename/favorite/copy/move never rewrite image metadata, and restored items are re-inserted from the verified bytes, so their original EXIF is preserved exactly as backed up.
- Location-tagged files may be readable only with the location permission granted; without it, MediaStore returns stripped data. This does not affect delete/restore correctness, only any future location features.

## Restore name conflicts

Restores never overwrite existing media. If a file with the original name already exists in the destination folder, SwipeWipe picks the next free name using `"(restored)"` / `"(restored N)"` suffixes (bounded search). Practical effects:

- A restored item may appear in the gallery under `IMG_0001 (restored).jpg` rather than its original name.
- `restoredToOriginalLocation` in the restore result is computed from the *actual final* name and path, so the UI can state precisely where the item landed.
- The restore also preserves the original item's capture time, but the current restore path does not re-apply the favorite flag from the source row; favorite state of restored items may need to be re-set manually.

## Physical device validation needed

All verified evidence to date (39 host unit tests, lint, debug builds, the instrumented MediaStore file-operation suite, the 50,000-row performance benchmark, and one manual UI end-to-end run) was produced on **emulators and JVM test environments** — no physical-device matrix has been run. Behaviors that still need physical validation include:

- OEM-specific MediaStore/gallery variations (Samsung, Xiaomi, Huawei cloud-backed galleries, etc.).
- Removable/secondary storage volumes (`MediaStore` volume names beyond `external_primary`) and their disappearance mid-operation.
- Real large libraries (tens of thousands of items, multi-GB videos) for copy/restore timing and storage pressure.
- Cloud-restore and MTP/USB interactions while SwipeWipe holds pending trash transactions.
- Consent dialog behavior across vendor UI skins (the dialogs themselves are system-provided).
- Full light/dark/AMOLED rendering, font scaling, and gesture behavior across real screen sizes.

Until that matrix is executed, treat physical-device behavior as expected-but-unverified. The intended checklist is maintained in [`TESTING.md`](TESTING.md).
