# Phase 0 — Test Matrix

Status vocabulary: **PASS**, **FAIL**, **BLOCKED**, **NOT RUN**, **NOT APPLICABLE**.

A test being implemented is not equivalent to PASS. Android rows remain NOT RUN until same-head instrumentation evidence exists.

## Correctness and publication

| Operation | Fixture / condition | Test | Environment | Expected | Current status | Evidence |
| --- | --- | --- | --- | --- | --- | --- |
| Job lifecycle | publish blocked, then cancel | `MediaJobCancellationRaceTest.cancelWhilePublishIsBlocked...` | Android instrumentation | Cancelled; late URI rolled back; staging removed | NOT RUN | test source |
| Job lifecycle | publish returned, pre-Completed barrier, then cancel | `cancelAfterPublishReturnsButBeforeCompletedCommit...` | Android instrumentation | Cancelled wins; URI rolled back | NOT RUN | test source |
| Job lifecycle | cancelled + late Transformer completion | `lateTransformerCompletionCallbackAfterCancellation...` | Android instrumentation | remains Cancelled | NOT RUN | test source |
| Job lifecycle | cancelled + late Transformer error | `lateTransformerErrorCallbackAfterCancellation...` | Android instrumentation | remains Cancelled | NOT RUN | test source |
| Job lifecycle | processing success + publication failure | `publicationFailure_afterSuccessfulProcessing...` | Android instrumentation | Failed / OUTPUT_PUBLISH_FAILED | NOT RUN | test source |
| Publication | valid H.264/AAC MP4 | `OutputFileStorePublicationTest.validOutput...` | Android API 29+ | exactly one finalized row; staging deleted | NOT RUN | test source |
| Publication | corrupt output | `invalidOutput_createsZeroMediaStoreRows...` | Android API 29+ | zero rows; validation exception | NOT RUN | test source |
| Publication | published then rollback | `rollbackPublished_removesTheActualMediaStoreRow` | Android API 29+ | zero rows after rollback | NOT RUN | test source |
| Output inspection | truncated fast-start MP4 | `MediaOutputInspectorInstrumentedTest.truncated...` | Android instrumentation | rejected despite readable header | NOT RUN | test source |
| Output inspection | corrupt / zero-byte | `corruptAndZeroByteOutputs_areRejected` | Android instrumentation | rejected | NOT RUN | test source |

## Fixture integrity

| Fixture class | Representative IDs | Environment | Expected | Current status | Evidence |
| --- | --- | --- | --- | --- | --- |
| H.264/AAC | 720p30, 1080p30, 60fps, low-fps | host FFmpeg | deterministic hashes and probe metadata | PASS | `testdata/media/manifest.json`, `SHA256SUMS`, fixture reproduction evidence |
| HEVC/AAC | `hevc_aac_320x180` | host FFmpeg | deterministic hash | PASS | manifest |
| MKV | `h264_aac`, `unsupported_ffv1` | host FFmpeg | deterministic bitexact Matroska | PASS | manifest |
| GOP | short/long GOP | host FFmpeg | known generator interval | PASS | manifest |
| VFR | `h264_aac_vfr` | host ffprobe | r_frame_rate != avg_frame_rate | PASS | manifest |
| Portrait/rotation | true portrait, rotation_90 | host ffprobe | dimensions/side-data preserved | PASS | manifest |
| Audio layouts | mono, stereo, 5.1, two tracks | host ffprobe | expected layouts/tracks | PASS | manifest |
| Invalid | zero byte, corrupt header, truncated | host ffprobe | expected PASS/FAIL probe class | PASS | manifest |

## MP3

| ID | Fixture / condition | Expected | Current status | Evidence |
| --- | --- | --- | --- | --- |
| M1 | stereo AAC 48 kHz | validated stereo MP3, duration tolerance | NOT RUN | `Mp3ExtractionInstrumentedTest` |
| M2 | mono AAC | validated mono MP3 | NOT RUN | test source |
| M3 | stereo AAC 44.1 kHz | output 44.1 kHz | NOT RUN | test source |
| M4 | stereo AAC 48 kHz | output 48 kHz | NOT RUN | test source |
| M5 | 5.1 AAC | structured UNSUPPORTED_CHANNEL_LAYOUT; no output | NOT RUN | test source |
| M6 | no audio | structured NO_AUDIO_TRACK; no output | NOT RUN | test source |
| M7 | cancel after decoder input queued | Cancelled; partial output removed | NOT RUN | test source |
| M8 | cancel immediately before LAME chunk | Cancelled; partial output removed | NOT RUN | test source |
| M9 | encoder flush | final frames emitted; duration within tolerance | NOT RUN | test source |
| M10 | publication failure | Failed; no successful URI | NOT RUN | manager publication test |
| safety | all MP3 fixtures | source SHA unchanged | NOT RUN | fixture helper SHA assertion |

## Trim

| ID | Fixture / condition | Expected | Current status | Evidence |
| --- | --- | --- | --- | --- |
| T1 | short GOP, verified 500 ms keyframe | playable output; conversion process recorded | NOT RUN | `VideoTrimInstrumentedTest` |
| T2 | long GOP, 700 ms non-keyframe | no false keyframe hint; conversion recorded | NOT RUN | test source |
| T3 | clip shorter than one GOP | sane positive short output | NOT RUN | test source |
| T4 | rotation_90 | display orientation semantics preserved | NOT RUN | test source |
| T5 | VFR | playable timing/frame-rate evidence | NOT RUN | test source |
| T6 | two source audio tracks | current output track preservation behavior recorded | NOT RUN | test source |
| T7 | no audio | video-only output | NOT RUN | test source |
| T8 | corrupt header | safe failure, zero publication, source SHA unchanged | NOT RUN | test source |
| A/V sync | aligned/non-keyframe/rotation/VFR | audio/video end timestamps within 250 ms | NOT RUN | test source |
| cancellation | after real Transformer.start | Cancelled; no output; source unchanged | NOT RUN | test source |

## Compression

| ID | Fixture / condition | Expected | Current status | Evidence |
| --- | --- | --- | --- | --- |
| C1 | 320×180 + SHARE_READY | no upscaling; isolate resize behavior from C9 size rejection | NOT RUN | `VideoCompressionInstrumentedTest` |
| C2 | 1080p + SMALL_FILE | short side 480 | NOT RUN | test source |
| C3 | portrait | portrait display semantics preserved | NOT RUN | test source |
| C4 | 1 MiB target | bytes/error recorded; <= +5% acceptance policy | NOT RUN | test source |
| C5 | unknown duration plan | conservative 480/1 Mbps/96 kbps + target retained | NOT RUN | `VideoCompressorPlanTest` |
| C6 | unsupported encoder error code | CODEC_UNAVAILABLE, no silent fallback claim | NOT RUN | `MediaFailureTaxonomyTest` |
| C7 | cancel after real Transformer.start | Cancelled; no completed output | NOT RUN | instrumentation |
| C8 | zero-byte staging | output validation rejection | NOT RUN | output inspector |
| C9 | output >= known source | OUTPUT_VALIDATION_FAILED policy | NOT RUN | `CompressionOutputSizePolicyTest` |
| presets | all declared presets | inspectable H.264/AAC output | NOT RUN | instrumentation |

## Device profiler

| Test | Expected | Current status |
| --- | --- | --- |
| device/ABI/memory profile | structured local fields | NOT RUN |
| relevant codec inventory | encoders/decoders + profiles/limits | NOT RUN |
| initialization truth | recorded separately from advertised | NOT RUN |
| API 29+ classification | platform hardware/software/vendor flags | NOT RUN |
| API <29 classification | null flags, no heuristic | NOT RUN |
| local JSON privacy | no unique identifier fields | NOT RUN |

Evidence: `DeviceCapabilityProfilerTest`.

## Benchmark

| Test | Expected | Current status |
| --- | --- | --- |
| statistics smoke | failures preserved; counts/mean correct | NOT RUN |
| MP3 warm-up + >=3 reps | raw + summary | NOT RUN |
| trim warm-up + >=3 reps | raw + summary | NOT RUN |
| compression warm-up + >=3 reps | raw + summary | NOT RUN |
| memory sampling | maxObserved PSS/Java/native | NOT RUN |
| CPU/environment | CPU delta + thermal/battery/power | NOT RUN |
| device capability artifact | structured JSON | NOT RUN |

Evidence: `Phase0MediaBenchmarkInstrumentedTest`, `phase0-media-evidence.yml`.

## Physical matrix

All physical rows are currently **BLOCKED — PHYSICAL HARDWARE REQUIRED**. See `DEVICE_COMPATIBILITY.md`.
