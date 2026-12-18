# Device Capabilities (Phase 6)

`DeviceCapabilityService` provides lightweight local capability intelligence:

- Platform/runtime snapshot: API level, ABIs, TV/phone (`leanback`), available memory, low-RAM, thermal status (API 29+).
- Codec inventory: encoder/decoder MIME presence, hardware-accelerated/software-only flags when platform exposes them (API 29+), audio channel/rate hints.
- Native engine availability: gate state, library/ABI probe result, supported operations.
- Engine health snapshot: bounded local degraded/failure records.

## Constraints

- No full input decode.
- No startup trial encoders.
- No automatic benchmarks.
- No network telemetry.
- Codec advertisement is not treated as proof of successful processing; unsupported/unknown is explicit.

## Capability report

Settings shows a local report with device runtime, policy, engine availability, selected codec capability lines, and engine health records. Sensitive file paths/URIs/credentials are not included.
