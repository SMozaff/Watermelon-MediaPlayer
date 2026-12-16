package com.watermelon.mediatools.engine

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.watermelon.mediatools.job.MediaFailureCategory
import com.watermelon.mediatools.job.MediaJobType
import com.watermelon.mediatools.job.MediaProcessingException
import com.watermelon.mediatools.output.MediaOutputInspector
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class Mp3ExtractionInstrumentedTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val inspector = MediaOutputInspector()

    @Test
    fun stereoAac48k_extractsValidatedStereoMp3() =
        withFixture("h264_aac_320x180_60.mp4") { source ->
            val output = tempMp3()
            try {
                val result = AudioExtractor(instrumentation.targetContext).extract(
                    inputPath = source.absolutePath,
                    outputPath = output.absolutePath,
                    bitrateKbps = 128,
                )
                val validation = inspector.validate(MediaJobType.EXTRACT_AUDIO, output.absolutePath)
                assertTrue(validation.reason ?: "MP3 validation failed", validation.isValid)

                val audio = validation.inspection!!.tracks.single()
                assertEquals("audio/mpeg", audio.mimeType)
                assertEquals(2, audio.channelCount)
                assertEquals(48_000, audio.sampleRateHz)
                assertTrue(output.length() > 0L)
                assertDurationClose(result.durationUs / 1_000L, validation.inspection.durationMs)
            } finally {
                output.delete()
            }
        }

    @Test
    fun monoAac44k_extractsMonoMp3AtSourceSampleRate() =
        withFixture("h264_aac_mono_44100.mp4") { source ->
            val output = tempMp3()
            try {
                AudioExtractor(instrumentation.targetContext).extract(
                    source.absolutePath,
                    output.absolutePath,
                )
                val validation = inspector.validate(MediaJobType.EXTRACT_AUDIO, output.absolutePath)
                assertTrue(validation.reason ?: "MP3 validation failed", validation.isValid)
                val audio = validation.inspection!!.tracks.single()
                assertEquals(1, audio.channelCount)
                assertEquals(44_100, audio.sampleRateHz)
            } finally {
                output.delete()
            }
        }

    @Test
    fun stereo44k_preserves44100SampleRate() =
        withFixture("h264_aac_lowfps_5.mp4") { source ->
            val output = tempMp3()
            try {
                AudioExtractor(instrumentation.targetContext).extract(
                    source.absolutePath,
                    output.absolutePath,
                )
                val audio = inspector.inspect(output.absolutePath).tracks.single()
                assertEquals(44_100, audio.sampleRateHz)
                assertEquals(2, audio.channelCount)
            } finally {
                output.delete()
            }
        }

    @Test
    fun multichannelSource_isRejectedWithoutOutput() =
        withFixture("h264_aac_5_1_48000.mp4") { source ->
            val output = tempMp3()
            val error = runCatching {
                AudioExtractor(instrumentation.targetContext).extract(
                    source.absolutePath,
                    output.absolutePath,
                )
            }.exceptionOrNull()

            assertTrue(error is MediaProcessingException)
            assertEquals(
                MediaFailureCategory.UNSUPPORTED_CHANNEL_LAYOUT,
                (error as MediaProcessingException).category,
            )
            assertFalse(output.exists())
        }

    @Test
    fun sourceWithoutAudio_isRejectedWithoutOutput() =
        withFixture("h264_no_audio.mp4") { source ->
            val output = tempMp3()
            val error = runCatching {
                AudioExtractor(instrumentation.targetContext).extract(
                    source.absolutePath,
                    output.absolutePath,
                )
            }.exceptionOrNull()

            assertTrue(error is MediaProcessingException)
            assertEquals(
                MediaFailureCategory.NO_AUDIO_TRACK,
                (error as MediaProcessingException).category,
            )
            assertFalse(output.exists())
        }

    @Test
    fun cancellationAfterDecoderInputQueued_deletesPartialOutput() =
        withFixture("h264_aac_320x180_60.mp4") { source ->
            val output = tempMp3()
            var cancelled = false
            val extractor = AudioExtractor(
                instrumentation.targetContext,
                AudioExtractor.Phase0Hooks(
                    afterInputQueued = { cancelled = true },
                ),
            )

            val error = runCatching {
                extractor.extract(
                    source.absolutePath,
                    output.absolutePath,
                    isCancelled = { cancelled },
                )
            }.exceptionOrNull()

            assertTrue(error is CancellationException)
            assertFalse(output.exists())
        }

    @Test
    fun cancellationImmediatelyBeforeEncoding_deletesPartialOutput() =
        withFixture("h264_aac_320x180_60.mp4") { source ->
            val output = tempMp3()
            var cancelled = false
            val extractor = AudioExtractor(
                instrumentation.targetContext,
                AudioExtractor.Phase0Hooks(
                    beforeEncodeChunk = { cancelled = true },
                ),
            )

            val error = runCatching {
                extractor.extract(
                    source.absolutePath,
                    output.absolutePath,
                    isCancelled = { cancelled },
                )
            }.exceptionOrNull()

            assertTrue(error is CancellationException)
            assertFalse(output.exists())
        }

    @Test
    fun encoderFlush_emitsTailAndKeepsDurationWithinTolerance() =
        withFixture("h264_aac_short_gop.mp4") { source ->
            val output = tempMp3()
            try {
                val result = AudioExtractor(instrumentation.targetContext).extract(
                    source.absolutePath,
                    output.absolutePath,
                )
                val inspection = inspector.inspect(output.absolutePath)
                assertNotNull(inspection.durationMs)
                assertDurationClose(result.durationUs / 1_000L, inspection.durationMs)
                val validation = inspector.validate(MediaJobType.EXTRACT_AUDIO, output.absolutePath)
                assertTrue(validation.reason ?: "flushed MP3 failed validation", validation.isValid)
                assertTrue("flushed MP3 is empty", output.length() > 0L)
            } finally {
                output.delete()
            }
        }

    private fun assertDurationClose(sourceDurationMs: Long, outputDurationMs: Long?) {
        requireNotNull(outputDurationMs)
        assertTrue(
            "source=$sourceDurationMs ms output=$outputDurationMs ms",
            abs(sourceDurationMs - outputDurationMs) <= 200L,
        )
    }

    private fun tempMp3(): File =
        File.createTempFile("phase0-output-", ".mp3", instrumentation.context.cacheDir)

    private fun withFixture(name: String, block: (File) -> Unit) {
        val file = File.createTempFile("phase0-input-", "-$name", instrumentation.context.cacheDir)
        try {
            instrumentation.context.assets.open("media/$name").use { input ->
                file.outputStream().use { output -> input.copyTo(output) }
            }
            val sourceHashBefore = sha256(file)
            block(file)
            assertEquals(sourceHashBefore, sha256(file))
        } finally {
            file.delete()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
