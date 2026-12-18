# Phase 5 — Native Compression Preparation

Phase 5 native compression is not implemented. The owner has authorized implementation to proceed while prior validation remains deferred; this is not phase acceptance or release approval.

## Starting point

The merged Rust engine exposes experimental MP3 extraction and MP4 stream-copy trimming behind an internal gate that defaults off. `COMPRESS` remains unsupported by that engine. The existing Android/Media3 compressor remains the production default. Continue using the Phase 1 engine contract, shared job manager, private staging and output store; retain the existing subtitle/synchronization runtime.

## Implementation scope

- Probe actual decoder/encoder capabilities per codec, profile, dimensions and requested operation, and report meaningful unsupported reasons.
- Implement an Android NDK MediaCodec hardware path where supported; select an explicitly configured bounded software path only where available and distribution-compatible.
- Honor existing preset and target-size semantics, avoid unintentional upscaling, preserve orientation and audio/video synchronization, and validate actual output before publication.
- Provide bounded memory, progress, cancellation, structured errors, descriptor ownership and cleanup across the Rust–Android boundary. Keep native code from publishing or modifying the source.
- Keep native compression experimental and default off. Preserve Android behavior and existing fallback rules; do not silently retry or claim a hardware path without evidence.
- Preserve supported ABIs and minSdk. Pin dependencies, record build provenance and notices; licensing approval and distribution decisions remain open.

## Prior phase limitations and evidence

Phase 4 rejects recognized edit lists, nonidentity display matrices and selected tracks with unequal starting timestamps because the current writer cannot preserve these semantics. This is a conservative implementation restriction, not validation of trimming. Unknown metadata boxes may still be skipped. Phase 0 benchmarks and physical devices, Phase 2 bridge/device evidence, and Phase 3–4 correctness and legal checks remain outstanding. Automated checks and device work are intentionally deferred by the owner to a separate step.

Do not mark Phase 5 accepted or production-ready without exact-candidate build, correctness, device, performance and licensing evidence.
