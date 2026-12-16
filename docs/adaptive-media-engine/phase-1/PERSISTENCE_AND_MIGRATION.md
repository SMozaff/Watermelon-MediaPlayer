# Phase 1 — Persistence and Migration

Sources:

- `media-tools/src/main/kotlin/com/watermelon/mediatools/job/MediaJobHistory.kt`
- `media-tools/src/main/kotlin/com/watermelon/mediatools/engine/MediaEngine.kt`
- `media-tools/src/main/kotlin/com/watermelon/mediatools/engine/MediaEngineSelector.kt`
- `media-tools/src/main/kotlin/com/watermelon/mediatools/engine/MediaEngineResult.kt`

## What is persisted

Job history is one bounded JSON document (`media-job-history.json` in app-private storage) written through a temp-file rename. It records terminal outcomes only: `COMPLETED`, `FAILED`, `CANCELLED`. Active jobs are never written on every progress tick.

Phase 1 adds five optional fields to `MediaJobHistoryEntry`:

```kotlin
val requestedEnginePreference: String? = null,   // "auto" | "android" | "rust"
val effectiveEngineId: String? = null,           // "android_system" | "rust_native"
val processingPath: String? = null,              // "software" | "mixed" | "unknown" | ...
val selectionReason: String? = null,             // "default_android" | "explicit_preference" | ...
val codecInfo: MediaCodecInfo? = null,           // nullable plain strings
```

## Reasons for the design

1. **Strings, never ordinals or enums.** History written by an older build must keep loading, and history written by a *future* build (with new engine ids or selection reasons) must not crash the current one. Enums serialize by name and would throw on an unknown value; the stored strings decode tolerantly:
   - `MediaEngineId.fromStorageId` → `null` for unknown;
   - `EngineSelectionReason.fromStorageId` → `null` for unknown;
   - `MediaProcessingPath.fromStorageId` → `null` for unknown;
   - `MediaEnginePreference.fromStorageId` → `AUTO` for unknown/absent.
2. **No Media3 types.** `MediaCodecInfo` is `@Serializable` and contains only nullable strings (`audioMimeType`, `videoMimeType`, `audioEncoderName`, `videoEncoderName`, `audioDecoderName`). The shared contract never persists a `Muxer`/`ExportResult`/`MediaFormat`.
3. **Null means unknown.** A job that failed before selection has no effective engine; a failed job has no processing path. The manager never fills these with guesses.

## Write path

`MediaJobManager.setState` is the single ingest point. It calls `MediaJobHistory.onJobUpdated(job)`:

- Queued/Running → ignored (no disk write);
- first terminal state → one new entry with `finishedAtEpochMs = clock()`;
- later repaint of the same job (for example the original-file decision flipping to false) → entry updated in place, original timestamp preserved.

The list is newest-first, capped at `MediaJobHistory.DEFAULT_MAX_ENTRIES` (50). `remove(id)` and `clear()` are the only deletions; neither touches live jobs.

## Read path and failure behavior

- `Json { ignoreUnknownKeys = true }` decodes the document.
- Any read failure (missing file, corrupt JSON, partial write) degrades to an **empty history**. History is convenience, never a gate on running jobs.
- A write failure is logged and leaves the in-memory history usable; it never fails a job.
- Legacy documents without the new fields decode with `null` provenance.
- Future documents with unknown identifiers decode, preserve the strings, and map to `null`/`AUTO` only when interpreted.

## Examples

Legacy entry (pre-Phase 1) — still valid:

```json
{
  "id": "legacy-job",
  "type": "EXTRACT_AUDIO",
  "inputUri": "content://watermelon/video/2",
  "terminalState": "FAILED",
  "finishedAtEpochMs": 42,
  "failureReason": "encoder unavailable",
  "failureCategory": "ENCODER_FAILED"
}
```

Phase 1 entry:

```json
{
  "id": "job-1",
  "type": "TRIM",
  "inputUri": "content://watermelon/video/1",
  "terminalState": "COMPLETED",
  "finishedAtEpochMs": 1700000000000,
  "outputUri": "content://watermelon/output/1",
  "requestedEnginePreference": "auto",
  "effectiveEngineId": "android_system",
  "processingPath": "mixed",
  "selectionReason": "default_android",
  "codecInfo": {
    "audioMimeType": "audio/mp4a-latm",
    "videoMimeType": "video/avc",
    "videoEncoderName": "c2.android.avc.encoder"
  }
}
```

## Compatibility matrix

| Reader | Writer | Result |
| --- | --- | --- |
| Phase 0 build | Phase 0 document | unchanged |
| Phase 1 build | Phase 0 document | loads; provenance `null` |
| Phase 1 build | Phase 1 document | full round-trip |
| Phase 1 build | future document with unknown ids | loads; unknown strings preserved, interpreted as `null`/`AUTO` |
| Phase 0 build | Phase 1 document | **not supported:** `failureCategory` is serialized by enum name, and Phase 1 can record new app-level categories (`INVALID_REQUEST`, `ENGINE_UNAVAILABLE`, `UNSUPPORTED_AUDIO_FORMAT`) that a Phase 0 decoder rejects. Forward compatibility (old reader of new history) is intentionally out of scope; do not downgrade an app with existing Phase 1 history. |

## Source compatibility for Phase 0 vocabulary

Phase 1 moved `MediaFailureCategory`, `MediaProcessingException`, `MediaTransformEvidence` and `MediaConversionClassification` into the engine contract. `media-tools/.../job/MediaTransformEvidenceAliases.kt` declares `typealias`es so Phase 0 code and tests in the `job` package keep compiling and keep importing the same names. No duplicated type exists; there is one class per concept.

## Settings

No engine preference is persisted in user settings in Phase 1. Job history records the preference that was **used** for that job (`auto`), so a historical record remains truthful if a future settings surface starts writing explicit preferences.
