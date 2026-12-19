# Phase 6 — Adaptive Media Engine Routing, Settings & Controlled Fallback (implementation snapshot)

Status: **implemented in code on branch `phase-6/adaptive-engine-routing` (not validated/accepted)**.

This phase adds settings-driven engine preference resolution, capability/availability-aware routing, bounded controlled fallback inside `MediaJobManager`, local engine-health tracking, and phone/TV settings/diagnostics surfaces. It does not make Rust Native the default, does not remove the experimental gate, and does not claim device/performance validation.

## Delivered scope

- Global engine preference and per-operation overrides (`inherit`/`auto`/`android`/`rust`) persisted in `watermelon_prefs`.
- Authoritative preference resolver (job explicit preference > operation override > global preference > default AUTO).
- Centralized Rust experimental availability/gate reporting; gate remains owner-controlled and default off.
- Capability-aware deterministic selector preferring compatible Android System in AUTO for stability; Rust AUTO only when Android is not compatible and Rust is experimentally authorized/eligible.
- Controlled one-alternate fallback in `MediaJobManager` for eligible failures only; cancellation/permission/storage/source-corrupt/invalid/publish/unknown failures are terminal.
- Local JSON-backed engine health store with bounded records, recovery window, manual reset, and version invalidation.
- Job provenance/attempt summaries persisted in job history.
- Phone Compose settings section and Android TV settings parity.
- Jobs screen shows requested/effective engine, path, attempts, fallback and expandable details.
- Docs updated to reflect actual implementation and remaining validation.

## Not delivered / not claimed

- No device/runtime validation, benchmarks, instrumentation, or formal acceptance.
- No new automated tests added for Phase 6.
- Native runtime compatibility is still constrained by existing Phase 5/Phase 4 experimental boundaries.
- Native compression still requires downscaling-avoidant constraints and is not claimed supported where scaling is required.
