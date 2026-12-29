# Release and validation

**Distribution HOLD — audited 2026-12-29.** No publication or production cutover authorized.

Source baseline: [c368d0e](https://github.com/SMozaff/Watermelon-MediaPlayer/commit/c368d0e4f7db2e0ae4b862bca484affe5990e029) (main, 2026-12-20). Version 1.0.4 / versionCode 6, minSdk 24, targetSdk 35, compileSdk 37, JDK 17 (app build configuration). This is an audited source revision, not an accepted signed candidate.

## Verified CI at that exact revision

| Gate | Result |
|---|---|
| [build-judge 50618617959](https://github.com/SMozaff/Watermelon-MediaPlayer/actions/runs/50618617959) | Completed / success |
| [CodeQL 50618618080](https://github.com/SMozaff/Watermelon-MediaPlayer/actions/runs/50618618080) | Completed / success |

The later source revision supersedes the older 6975839 snapshot and prior red d3bcdaf build. No claim is made that every path-filtered native, dependency or benchmark workflow ran on this head. CodeQL success is not proof of no vulnerabilities; CI success is not physical-device acceptance. See [Validation](../VALIDATION.md) for phase gates. Earlier unsigned candidate [48049501347](https://github.com/SMozaff/Watermelon-MediaPlayer/actions/runs/48049501347) at 9844bf2 had signed job skipped; not the current release candidate.

## Release authorization

1. Close or explicitly disposition [audit risks](../AUDIT.md) and [validation gates](../VALIDATION.md); complete native/ABI/16KB, physical phone/TV, RTL/accessibility, privacy, lifecycle/cancellation/storage and source/output correctness.
2. Review [dependency controls](../DEPENDENCIES.md), [Java-LAME provenance](java-lame-provenance.md), [third-party notices](../../THIRD_PARTY_NOTICES.md) and asset/licensing records. Obtain explicit LGPL compliance review for Java-LAME and Shine; gated code still packages dependencies.
3. Select immutable candidate SHA/tag; run all applicable exact-candidate Android/native/security/dependency tests and capture artifacts, checksums and signing certificate.
4. Use the protected signing process in the [security and release runbook](../security-release-runbook.md); sign both player and diagnostics companion with the same certificate; verify installation/upgrade and companion recovery on real hardware. Debug or unsigned artifacts are not production release evidence.
5. Record reviewer, exact artifact, approval or Hold in [candidate record](release-candidate-record.md). Publishing is separate and requires explicit owner authorization.
