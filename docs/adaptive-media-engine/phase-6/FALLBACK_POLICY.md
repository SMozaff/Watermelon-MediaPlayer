# Fallback Policy (Phase 6)

Fallback is controlled by `MediaJobManager`, not by engines. Default is **disabled** (`mt_engine_auto_fallback=false`).

## Limits

- Max 1 primary attempt + 1 alternate-engine attempt.
- One active attempt at a time. One terminal outcome. One published output.

## Eligible failures (when fallback enabled)

- `CODEC_UNAVAILABLE`, `CODEC_INIT_FAILED`
- Backend availability / engine unavailable
- Engine-specific format/transform/encoder/muxer/unsupported-audio failures classified as recoverable by manager policy

## Never fallback

- `CANCELLED`
- `PERMISSION_DENIED`
- `STORAGE_FULL`
- `SOURCE_CORRUPT`
- `INVALID_REQUEST`
- `OUTPUT_PUBLISH_FAILED`
- `UNKNOWN` / ambiguous failures

## Fallback sequence

1. Confirm job still active (cancellation wins).
2. Confirm fallback authorized by policy and eligibility.
3. Release/finish failed attempt; record attempt summary.
4. Remove previous incomplete staging output.
5. Re-evaluate alternate engine compatibility.
6. Allocate fresh unique staging destination.
7. Execute with original immutable operation parameters.
8. Validate output via existing manager checks.
9. Publish at most one final output.
10. Record fallback reason and attempt summaries.
