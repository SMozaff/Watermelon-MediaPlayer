# Media tools runtime reliability audit

Base: 174966ede36d9cc72eda95feb87235a1ecef1c7b

## Confirmed defects corrected
- Media3 Transformer progress polling ran before start and treated NOT_STARTED as terminal; it now waits.
- Synchronous Transformer.start() failures could propagate into UI and leave a Running job; both Trim and Compress now turn the exception into a failed, cleaned-up job.
- AudioExtractor returned from its decoding loop when cancelled, which allowed the caller to consider it successfully finished. Cancellation now throws CancellationException.
- AudioExtractor assumed decoder output was signed PCM16. It now rejects unsupported PCM encodings rather than silently exporting a corrupted MP3.
- MP3 only supports mono/stereo in the current interleaved frame conversion. Unsupported source layouts are rejected.
- Target-size compression divided by a zero-valued duration; missing or nonpositive duration now takes the fallback plan and retains target bytes for result verification.
- Empty staging files and MediaStore pending-finalization failures can no longer be reported as successfully published outputs.

## Important remaining validation
No Android device execution was performed. build-judge/CodeQL and actual emulator tests for AAC stereo/mono MP3, H.264 trim keyframe boundaries, H.264/AAC compression presets and target sizes are required. Premium billing is not implemented: existing gating is deliberately disabled in UI; no entitlement or purchases were added.

## Potential follow-up
Stream publication/cancellation race, multichannel audio downmix, unsupported formats, MediaStore permission variations, and actual target-size quality require device testing and further design, not speculative guarantees.

## Future work: adaptive dual-engine roadmap

See [Adaptive Media Engine development plan](ADAPTIVE_MEDIA_ENGINE_PLAN.md) for a **proposed**, stage-gated second Rust processing backend alongside the current Android Media3/Java MP3 implementation. This audit describes fixed code paths and outstanding runtime validation only; it is not evidence that a Rust MP3, trimming or compression engine has been implemented or exercised on physical devices.
