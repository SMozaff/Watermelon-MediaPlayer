# Phase 1 — Engine Contract

Source: `media-tools/src/main/kotlin/com/watermelon/mediatools/engine/`

The contract is plain Kotlin. It must never import `androidx.media3.*`, `android.media.*` or any platform type, so the Phase 2 Rust engine can implement the same seam behind a minimal bridge.

## 1. Identity and preference

```kotlin
enum class MediaEngineId(val storageId: String) {
    ANDROID_SYSTEM("android_system"),
    RUST_NATIVE("rust_native"),          // reserved; no production registration in Phase 1
}

enum class MediaEnginePreference(val storageId: String, val preferredEngine: MediaEngineId?) {
    AUTO("auto", null),                  // production default
    ANDROID("android", MediaEngineId.ANDROID_SYSTEM),
    RUST("rust", MediaEngineId.RUST_NATIVE),
}
```

- `storageId`, never the enum ordinal, is what gets persisted.
- `fromStorageId` is tolerant: unknown/blank values decode to `null` (`MediaEngineId`, `EngineSelectionReason`, `MediaProcessingPath`) or fall back to `AUTO` (`MediaEnginePreference`).
- Phase 1 exposes no settings control; `AUTO` is the only value the app currently passes.

## 2. Request

```kotlin
data class MediaWorkSource(
    val uri: String,                    // opaque: content://, file://, plain path
    val displayName: String? = null,
    val sizeBytes: Long? = null,
    val durationMs: Long? = null,       // hints only, never assumption of zero length
)

data class MediaWorkRequest(
    val jobId: String,
    val operation: MediaOperation,                       // EXTRACT_MP3 | TRIM | COMPRESS
    val source: MediaWorkSource,
    val parameters: MediaOperationParameters,
    val stagingDestination: String,                      // allocated by the job manager
    val outputFormat: MediaOutputFormat,                 // MP3 or MP4
)

sealed interface MediaOperationParameters {
    data class ExtractMp3(val bitrateKbps: Int) : MediaOperationParameters
    data class Trim(val startMs: Long, val endMs: Long, val startIsVerifiedKeyframe: Boolean = false)
    sealed interface Compress : MediaOperationParameters {
        data class Preset(val preset: CompressionPreset) : Compress
        data class TargetSize(val targetSizeMb: Int) : Compress
    }
}

enum class CompressionPreset { BEST_QUALITY, BALANCED, SMALL_FILE, SHARE_READY }
```

Design rules:

- Parameters are a sealed hierarchy, not a map. An engine can rely on the subtype; a mismatched pair is rejected by `validate()`.
- `CompressionPreset` moved from `VideoCompressor.Preset` into the contract because the preset values describe product intent, not a backend. The bitrate/resolution numbers are unchanged.
- `AudioExtractor.BitratePreset` stays in the UI layer; the contract carries only `bitrateKbps`.
- `stagingDestination` is the **only** place an engine may write. Engines never allocate staging, publish to MediaStore or touch the original source.

### Validation

`MediaWorkRequest.validate()` is pure and shared by the manager and selector:

| Field | Rule |
| --- | --- |
| `jobId` | non-blank |
| `stagingDestination` | non-blank |
| `source.uri` | non-blank |
| `outputFormat` | must equal `MediaOutputFormat.forOperation(operation)` |
| MP3 bitrate | `32..320` kbps |
| Trim | `startMs >= 0`, `endMs > startMs`; when `source.durationMs > 0`, `startMs < duration` and `endMs <= duration + 1000 ms` (container-rounding tolerance) |
| Target size | `> 0` MB |

The one-second trim tolerance exists because MediaStore/container durations are rounded; a range that ends exactly at the source end must still be attemptable.

## 3. Capabilities

```kotlin
data class EngineCapability(
    val status: EngineCapabilityStatus,       // SUPPORTED | UNSUPPORTED | UNKNOWN
    val reasons: List<EngineCapabilityReason> = emptyList(),
    val facts: List<String> = emptyList(),
)

enum class EngineCapabilityReasonCode {
    ENGINE_NOT_REGISTERED, OPERATION_NOT_SUPPORTED, SOURCE_NOT_FOUND, SOURCE_UNREADABLE,
    SOURCE_CONTAINER_UNSUPPORTED, SOURCE_CODEC_UNSUPPORTED, NO_AUDIO_TRACK,
    AUDIO_LAYOUT_UNSUPPORTED, ENCODER_UNAVAILABLE, INVALID_PARAMETERS, CAPABILITY_UNKNOWN,
}
```

- `SUPPORTED` — the engine can attempt the operation. It is not a promise of success.
- `UNKNOWN` — the engine could not prove compatibility (for example a probe failed). The selector still allows an attempt, preserving historical Android behavior when metadata is incomplete.
- `UNSUPPORTED` — a definite rejection with at least one structured reason.
- `facts` are short, non-sensitive observations such as `audio-tracks=1` or `duration-ms=15000`. They are diagnostics, not a contract other components parse.

`AndroidMediaEngine.evaluate` opens the source with `MediaExtractor` only, reads its track table and releases it. No decoding, no encoding, no writes.

| Operation | Android capability policy |
| --- | --- |
| EXTRACT_MP3 | Rejects no-audio sources, >2 channels, and (when advertised) a source MIME with no decoder. Otherwise supported. |
| TRIM | Supported for any readable source with at least one track: Media3 may transmux without an encoder. |
| COMPRESS | Rejects a device that advertises no H.264 encoder (when a video track exists) or no AAC encoder (when an audio track exists), because compression disables encoder fallback. |

Unreadable sources become `UNSUPPORTED` with `SOURCE_NOT_FOUND`, `SOURCE_UNREADABLE` or `PERMISSION_DENIED`; a probe that throws becomes `UNKNOWN`.

## 4. Result

```kotlin
data class MediaEngineResult(
    val engineId: MediaEngineId,
    val operation: MediaOperation,
    val stagingOutput: MediaStagingOutput,        // path, sizeBytes, optional durationMs
    val processingPath: MediaProcessingPath,      // HARDWARE | SOFTWARE | STREAM_COPY | MIXED | UNKNOWN
    val codecInfo: MediaCodecInfo,                // nullable plain strings
    val transformEvidence: MediaTransformEvidence?,
    val sourceSizeBytes: Long?,
    val warnings: List<String>,
    val timing: MediaProcessingTiming?,
)
```

- A result means **processing** completion. The job manager still validates and publishes; only it can produce `Completed`.
- `processingPath` is evidence-backed: `SOFTWARE` for the Java-LAME MP3 path, `MIXED` when Media3 reports mixed per-track processing, `UNKNOWN` for a plain transcode/transmux because pinned Media3 does not prove accelerator identity or packet-level stream copy. `HARDWARE` and `STREAM_COPY` are not claimed by the Android engine today.
- `codecInfo` is `@Serializable` with nullable strings only, so it can be persisted without leaking Media3 types.

## 5. Events

```kotlin
fun interface MediaEngineEventSink { fun emit(event: MediaEngineEvent) }

sealed interface MediaEngineEvent {
    data class Progress(val phase: MediaEnginePhase, val percent: Int? = null)
}

enum class MediaEnginePhase { PREPARING, PROCESSING, FINALIZING }
```

- `percent == null` means genuinely indeterminate; the job manager keeps the last determinate value instead of fabricating 0 or 100.
- Emitted values are clamped to `0..100` and de-duplicated by the manager.
- `emit` is non-suspending and must not throw. The manager's sink only updates a `StateFlow`.

## 6. Failure taxonomy

`MediaFailureCategory` is the shared vocabulary (moved from the job package; `typealias`es keep Phase 0 names). Phase 1 adds three categories at the end: `INVALID_REQUEST`, `ENGINE_UNAVAILABLE`, `UNSUPPORTED_AUDIO_FORMAT`. Existing names must never be renamed or reordered for persistence reasons — categories are serialized by name.

`MediaProcessingException(category, message, cause)` and `MediaEngineException` (same shape) are the only failure types an engine throws. Cancellation is **never** represented as a failure: `CancellationException` must propagate.

## 7. Cancellation semantics

1. `execute` is a suspending function. Cancelling the execution coroutine is the single cancellation signal.
2. An engine must release platform/native resources (MediaCodec, MediaMuxer, Transformer, file descriptors) before letting `CancellationException` escape.
3. Late callbacks that arrive after cancellation must be dropped by the adapter, never resumed into a cancelled continuation.
4. The Android Transformer path is confined to the application looper: build, start, poll and cancel all run on the main looper, while the caller may be on any dispatcher. Cancellation resumes as `CancellationException`; the adapter posts `Transformer.cancel()` to the same looper.
5. The MP3 path checks coroutine cancellation between decode/encode units and stops the loop.

## 8. Registry

`MediaEngineRegistry` is immutable, keyed by `MediaEngineId`, and preserves construction order (the deterministic `AUTO` tie-break). Duplicate identities throw `DuplicateMediaEngineIdException` rather than silently keeping one. Production constructs exactly one registry in `WatermelonApplication` and passes it to `MediaJobManager`; there is no service locator and no mutation API.
