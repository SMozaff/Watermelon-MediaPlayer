# Phase 1 — Shared Media Engine Foundation

**Status:** implementation and documentation complete; verification is the exact-head CI run recorded in the PR. Phase 0 hardware/benchmark evidence remains outstanding (see the owner exception below).

**Branch:** `phase-1/shared-media-engine-foundation`
**Scope:** PR-01 of the [Adaptive Media Engine plan](../../ADAPTIVE_MEDIA_ENGINE_PLAN.md) — contracts, Android adapter, registry, deterministic selector, job-manager integration, provenance persistence and tests.

## What exists after this phase

```text
Compose UI / app composition root
            |
     MediaJobManager            (single job lifecycle, staging, validation, publication)
            |
    MediaEngineSelector         (deterministic routing, structured reasons)
            |
   MediaEngineRegistry          (immutable, identity-keyed)
            |
      MediaEngine               (backend-independent seam)
        /        \
AndroidMediaEngine   TestMediaEngine (test source set only)
AudioExtractor/LAME
VideoTrimmer (Media3)
VideoCompressor (Media3)
```

Phase 1 ships **one production engine**: `AndroidMediaEngine`, which wraps the verified Phase 0 implementations without changing their algorithms, defaults or output semantics. `RUST_NATIVE` is a reserved identity: it has no production implementation, no UI, and cannot be selected by `AUTO`.

## Documents

| Document | Contents |
| --- | --- |
| [ENGINE_CONTRACT.md](ENGINE_CONTRACT.md) | `MediaEngine`, request/result/event types, capabilities, failure taxonomy, cancellation rules |
| [SELECTION_POLICY.md](SELECTION_POLICY.md) | Registry semantics and the exact Phase 1 routing matrix |
| [JOB_MANAGER_INTEGRATION.md](JOB_MANAGER_INTEGRATION.md) | Lifecycle ownership, publication, validation and the preserved Phase 0 invariants |
| [PERSISTENCE_AND_MIGRATION.md](PERSISTENCE_AND_MIGRATION.md) | Engine provenance in job history, tolerant decoding, compatibility rules |
| [TEST_MATRIX.md](TEST_MATRIX.md) | Every Phase 1 test, its layer, and what it proves |
| [PHASE_1_ACCEPTANCE.md](PHASE_1_ACCEPTANCE.md) | Acceptance gate, owner exception and the deferred-evidence register |

## Owner exception (recorded)

`docs/adaptive-media-engine/phase-0/PHASE_0_ACCEPTANCE.md` still reads **PHASE 1 BLOCKED** because final-head Android CI, emulator benchmark evidence and physical-device acceptance are not all satisfied. Phase 1 was executed under an explicit owner decision on 2026-12-16 that unblocks **contract-level implementation work** while keeping Phase 0 evidence open.

Consequences:

- Phase 0 tests, measurements and hardware acceptance are **not** marked passed anywhere in this phase.
- Every deferred Phase 0 item is carried into the [acceptance register](PHASE_1_ACCEPTANCE.md#deferred-evidence-register-from-phase-0).
- Phase 1 cannot be cited as device-performance, correctness-on-hardware or release evidence. It proves the seam, the routing policy, the lifecycle invariants and persistence compatibility only.

## Explicitly out of scope

- Rust MP3/trim/compression, FFmpeg, or any native playback.
- Registering `RUST_NATIVE` in production.
- User-facing dual-engine settings, per-operation preferences or adaptive routing.
- Cross-engine retry, health scoring, thermal policy or billing changes.
- Any change to the existing D-7/D-8 Rust-only subtitle/synchronization cutover.

## Backward compatibility commitments

- minSdk 24 and every currently shipped ABI remain unchanged (no native code added or removed).
- Job identifiers, output names, notification/service behavior and MediaStore destinations are unchanged.
- Historical job history and settings documents keep loading; unknown future engine identifiers do not crash decoding.
- `MediaJobManager` keeps exactly one terminal state per job, publication ownership and original-source safety.
