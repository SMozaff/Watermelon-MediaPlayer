package com.watermelon.mediatools.job

import com.watermelon.mediatools.engine.EngineSelectionReason
import com.watermelon.mediatools.engine.MediaCodecInfo
import com.watermelon.mediatools.engine.MediaEngineId
import com.watermelon.mediatools.engine.MediaEnginePreference
import com.watermelon.mediatools.engine.MediaProcessingPath
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Backward-compatible persistence evidence for the Phase 1 engine provenance fields.
 *
 * Job history is a user-visible convenience record, never a gate on running jobs, so an old or
 * future document must always decode. These tests pin that: legacy records load with null
 * provenance, unknown future identifiers survive as opaque strings, and the live enum mapping
 * tolerates them without throwing.
 */
class MediaJobHistoryProvenanceTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun provenanceRoundTripsAsStableStrings() {
        val entry = MediaJobHistoryEntry(
            id = "job-1",
            type = MediaJobType.TRIM,
            inputUri = "content://watermelon/video/1",
            terminalState = MediaJobTerminalState.COMPLETED,
            finishedAtEpochMs = 1_700_000_000_000L,
            outputUri = "content://watermelon/output/1",
            requestedEnginePreference = MediaEnginePreference.RUST.storageId,
            effectiveEngineId = MediaEngineId.RUST_NATIVE.storageId,
            processingPath = MediaProcessingPath.STREAM_COPY.storageId,
            selectionReason = EngineSelectionReason.EXPLICIT_PREFERENCE.storageId,
            codecInfo = MediaCodecInfo(
                videoMimeType = "video/avc",
                audioMimeType = "audio/mp4a-latm",
                videoEncoderName = "c2.android.avc.encoder",
            ),
        )

        val decoded = json.decodeFromString<MediaJobHistoryEntry>(json.encodeToString(entry))

        assertEquals(entry, decoded)
        assertEquals("rust_native", decoded.effectiveEngineId)
    }

    @Test
    fun legacyRecordWithoutProvenance_stillDecodes() {
        val legacy = """
            {
              "id": "legacy-job",
              "type": "EXTRACT_AUDIO",
              "inputUri": "content://watermelon/video/2",
              "terminalState": "FAILED",
              "finishedAtEpochMs": 42,
              "failureReason": "encoder unavailable",
              "failureCategory": "ENCODER_FAILED"
            }
        """.trimIndent()

        val decoded = json.decodeFromString<MediaJobHistoryEntry>(legacy)

        assertNull(decoded.requestedEnginePreference)
        assertNull(decoded.effectiveEngineId)
        assertNull(decoded.processingPath)
        assertNull(decoded.selectionReason)
        assertNull(decoded.codecInfo)
        assertEquals(MediaFailureCategory.ENCODER_FAILED, decoded.failureCategory)
    }

    @Test
    fun unknownFutureIdentifiers_arePreservedButNeverInventedAsEnums() {
        val future = """
            {
              "id": "future-job",
              "type": "COMPRESS",
              "inputUri": "content://watermelon/video/3",
              "terminalState": "COMPLETED",
              "finishedAtEpochMs": 43,
              "outputUri": "content://watermelon/output/3",
              "requestedEnginePreference": "npu",
              "effectiveEngineId": "future_native_engine_v9",
              "processingPath": "NPC",
              "selectionReason": "learned_route",
              "codecInfo": {"videoEncoderName": "vendor.npu.encoder"}
            }
        """.trimIndent()

        val decoded = json.decodeFromString<MediaJobHistoryEntry>(future)

        assertEquals("future_native_engine_v9", decoded.effectiveEngineId)
        assertEquals("learned_route", decoded.selectionReason)
        assertNull(MediaEngineId.fromStorageId(decoded.effectiveEngineId))
        assertNull(EngineSelectionReason.fromStorageId(decoded.selectionReason))
        assertEquals(MediaEnginePreference.AUTO, MediaEnginePreference.fromStorageId(decoded.requestedEnginePreference))
    }

    @Test
    fun aliasVocabulary_remainsSourceCompatibleWithPhase0Callers() {
        // Phase 0 job-facing names still resolve to the shared contract types.
        val classification: MediaConversionClassification = MediaConversionClassification.TRANSMUX
        val evidence: MediaTransformEvidence = MediaTransformEvidence(
            classification = classification,
            audioConversionProcess = 0,
            videoConversionProcess = 0,
            audioMimeType = null,
            videoMimeType = null,
            audioEncoderName = null,
            videoEncoderName = null,
        )
        assertEquals(MediaConversionClassification.TRANSMUX, evidence.classification)
    }

    @Test
    fun historyMerge_keepsTheOriginalTimestampAndEngineProvenance() {
        val history = MediaJobHistory(clock = { 1_000L })
        val completed = MediaJob(
            id = "job-merge",
            type = MediaJobType.COMPRESS,
            inputUri = "content://watermelon/video/4",
            outputPath = "/tmp/out.mp4",
            state = MediaJobState.Completed("content://watermelon/output/4", awaitingOriginalFileDecision = true),
            requestedEnginePreference = MediaEnginePreference.AUTO,
            effectiveEngineId = MediaEngineId.ANDROID_SYSTEM,
            processingPath = MediaProcessingPath.MIXED,
            selectionReason = EngineSelectionReason.DEFAULT_ANDROID,
            codecInfo = MediaCodecInfo(videoMimeType = "video/avc"),
        )

        history.onJobUpdated(completed)
        history.onJobUpdated(
            completed.copy(
                state = (completed.state as MediaJobState.Completed)
                    .copy(awaitingOriginalFileDecision = false),
            ),
        )

        val entry = history.entries.value.single()
        assertEquals(1_000L, entry.finishedAtEpochMs)
        assertTrue(!entry.awaitingOriginalFileDecision)
        assertEquals("android_system", entry.effectiveEngineId)
        assertEquals("mixed", entry.processingPath)
        assertEquals("video/avc", entry.codecInfo?.videoMimeType)
    }
}
