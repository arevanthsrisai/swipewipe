# Verification strategy

SwipeWipe treats media safety as a transactional property, not a UI promise. The final verification matrix will record executable tests and device evidence separately.

## Critical host-side tests

- Review ordering, persistent decisions, skip semantics, undo and session accounting.
- Recycle-bin retention timestamps, disabled expiry and day-boundary calculations.
- Interrupted copy, hash/size mismatch, insufficient space and duplicate destination handling.
- Original removal only after verified recoverable copy and durable database state.
- Restore to an available original location; conflict rename and original-path fallback behavior.
- Permanent deletion confirmation and actual-versus-estimated reclaimed storage accounting.
- Exact-hash grouping, perceptual-hash distances and deterministic best-copy recommendation.
- Large-library paging and incremental generation-based synchronization queries.

## Android device checks

- API 29/30 legacy scoped-storage deletion consent and API 30+ system trash/write consent where used.
- API 33+ photo/video permissions, API 34+ selected-photo access and permission revocation.
- Media added, renamed and removed by another application while SwipeWipe is stopped and running.
- Process termination during each recycle-bin transaction state and after database commit.
- Reboot with pending expiration work; disabled automatic deletion must remain disabled.
- Large video copy/restore, full destination volume, missing source and removable-storage disappearance.
- Empty, loading, partial-access, denied-access and 50,000-item synthetic-library performance.
- Phone compact/medium widths, light/dark/AMOLED, font scale 1.3, reduced animations and system Back.

No device check is considered complete from compilation alone. Results and limitations are recorded in the final README and verification report.
