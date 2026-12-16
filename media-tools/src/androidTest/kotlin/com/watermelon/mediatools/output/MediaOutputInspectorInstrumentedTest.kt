package com.watermelon.mediatools.output

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.watermelon.mediatools.job.MediaJobType
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MediaOutputInspectorInstrumentedTest {

    private val inspector = MediaOutputInspector()

    @Test
    fun h264AacMp4_reportsTrackMetadataAndValidatesTrimAndCompression() =
        withFixture("h264_aac_320x180_60.mp4") { file ->
            val inspection = inspector.inspect(file.absolutePath)

            assertEquals("video/mp4", inspection.containerMimeType)
            assertEquals(2, inspection.tracks.size)
            assertEquals("video/avc", inspection.tracks.single { it.mimeType.startsWith("video/") }.mimeType)
            assertEquals("audio/mp4a-latm", inspection.tracks.single { it.mimeType.startsWith("audio/") }.mimeType)
            assertTrue(inspector.validate(MediaJobType.TRIM, file.absolutePath).isValid)
            assertTrue(inspector.validate(MediaJobType.COMPRESS, file.absolutePath).isValid)
        }

    @Test
    fun rotationMetadata_isPreservedByInspection() =
        withFixture("h264_aac_rotation_90.mp4") { file ->
            val inspection = inspector.inspect(file.absolutePath)
            val normalizedRotation = ((requireNotNull(inspection.rotationDegrees) % 360) + 360) % 360
            // FFmpeg records +90 in the fixture manifest while Android's retriever reports
            // the equivalent display matrix as 270. Preserve the semantic quarter-turn
            // instead of requiring one tool's sign convention.
            assertTrue(
                "expected quarter-turn rotation, got ${inspection.rotationDegrees}",
                normalizedRotation == 90 || normalizedRotation == 270,
            )
            val video = inspection.tracks.single { it.mimeType.startsWith("video/") }
            assertEquals(640, video.width)
            assertEquals(360, video.height)
            assertEquals(360 to 640, video.height to video.width)
        }

    @Test
    fun truncatedFastStartMp4_isRejectedByEndCoverageCheck() =
        withFixture("truncated.mp4") { file ->
            val validation = inspector.validate(MediaJobType.TRIM, file.absolutePath)
            assertFalse(validation.isValid)
            assertNotNull(validation.reason)
        }

    @Test
    fun corruptAndZeroByteOutputs_areRejected() {
        withFixture("corrupt_header.mp4") { file ->
            assertFalse(inspector.validate(MediaJobType.TRIM, file.absolutePath).isValid)
        }
        withFixture("zero_byte.bin") { file ->
            assertFalse(inspector.validate(MediaJobType.TRIM, file.absolutePath).isValid)
        }
    }

    @Test
    fun wrongContainerAndExtraAudioTracks_areRejectedForOperation() {
        withFixture("aac_audio_only_44100.m4a") { file ->
            assertFalse(inspector.validate(MediaJobType.EXTRACT_AUDIO, file.absolutePath).isValid)
        }
        withFixture("h264_two_audio_tracks.mp4") { file ->
            assertFalse(inspector.validate(MediaJobType.TRIM, file.absolutePath).isValid)
        }
    }

    private fun withFixture(name: String, block: (File) -> Unit) {
        val instrumentationContext = InstrumentationRegistry.getInstrumentation().context
        val file = File.createTempFile("phase0-", "-$name", instrumentationContext.cacheDir)
        try {
            instrumentationContext.assets.open("media/$name").use { input ->
                file.outputStream().use { output -> input.copyTo(output) }
            }
            block(file)
        } finally {
            file.delete()
        }
    }
}
