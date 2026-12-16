# Phase 1 — Job Manager Integration

Source: `media-tools/src/main/kotlin/com/watermelon/mediatools/job/MediaJobManager.kt`

`MediaJobManager` remains the single owner of media-job lifecycle. Phase 1 changed *who processes* a job, not *who owns* it.

```text
submit / extractAudio / trim / compress / compressToTargetSize
        |
        v
  allocate staging -> validate request -> Running
        |
        v
  MediaEngineSelector.select(request, preference)
        |
        +--> Unavailable -> Failed(category from selection) [no publication]
        |
        v
  MediaEngine.execute(request, eventSink)      (engine writes staging only)
        |
        v
  validate staging -> publish via MediaJobOutputStore -> Completed
```

## Public API

```kotlin
fun submit(source: MediaWorkSource, parameters: MediaOperationParameters,
           outputDisplayName: String,
           preference: MediaEnginePreference = MediaEnginePreference.AUTO): String

fun extractAudio(inputUri: String, originalDisplayName: String, bitrateKbps: Int = 128,
                 durationMs: Long? = null, sizeBytes: Long? = null,
                 preference: MediaEnginePreference = MediaEnginePreference.AUTO): String

fun trim(inputUri: String, originalDisplayName: String, startMs: Long, endMs: Long,
         startIsVerifiedKeyframe: Boolean = false, durationMs: Long? = null,
         sizeBytes: Long? = null,
         preference: MediaEnginePreference = MediaEnginePreference.AUTO): String

fun compress(inputUri: String, originalDisplayName: String, preset: CompressionPreset,
             durationMs: Long? = null, sizeBytes: Long? = null,
             preference: MediaEnginePreference = MediaEnginePreference.AUTO): String

fun compressToTargetSize(inputUri: String, originalDisplayName: String, targetSizeMb: Int,
                         durationMs: Long? = null, sizeBytes: Long? = null,
                         preference: MediaEnginePreference = MediaEnginePreference.AUTO): String
```

- UI/VMs call only these convenience methods; they never choose an engine, allocate staging or see a `MediaWorkRequest`.
- Every method returns the job id immediately. The job is observable through `jobs: StateFlow<List<MediaJob>>`.
- `preference` defaults to `AUTO`; no production call site overrides it in Phase 1.
- Removed legacy registration API: `register`, `registerCoroutineJob`, `onCompleted`, `onError`, `onStartFailure`, `onFallbackApplied`. There is exactly one state machine; there is no second path for coroutine jobs.

### Removed parameters and their replacements

| Before (Phase 0) | After (Phase 1) |
| --- | --- |
| `extractAudio(extractor, uri, name, kbps)` | `extractAudio(uri.toString(), name, kbps)` |
| `trimmer.trim(this, uri, name, start, end, keyframe)` | `trim(uri.toString(), name, start, end, startIsVerifiedKeyframe)` |
| `compressor.compress(this, uri, preset, name)` | `compress(uri.toString(), name, preset)` |
| `compressor.compressToTargetSize(this, uri, mb, name)` | `compressToTargetSize(uri.toString(), name, mb)` |
| engine objects in `AppDependencies` | `MediaEngineRegistry` in `WatermelonApplication` |

`durationMs`/`sizeBytes` are optional caller hints. They improve trim range validation and compression size policy; a missing hint is never treated as zero.

## Staging ownership

1. `submit` calls `outputFileStore.stagingPathFor(type, outputName)` **before** building the request, so the request always carries a concrete app-private destination.
2. Engines write exactly there. They never publish, never create sibling files and never touch the source.
3. `job.outputPath` is the staging path for the whole life of the job.
4. On failure/cancellation the manager deletes staging; on publish failure the manager also deletes staging (the store deliberately leaves it behind).
5. On success the store consumes the staging file as part of publication; a late success that loses to cancellation is rolled back (`rollbackPublished`).

## Validation before publication

The engine's result is not trusted as "done". The manager validates the staging file:

| Check | Failure category | Notes |
| --- | --- | --- |
| staging size > 0 and file exists | `OUTPUT_VALIDATION_FAILED` | covers engines that report success without bytes |
| TRIM measured duration within `requested + 5000 ms` (and > 0) | `OUTPUT_VALIDATION_FAILED` | prevents publishing a full-length copy as "trimmed"; measured value becomes `actualTrimRangeMs` |
| COMPRESS output > 0 | `OUTPUT_VALIDATION_FAILED` | |
| COMPRESS output < source size | `OUTPUT_VALIDATION_FAILED` | `sourceSizeBytes` comes from the result or the job's hint |
| COMPRESS target-size output ≤ 105 % of target | `OUTPUT_VALIDATION_FAILED` | documented muxing tolerance |
| `publish` returns null | `OUTPUT_PUBLISH_FAILED` | staging deleted afterwards |
| `publish` throws `MediaOutputValidationException` | `OUTPUT_VALIDATION_FAILED` | |
| `publish` throws `SecurityException` | `PERMISSION_DENIED` | any other exception → `OUTPUT_PUBLISH_FAILED` |

Trim validation reads the staging duration *before* publication, because publication consumes the file. The measured range starts at the requested start; it proves output length, not that the source start moved (Media3 only promises `startsAtKeyFrame` when the caller verified that exact sync sample).

## Progress

- Engine events are normalized in `onEngineEvent`: only `Progress`, only determinate percentages, clamped to `0..100`, de-duplicated, and never applied to a terminal job.
- `progressPercent` starts at 0 and is not fabricated to 100; `Completed` is the completion signal.
- Native progress polling remains on the Media3 app looper at 250 ms (same as Phase 0).

## Terminal-state invariants (unchanged)

1. Every job reaches exactly one of `Completed`, `Failed`, `Cancelled`.
2. A terminal state is never overwritten. `setStateIfNotTerminal` is the only writer for terminal transitions.
3. Cancellation wins over late engine results, late publication and late callbacks:
   - `cancel` marks `Cancelled` first, then cancels the execution coroutine, then deletes staging;
   - `finishJob` re-checks terminality after publication and rolls back a URI that lost the race;
   - a cancelled engine result is dropped; any bytes it wrote are deleted.
4. Processing success alone never means `Completed`; validation and publication must both succeed.
5. A successful job has exactly one published output; a failed/cancelled job has zero.
6. Failure, cancellation, retry and rollback never modify or delete the original source.
7. Staging paths stay unique (`media-tools-staging/<uuid>/<name>`) and app-private.
8. Structured failure categories survive into UI and history.
9. Dismiss removes a terminal job and its history record; it refuses to dismiss a Queued/Running job.
10. `clearHistory` never affects live jobs.

## Job object and UI surface

`MediaJob` gained nullable provenance fields: `requestedEnginePreference`, `effectiveEngineId`, `processingPath`, `selectionReason`, `codecInfo`. They are populated as the job progresses:

- on selection: `effectiveEngineId`, `selectionReason`;
- on result: `effectiveEngineId` (from the result), `processingPath`, `codecInfo`;
- unknown values stay `null` rather than being invented.

`MediaJobState.Completed` is unchanged: output URI, awaiting-original-decision flag, measured trim range, output size, transform evidence.

## Service and notification

`startJobServiceIfNeeded()` is unchanged: with an application context it starts `MediaJobService` for the foreground notification; without one (tests) it logs and continues. Phase 1 did not change notification behavior, job ids, output naming or MediaStore destinations.

## Composition root

```kotlin
// WatermelonApplication.onCreate
mediaEngines = MediaEngineRegistry(listOf(AndroidMediaEngine(applicationContext)))
mediaJobManager = MediaJobManager(
    outputFileStore = outputFileStore,
    appContext = applicationContext,
    jobHistory = MediaJobHistory(JsonMediaJobHistoryStore(File(filesDir, "media-job-history.json"))),
    engineRegistry = mediaEngines,
    engineSelector = MediaEngineSelector(mediaEngines),
)
```

`AppDependencies` no longer constructs `AudioExtractor`, `VideoTrimmer` or `VideoCompressor`; `TrimViewModel`/`CompressViewModel` no longer receive them. `WatermelonApplication.mediaEngines` is the only place engines are registered in production.

## Deliberate non-goals

- No cross-engine retry or automatic alternative engine after a failure.
- No engine-aware UI beyond provenance in the job model (no dual-engine settings).
- No parallel job scheduler; each job still runs in its own coroutine.
- No change to output naming, MediaStore locations, premium gating or the original-file decision flow.
