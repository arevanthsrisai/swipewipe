# Roadmap

This is a statement of direction, not a promise of dates. Items are grouped by
theme; nothing here is claimed as done until it appears in the
[CHANGELOG](../CHANGELOG.md).

## Near term

- **Physical-device validation matrix** — OEM MediaStore variations, removable
  storage volumes, very large real libraries, consent dialogs across vendor
  skins. The checklist lives in [`TESTING.md`](TESTING.md); until it is run,
  physical-device behavior should be treated as expected-but-unverified.
- **Analysis-driven cleaning entry points** — start a review session from a
  duplicate group or a smart category (the analysis exists; the one-tap wiring
  is the missing piece).
- **Localized strings** — the UI is currently English-only; extracting and
  community-translating `strings.xml` is planned.

## Mid term

- **Restore destination choice** — optionally restore to a picked folder instead
  of the original relative path (currently fixed by design).
- **Scheduled cleaning nudges** — build on the existing cleanup-reminder
  setting with streak-free, privacy-respecting local notifications.
- **Session templates** — save and re-run named configurations (e.g. "old
  screenshots, largest first").
- **Tablet / foldable polish** — two-pane layouts on expanded widths (the
  navigation rail exists; content panes are next).
- **Accessibility pass** — full TalkBack auditing of the swipe flow and
  alternative interaction paths, per the commitments in [`PRODUCT.md`](../PRODUCT.md).

## Exploratory (may change shape or not happen)

- **Perceptual-duplicate review UI** — side-by-side cluster cards with
  recommended keeps surfaced from the analysis engine.
- **Exportable cleaning history** — user-initiated CSV/JSON export of session
  summaries (still no network: via the system share sheet or SAF).
- **Foss build variant** — strip anything non-essential for a fully FOSS
  distribution channel.
- **Per-album automation rules** — e.g. auto-queue screenshots older than N
  days *as a suggestion*, never as automatic deletion.

## Explicitly out of scope

- Cloud sync, accounts, analytics, or any network feature — the no-Internet
  architecture is the product.
- Automatic deletion of media the user did not decide on.
- Location metadata display or editing.
