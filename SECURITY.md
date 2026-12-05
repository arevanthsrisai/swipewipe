# Security Policy

## Supported versions

| Version | Supported |
|---------|-----------|
| 1.0.x   | Yes       |
| < 1.0   | No        |

## Reporting a vulnerability

Please report security issues through **GitHub's private vulnerability reporting**
(Repository → *Security* → *Report a vulnerability*) rather than a public issue.

Include:

- The affected version (commit SHA if building from source).
- A device/OS version and the steps to reproduce.
- What you believe an attacker could achieve.

You can expect an initial response within **7 days**. If the report is accepted,
a fix will be released as soon as practical and credited on request.

## Scope

SwipeWipe is a **local-only** application:

- The manifest declares **no Internet permission**. The app cannot open network
  sockets, so exfiltration-style attacks are out of scope by construction.
- No accounts, analytics, ads, or remote services exist. There is no server-side
  attack surface.

The areas that **are** in scope:

- **Media safety.** Bugs that could cause permanent data loss: recycle-bin
  verification (streamed SHA-256 + size + fsync + re-hash), restore/purge state
  transitions, interrupted-operation recovery, and interactions with Android's
  MediaStore consent flow.
- **Permissions.** Any access the app requests beyond what its documented
  features require.
- **Local data handling.** Room databases, DataStore preferences, and app-internal
  bin storage (e.g., path traversal in restore targets — see
  `docs/MEDIA_SAFETY.md`).
- **Exported components.** Any activity, service, or receiver reachable by other
  apps beyond what the platform's consent dialogs require.

## Non-scope

- The build toolchain, Gradle plugins, or third-party library vulnerabilities
  should be reported through Dependabot flags or a regular issue unless they
  affect the shipped APK's behavior.
- Devices with unlocked bootloaders, rooted builds, or modified ROMs are outside
  the supported environment.

## Design safeguards worth knowing before you test

- Every deletion first creates a **verified, recoverable copy** in the app's
  internal bin before touching MediaStore.
- SwipeWipe never removes media it did not create without Android's interactive
  approval, and never on a background schedule.
- `allowBackup="false"` is deliberate: bin contents are excluded from platform
  backup so restore targets never silently appear on other devices.
