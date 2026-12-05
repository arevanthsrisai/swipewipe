# Product

<!-- impeccable:product-schema 1 -->

## Platform

android

## Stack

Native Android with Kotlin and Jetpack Compose, confirmed by the user's brief. Use MediaStore, Room, DataStore, WorkManager, Media3, Coil, coroutines and Flow. Minimum supported Android version is 10 (API 29), with API-dependent behavior for modern media permissions and system trash/deletion consent.

## Users

Privacy-conscious Android users with large personal photo and video libraries who want one local application for everyday browsing and deliberate cleanup. They may review thousands of items in short or interrupted sessions and need protection against accidental or unrecoverable loss.

## Product Purpose

SwipeWipe is a primary gallery replacement that combines complete local media organization with fast, satisfying swipe-based review. Success means users can browse and manage their real device media, make review decisions quickly, recover mistakes, and understand exactly which storage is only marked for recovery versus actually reclaimed.

## Positioning

A full native gallery whose signature cleaning workflow turns review into a persistent, resumable card-based ritual. Unlike a one-shot cleaner, it preserves gallery context and review history; unlike an immediate-delete swipe tool, every deletion enters a recoverable, expiration-aware recycle bin first.

## Operating Context

Local-first and offline-capable on Android 10+. Handles scoped storage, partial/revoked media access, MediaStore changes, process death, device reboot, missing files, external-storage changes, interrupted file operations, restoration conflicts, and operating-system deletion/trash confirmation flows. All media analysis runs on-device.

## Capabilities and Constraints

Confirmed scope includes gallery timeline and albums; viewer and video playback; search, filtering, sorting, selection and media operations; swipe keep/delete/favorite/skip/undo; persistent review sessions and summaries; app-managed recoverable recycle bin and retention; configurable background expiration; local duplicate/similarity/quality analysis; storage analytics; five primary destinations; extensive preferences and optional biometric protection.

Never permanently delete immediately after a swipe. Secure and verify a recoverable copy before removing an original in the app-managed flow. Never delete solely from an AI recommendation. Distinguish estimated and actual reclaimed storage. Request only required permissions, upload no media, require no account, show no ads, and add no unnecessary tracking.

Platform capabilities vary by Android version, media ownership, granted access and storage volume. System consent and native trash limitations must be surfaced honestly rather than bypassed.

## Brand Commitments

Name: SwipeWipe. Premium, modern and visually distinctive without generic templates, excessive cards or unnecessary gradients. Edge-to-edge immersive media, light/dark/AMOLED/system themes, dynamic accents, bold clean typography, refined spacing, spring motion, haptics, contextual sheets and intuitive Material navigation. Apple Photos, Google Photos, Samsung Gallery and Tinder are functional references only, not visual identities to copy.

## Evidence on Hand

The detailed user brief is the product specification. The project began empty; there are no existing brand assets, screenshots, customer claims, benchmarks or device-media fixtures to preserve or fabricate.

## Product Principles

1. Browsing and cleaning are one coherent gallery experience.
2. Recoverability and truthful operation states take precedence over apparent speed.
3. The user makes every destructive decision; analysis only recommends.
4. Large libraries must remain responsive through incremental, background and lazy work.
5. Privacy is architectural: media and analysis stay on the device.

## Accessibility & Inclusion

Provide equivalent buttons for every swipe action, 48 dp minimum touch targets, screen-reader labels, keyboard/system Back support, reduced-motion-aware behavior, legible dynamic type, sufficient contrast, non-color-only swipe state indicators and optional haptics rather than haptic-only feedback.
