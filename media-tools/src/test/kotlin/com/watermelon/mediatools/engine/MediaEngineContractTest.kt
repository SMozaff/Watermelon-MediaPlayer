package com.watermelon.mediatools.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Contract-level unit tests for the backend-independent media engine seam.
 *
 * They are deliberately pure Kotlin: no Media3, no Android framework, no media files. Anything
 * that needs a real codec belongs in the Android instrumentation suite.
 */
class MediaEngineContractTest {

    private fun request(
        operation: MediaOperation = MediaOperation.EXTRACT_MP3,
        parameters: MediaOperationParameters = MediaOperationParameters.ExtractMp3(128),
        durationMs: Long? = null,
        outputFormat: MediaOutputFormat = MediaOutputFormat.forOperation(operation),
        jobId: String = "job-1",
        stagingDestination: String = "/tmp/staging.out",
        uri: String = "content://watermelon/video/1",
    ) = MediaWorkRequest(
        jobId = jobId,
        operation = operation,
        source = MediaWorkSource(uri = uri, durationMs = durationMs),
        parameters = parameters,
        stagingDestination = stagingDestination,
        outputFormat = outputFormat,
    )

    @Test
    fun validMp3Request_passesValidation() {
        assertEquals(MediaRequestValidation.Valid, request().validate())
    }

    @Test
    fun missingJobId_isRejected() {
        val validation = request(jobId = " ").validate()
        assertTrue(validation is MediaRequestValidation.Invalid)
    }

    @Test
    fun missingStagingDestination_isRejected() {
        assertTrue(request(stagingDestination = "").validate() is MediaRequestValidation.Invalid)
    }

    @Test
    fun missingSource_isRejected() {
        assertTrue(request(uri = "").validate() is MediaRequestValidation.Invalid)
    }

    @Test
    fun outputFormatThatDoesNotMatchOperation_isRejected() {
        val validation = request(outputFormat = MediaOutputFormat.MP4).validate()
        assertTrue(validation is MediaRequestValidation.Invalid)
    }

    @Test
    fun mp3BitrateOutsideDocumentedRange_isRejected() {
        for (bitrate in listOf(31, 0, -128, 321, 1_000)) {
            val validation = request(parameters = MediaOperationParameters.ExtractMp3(bitrate)).validate()
            assertTrue("bitrate $bitrate should be rejected", validation is MediaRequestValidation.Invalid)
        }
        for (bitrate in listOf(32, 96, 128, 320)) {
            assertEquals(
                "bitrate $bitrate should be accepted",
                MediaRequestValidation.Valid,
                request(parameters = MediaOperationParameters.ExtractMp3(bitrate)).validate(),
            )
        }
    }

    @Test
    fun mp3OperationWithNonMp3Parameters_isRejected() {
        val validation = request(
            operation = MediaOperation.EXTRACT_MP3,
            parameters = MediaOperationParameters.Trim(0L, 1_000L),
        ).validate()
        assertTrue(validation is MediaRequestValidation.Invalid)
    }

    @Test
    fun trimWithNegativeStartOrNonPositiveRange_isRejected() {
        assertTrue(
            request(
                operation = MediaOperation.TRIM,
                parameters = MediaOperationParameters.Trim(-1L, 1_000L),
            ).validate() is MediaRequestValidation.Invalid,
        )
        assertTrue(
            request(
                operation = MediaOperation.TRIM,
                parameters = MediaOperationParameters.Trim(1_000L, 1_000L),
            ).validate() is MediaRequestValidation.Invalid,
        )
    }

    @Test
    fun trimRangeBeyondKnownDuration_isRejected() {
        assertTrue(
            request(
                operation = MediaOperation.TRIM,
                parameters = MediaOperationParameters.Trim(10_000L, 12_000L),
                durationMs = 10_000L,
            ).validate() is MediaRequestValidation.Invalid,
        )
        // One second of container-rounding tolerance at the end of a known source.
        assertEquals(
            MediaRequestValidation.Valid,
            request(
                operation = MediaOperation.TRIM,
                parameters = MediaOperationParameters.Trim(8_000L, 10_800L),
                durationMs = 10_000L,
            ).validate(),
        )
    }

    @Test
    fun trimWithUnknownDuration_onlyChecksTheRequestedRange() {
        assertEquals(
            MediaRequestValidation.Valid,
            request(
                operation = MediaOperation.TRIM,
                parameters = MediaOperationParameters.Trim(0L, 60_000L),
                durationMs = null,
            ).validate(),
        )
    }

    @Test
    fun nonPositiveTargetSize_isRejected() {
        assertTrue(
            request(
                operation = MediaOperation.COMPRESS,
                parameters = MediaOperationParameters.Compress.TargetSize(0),
            ).validate() is MediaRequestValidation.Invalid,
        )
        assertEquals(
            MediaRequestValidation.Valid,
            request(
                operation = MediaOperation.COMPRESS,
                parameters = MediaOperationParameters.Compress.TargetSize(10),
            ).validate(),
        )
    }

    @Test
    fun presetCompression_isValid() {
        assertEquals(
            MediaRequestValidation.Valid,
            request(
                operation = MediaOperation.COMPRESS,
                parameters = MediaOperationParameters.Compress.Preset(CompressionPreset.BALANCED),
            ).validate(),
        )
    }

    @Test
    fun outputFormatIsDerivedFromTheOperation() {
        assertEquals(MediaOutputFormat.MP3, MediaOutputFormat.forOperation(MediaOperation.EXTRACT_MP3))
        assertEquals(MediaOutputFormat.MP4, MediaOutputFormat.forOperation(MediaOperation.TRIM))
        assertEquals(MediaOutputFormat.MP4, MediaOutputFormat.forOperation(MediaOperation.COMPRESS))
    }

    @Test
    fun engineIdParsing_isStableAndTolerant() {
        assertEquals(
            MediaEngineId.ANDROID_SYSTEM,
            MediaEngineId.fromStorageId("android_system"),
        )
        assertEquals(MediaEngineId.RUST_NATIVE, MediaEngineId.fromStorageId("RUST_NATIVE"))
        assertNull(MediaEngineId.fromStorageId("future_native_engine_v9"))
        assertNull(MediaEngineId.fromStorageId(null))
        assertNull(MediaEngineId.fromStorageId("  "))
    }

    @Test
    fun enginePreferenceParsing_fallsBackToAuto() {
        assertEquals(MediaEnginePreference.AUTO, MediaEnginePreference.fromStorageId(null))
        assertEquals(MediaEnginePreference.AUTO, MediaEnginePreference.fromStorageId("unknown"))
        assertEquals(MediaEnginePreference.ANDROID, MediaEnginePreference.fromStorageId("android"))
        assertEquals(MediaEnginePreference.RUST, MediaEnginePreference.fromStorageId("rust"))
        assertEquals(MediaEngineId.ANDROID_SYSTEM, MediaEnginePreference.ANDROID.preferredEngine)
        assertNull(MediaEnginePreference.AUTO.preferredEngine)
    }

    @Test
    fun selectionReasonParsing_isTolerant() {
        assertEquals(
            EngineSelectionReason.DEFAULT_ANDROID,
            EngineSelectionReason.fromStorageId("default_android"),
        )
        assertNull(EngineSelectionReason.fromStorageId("learned_route"))
        assertNull(EngineSelectionReason.fromStorageId(""))
    }

    @Test
    fun capabilityFactories_doNotOverclaim() {
        assertTrue(EngineCapability.supported("audio-tracks=1").isSupported)
        assertTrue(
            EngineCapability.unsupported(EngineCapabilityReasonCode.NO_AUDIO_TRACK).let {
                !it.isSupported && !it.isUnknown && it.reasons.single().code ==
                    EngineCapabilityReasonCode.NO_AUDIO_TRACK
            },
        )
        assertTrue(EngineCapability.unknown("metadata unavailable").isUnknown)
    }

    @Test
    fun engineResultWithoutBytes_isNotAnOutput() {
        val result = MediaEngineResult(
            engineId = MediaEngineId.ANDROID_SYSTEM,
            operation = MediaOperation.EXTRACT_MP3,
            stagingOutput = MediaStagingOutput(path = "/tmp/empty.mp3", sizeBytes = 0L),
        )
        assertFalse(result.hasOutput)
    }

    @Test
    fun codecInfoUnknown_isExplicit() {
        assertTrue(MediaCodecInfo.Unknown.isUnknown)
        assertFalse(MediaCodecInfo(audioMimeType = "audio/mpeg").isUnknown)
    }
}
