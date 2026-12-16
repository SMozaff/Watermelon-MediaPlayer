# Phase 0 — Media Pipeline Inventory

This document describes the current Android/Kotlin media-processing paths as implemented on the Phase 0 branch. It is an inventory of present behavior, not a Phase 1 engine contract.

## MP3 extraction

```mermaid
flowchart LR
    A[Source URI or file] --> B[MediaExtractor]
    B --> C[First audio track]
    C --> D[MediaCodec decoder]
    D --> E[PCM 16-bit]
    E --> F[Java LAME Mp3Encoder]
    F --> G[Private staging .mp3]
    G --> H[MediaOutputInspector]
    H --> I[OutputFileStore]
    I --> J[MediaStore Music]
```

Implementation:
- `MediaJobManager.extractAudio` allocates a unique staging path and registers a coroutine job.
- `AudioExtractor` opens `content://`, `android.resource://`, `file://` or filesystem input with `MediaExtractor`.
- The first track whose MIME begins with `audio/` is selected.
- Mono and stereo are supported. More than two channels are rejected as `UNSUPPORTED_CHANNEL_LAYOUT`; there is no hidden multichannel downmix.
- The source track sample rate is passed to the Java LAME encoder.
- Android `MediaCodec.createDecoderByType` selects the decoder. Phase 0 diagnostic hooks record the actual component name returned by the created codec.
- Decoder PCM must be 16-bit. Other PCM encodings are rejected as `UNSUPPORTED_PCM_FORMAT`.
- MP3 encoding uses the existing Java LAME integration; it is a software encoding path.
- Encoder flush happens only after normal decoder EOS. Cancellation/failure does not flush an incomplete stream into a superficially valid final MP3.
- Extractor, decoder, encoder and streams are closed in guarded cleanup.
- Partial output is deleted on processing failure/cancellation.
- Before publication, `MediaOutputInspector` requires a positive duration, a single `audio/mpeg` track, no video, readable end samples and non-zero bytes.
- Publication failure cannot become a successful job.

Current source assumptions:
- no resampling layer is inserted by Watermelon;
- no channel-layout conversion/downmix is performed by Watermelon;
- a file with no audio track fails predictably;
- Java LAME remains the production MP3 encoder in Phase 0.

## Video trim

```mermaid
flowchart LR
    A[Source URI] --> B[Media3 MediaItem clipping]
    B --> C[EditedMediaItem]
    C --> D[Transformer]
    D --> E[MP4 staging]
    E --> F[ExportResult evidence]
    F --> G[MediaOutputInspector]
    G --> H[OutputFileStore]
    H --> I[MediaStore Movies]
```

Implementation:
- `VideoTrimmer` uses Media3 Transformer 1.11.0.
- The clipping start/end are supplied to `MediaItem.ClippingConfiguration`.
- `setStartsAtKeyFrame(true)` is used **only** when `TrimViewModel` has verified that the exact selected start exists in `KeyframeIndexer`'s real sync-sample list.
- Media3 documents `startsAtKeyFrame` as a caller guarantee, not an instruction to snap an arbitrary timestamp. Phase 0 corrected the previous misuse.
- An arbitrary non-keyframe start is passed with `startsAtKeyFrame=false`; Media3 may transcode as required.
- Default Transformer output is MP4. Phase 0 forces the published filename extension to `.mp4`; source extensions such as `.mkv` are never preserved for MP4 bytes.
- `ExportResult.audioConversionProcess` and `videoConversionProcess` are retained in `MediaTransformEvidence`, together with output MIME and encoder names.

Phase 0 classification:
- `TRANSMUX`: every present output track is reported by Media3 as transmuxed.
- `TRANSCODE`: every present output track is reported as transcoded.
- `MIXED`: tracks differ, or Media3 reports transmuxed-and-transcoded.
- `UNKNOWN`: the API does not provide usable evidence.
- `STREAM_COPY`: reserved for stronger packet/sample proof. Media3's `TRANSMUXED` result is **not** renamed to stream copy.

Therefore the current product does not claim that trim is always lossless or always stream copy.

Trim output validation records/validates:
- MP4 container MIME;
- exactly one video track;
- no more than one output audio track;
- positive duration;
- track end coverage;
- video/audio codec metadata;
- width/height/frame-rate/rotation;
- A/V end-time agreement in functional tests;
- measured output duration against requested duration.

The current `actualTrimRangeMs` retains the requested source start and derives the end from the measured output duration. Because the corrected implementation no longer silently snaps arbitrary starts, this is a duration-drift measurement, not an inferred hidden keyframe snap.

## Video compression

```mermaid
flowchart LR
    A[Source URI] --> B[Read source metadata]
    B --> C[Compression plan]
    C --> D[Media3 effects + TransformationRequest]
    D --> E[DefaultEncoderFactory fallback disabled]
    E --> F[Transformer]
    F --> G[H.264/AAC MP4 staging]
    G --> H[ExportResult + size policy]
    H --> I[MediaOutputInspector]
    I --> J[MediaStore Movies]
```

Current declared presets:

| Preset | Target short side | Video bitrate | Audio bitrate |
| --- | ---: | ---: | ---: |
| BEST_QUALITY | 1080 | 6,000,000 bps | 192,000 bps |
| BALANCED | 720 | 2,500,000 bps | 128,000 bps |
| SMALL_FILE | 480 | 1,000,000 bps | 96,000 bps |
| SHARE_READY | 480 | 550,000 bps | 64,000 bps |

Current behavior:
- output video MIME is requested as H.264/AVC;
- output audio MIME is requested as AAC;
- encoder fallback is disabled in the configured `DefaultEncoderFactory`;
- the actual encoder names and Media3 conversion processes are captured from `ExportResult`;
- resize is applied only when metadata proves the source short side is larger than the requested short side;
- if source dimensions are unknown, resize is skipped rather than risk upscaling;
- target-size mode derives a bitrate budget from requested bytes and known duration;
- if duration is unavailable, the historical conservative fallback is 480p / 1 Mbps video / 96 kbps audio while the requested byte target remains enforced after export;
- an output equal to or larger than the known source is rejected;
- target-size output above 105% of the requested bytes is rejected;
- output must validate as MP4 with one H.264 video track and at most one AAC audio track.

## Job lifecycle

The manager is the single authority for terminal state.

```mermaid
stateDiagram-v2
    [*] --> Queued
    Queued --> Running
    Running --> Publishing: processing completed
    Running --> Failed
    Running --> Cancelled
    Publishing --> Completed: valid publish committed
    Publishing --> Failed: validation or publish failure
    Publishing --> Cancelled: cancellation wins
    Completed --> [*]
    Failed --> [*]
    Cancelled --> [*]
```

`Publishing` is a logical Phase 0 lifecycle stage; the current public state model does not expose a distinct user-visible `Publishing` state.

Terminal invariant:
- exactly one of `Completed`, `Failed`, `Cancelled`;
- synchronized state updates reject terminal-to-terminal rewrites;
- late Transformer completion/error callbacks cannot resurrect a cancelled job;
- repeated cancellation cannot convert failure to success.

## Publication and cancellation

Publication contract:
1. processing writes only to a private staging file;
2. operation-specific validation runs before MediaStore insertion;
3. a successful publish produces one finalized MediaStore row;
4. staging is removed after successful publish;
5. a failed/cancelled job must have zero published outputs;
6. if cancellation arrives after MediaStore publication but before `Completed` is committed, the published URI is rolled back;
7. the original source is never used as rollback storage and is never deleted by failure/cancellation cleanup.

Phase 0 synchronization hooks are no-op production seams used only to deterministically control:
- coroutine work start;
- processing completion;
- publication start/end;
- post-publication/pre-terminal commit;
- Transformer start;
- MP3 decoder/encoding boundaries.

They do not define a future engine abstraction and do not implement Phase 1 routing.

## Structured failure taxonomy

Current categories are:
`SOURCE_NOT_FOUND`, `SOURCE_UNREADABLE`, `SOURCE_UNSUPPORTED`, `SOURCE_CORRUPT`, `NO_AUDIO_TRACK`, `UNSUPPORTED_PCM_FORMAT`, `UNSUPPORTED_CHANNEL_LAYOUT`, `CODEC_UNAVAILABLE`, `CODEC_INIT_FAILED`, `TRANSFORM_FAILED`, `ENCODER_FAILED`, `MUXER_FAILED`, `OUTPUT_VALIDATION_FAILED`, `OUTPUT_PUBLISH_FAILED`, `PERMISSION_DENIED`, `STORAGE_FULL`, `CANCELLED`, `UNKNOWN`.

Unknown is retained when the current API evidence cannot justify a narrower classification.
