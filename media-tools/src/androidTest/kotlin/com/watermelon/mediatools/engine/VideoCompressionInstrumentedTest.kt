package com.watermelon.mediatools.engine

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.watermelon.mediatools.job.MediaConversionClassification
import com.watermelon.mediatools.job.MediaFailureCategory
import com.watermelon.mediatools.job.MediaJob
import com.watermelon.mediatools.job.MediaJobManager
import com.watermelon.mediatools.job.MediaJobState
import com.watermelon.mediatools.job.MediaJobType
import com.watermelon.mediatools.output.MediaJobOutputStore
import com.watermelon.mediatools.output.MediaOutputInspection
import com.watermelon.mediatools.output.MediaOutputInspector
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class VideoCompressionInstrumentedTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val targetContext = instrumentation.targetContext
    private val inspector = MediaOutputInspector()

    private class RetainingOutputStore(
        private val stagingRoot: File,
        private val retainDeletedStaging: Boolean = false,
    ) : MediaJobOutputStore {
        val published = CopyOnWriteArrayList<String>()
        val deletedStaging = CopyOnWriteArrayList<String>()
        val rolledBack = CopyOnWriteArrayList<Uri>()

        override fun stagingPathFor(type: MediaJobType, displayName: String): String {
            stagingRoot.mkdirs()
            return File(stagingRoot, "compress-$displayName").absolutePath
        }

        override fun publish(
            type: MediaJobType,
            stagingPath: String,
            displayName: String,
        ): Uri {
            published += stagingPath
            return Uri.parse("content://watermelon-phase0/$displayName")
        }

        override fun rollbackPublished(uri: Uri) {
            rolledBack += uri
        }

        override fun deleteStaging(stagingPath: String) {
            deletedStaging += stagingPath
            if (!retainDeletedStaging) {
                File(stagingPath).delete()
            }
        }
    }

    private data class CompressionRun(
        val job: MediaJob,
        val inspection: MediaOutputInspection?,
        val outputBytes: Long,
    )

    @Test
    fun c1_lowerResolutionSource_isNotUpscaledByShareReadyPreset() =
        withFixture("h264_aac_320x180_60.mp4") { source ->
            // Use an existing preset whose requested bitrate is below this fixture's source
            // bitrate, so C1 isolates resize behavior instead of intentionally triggering C9.
            val run = runPreset(
                source,
                CompressionPreset.SHARE_READY,
                retainRejectedOutput = true,
            )
            val completed = assertSizePolicyOutcome(
                sourceBytes = source.length(),
                run = run,
            )
            val output = requireNotNull(run.inspection)
            val video = output.videoTrack()

            assertEquals(320, video.width)
            assertEquals(180, video.height)
            assertCodecContract(output)
            completed?.let(::assertMeasuredConversion)
            printEvidence("C1", source, run)
        }

    @Test
    fun c2_1080pToSmallFile_downscalesShortSideTo480() =
        withFixture("h264_aac_1080p_30.mp4") { source ->
            val run = runPreset(source, CompressionPreset.SMALL_FILE)
            val completed = assertCompleted(run.job)
            val output = requireNotNull(run.inspection)
            val video = output.videoTrack()

            assertEquals(480, minOf(requireNotNull(video.width), requireNotNull(video.height)))
            assertCodecContract(output)
            assertMeasuredConversion(completed)
            printEvidence("C2", source, run)
        }

    @Test
    fun c3_portraitSource_preservesPortraitOrientation() =
        withFixture("h264_aac_portrait_360x640.mp4") { source ->
            val sourceInspection = inspector.inspect(source.absolutePath)
            // SHARE_READY keeps this test focused on portrait/orientation semantics:
            // the source is already only 360 px on its short side, and the lower bitrate
            // avoids intentionally tripping the separate C9 oversized-output policy.
            val run = runPreset(
                source,
                CompressionPreset.SHARE_READY,
                retainRejectedOutput = true,
            )
            val completed = assertSizePolicyOutcome(
                sourceBytes = source.length(),
                run = run,
            )
            val output = requireNotNull(run.inspection)

            assertEquals(displayDimensions(sourceInspection), displayDimensions(output))
            assertTrue(
                "portrait display orientation was lost",
                displayDimensions(output).second > displayDimensions(output).first,
            )
            assertCodecContract(output)
            completed?.let(::assertMeasuredConversion)
            printEvidence("C3", source, run)
        }

    @Test
    fun c4_targetSize_recordsAbsoluteAndPercentageErrorWithinAcceptedOvershoot() =
        withFixture("h264_aac_720p_30.mp4") { source ->
            val targetBytes = 1L * 1024L * 1024L
            val run = runTargetSize(
                source,
                targetSizeMb = 1,
                retainRejectedOutput = true,
            )
            val completed = assertSizePolicyOutcome(
                sourceBytes = source.length(),
                targetBytes = targetBytes,
                run = run,
            )
            val output = requireNotNull(run.inspection)
            val absoluteError = abs(run.outputBytes - targetBytes)
            val percentageError = absoluteError.toDouble() * 100.0 / targetBytes.toDouble()

            assertCodecContract(output)
            completed?.let(::assertMeasuredConversion)
            println(
                "PHASE0_COMPRESS_TARGET_EVIDENCE targetBytes=$targetBytes actualBytes=${run.outputBytes} " +
                    "absoluteError=$absoluteError percentageError=$percentageError " +
                    "terminal=${run.job.state::class.simpleName}",
            )
            printEvidence("C4", source, run)
        }

    @Test
    fun everyDeclaredPreset_producesInspectableH264AacOutputOnSupportedEmulator() =
        // This 1080p synthetic source is intentionally higher bitrate than BEST_QUALITY,
        // so all four presets can exercise their codec/size contract without C9 rejecting
        // a legitimately non-reducing request before the preset itself is observed.
        withFixture("h264_aac_1080p_30.mp4") { source ->
            CompressionPreset.entries.forEach { preset ->
                val run = runPreset(source, preset)
                val completed = assertCompleted(run.job)
                val output = requireNotNull(run.inspection)
                assertCodecContract(output)
                assertMeasuredConversion(completed)
                printEvidence("PRESET_${preset.name}", source, run)
            }
        }

    @Test
    fun c7_cancellationImmediatelyAfterTransformerStart_leavesNoCompleteOutput() =
        withFixture("h264_aac_1080p_30.mp4") { source ->
            val sourceHashBefore = sha256(source)
            val store = RetainingOutputStore(stagingRoot())
            var managerRef: MediaJobManager? = null
            val engine = AndroidMediaEngine(
                targetContext,
                hooks = AndroidMediaEngine.Hooks(
                    afterTransformerStart = { id -> managerRef?.cancel(id) },
                ),
            )
            val registry = com.watermelon.mediatools.engine.MediaEngineRegistry(listOf(engine))
            val manager = MediaJobManager(
                outputFileStore = store,
                appContext = null,
                engineRegistry = registry,
                engineSelector = com.watermelon.mediatools.engine.MediaEngineSelector(registry),
            )
            managerRef = manager
            var jobId: String? = null

            instrumentation.runOnMainSync {
                jobId = manager.compress(
                    inputUri = Uri.fromFile(source).toString(),
                    originalDisplayName = "cancelled-compress.mp4",
                    preset = CompressionPreset.SMALL_FILE,
                )
            }

            val job = awaitTerminal(manager, requireNotNull(jobId))
            assertTrue(job.state is MediaJobState.Cancelled)
            assertTrue(store.published.isEmpty())
            assertEquals(sourceHashBefore, sha256(source))
            assertTrue(
                "cancelled compression left a staging file: ${job.outputPath}",
                !File(job.outputPath).exists(),
            )
        }

    private fun stagingRoot(): File {
        val created = File.createTempFile("phase0-compress-staging-", "", targetContext.cacheDir)
        created.delete()
        created.mkdirs()
        return created
    }

    /**
     * Production composition for the Android backend. The manager owns publication; the
     * engine only writes the staging file this test inspects afterwards.
     */
    private fun manager(store: MediaJobOutputStore): MediaJobManager {
        val engine = AndroidMediaEngine(targetContext)
        val registry = com.watermelon.mediatools.engine.MediaEngineRegistry(listOf(engine))
        return MediaJobManager(
            outputFileStore = store,
            appContext = null,
            engineRegistry = registry,
            engineSelector = com.watermelon.mediatools.engine.MediaEngineSelector(registry),
        )
    }

    private fun runPreset(
        source: File,
        preset: CompressionPreset,
        retainRejectedOutput: Boolean = false,
    ): CompressionRun =
        runCompression(source, retainRejectedOutput) { manager, uri ->
            manager.compress(
                inputUri = uri.toString(),
                originalDisplayName = source.name,
                preset = preset,
            )
        }

    private fun runTargetSize(
        source: File,
        targetSizeMb: Int,
        retainRejectedOutput: Boolean = false,
    ): CompressionRun =
        runCompression(source, retainRejectedOutput) { manager, uri ->
            manager.compressToTargetSize(
                inputUri = uri.toString(),
                originalDisplayName = source.name,
                targetSizeMb = targetSizeMb,
            )
        }

    private fun runCompression(
        source: File,
        retainRejectedOutput: Boolean = false,
        starter: (MediaJobManager, Uri) -> String,
    ): CompressionRun {
        val sourceHashBefore = sha256(source)
        val store = RetainingOutputStore(stagingRoot(), retainDeletedStaging = retainRejectedOutput)
        val manager = manager(store)
        var jobId: String? = null

        instrumentation.runOnMainSync {
            jobId = starter(manager, Uri.fromFile(source))
        }

        val job = awaitTerminal(manager, requireNotNull(jobId))
        assertEquals(sourceHashBefore, sha256(source))
        val outputFile = File(job.outputPath)
        val outputBytes = if (outputFile.isFile) outputFile.length() else 0L
        val inspection = if (outputBytes > 0L) inspector.inspect(outputFile.absolutePath) else null

        try {
            return CompressionRun(job, inspection, outputBytes)
        } finally {
            outputFile.delete()
            outputFile.parentFile?.let { dir -> if (dir.list()?.isEmpty() == true) dir.delete() }
        }
    }

    private fun awaitTerminal(manager: MediaJobManager, id: String): MediaJob = runBlocking {
        withTimeout(120_000L) {
            manager.jobs
                .map { jobs -> jobs.firstOrNull { it.id == id } }
                .filterNotNull()
                .first { job ->
                    job.state is MediaJobState.Completed ||
                        job.state is MediaJobState.Failed ||
                        job.state is MediaJobState.Cancelled
                }
        }
    }

    private fun assertSizePolicyOutcome(
        sourceBytes: Long,
        run: CompressionRun,
        targetBytes: Long? = null,
    ): MediaJobState.Completed? {
        val targetUpperBound = targetBytes?.let { (it * 1.05).toLong() }
        val shouldReject =
            run.outputBytes <= 0L ||
                run.outputBytes >= sourceBytes ||
                (targetUpperBound != null && run.outputBytes > targetUpperBound)

        return if (shouldReject) {
            val failed = run.job.state as? MediaJobState.Failed
            assertNotNull(
                "size policy should reject outputBytes=${run.outputBytes} sourceBytes=$sourceBytes " +
                    "targetBytes=$targetBytes, got ${run.job.state}",
                failed,
            )
            assertEquals(
                MediaFailureCategory.OUTPUT_VALIDATION_FAILED,
                requireNotNull(failed).category,
            )
            null
        } else {
            assertCompleted(run.job)
        }
    }

    private fun assertCompleted(job: MediaJob): MediaJobState.Completed {
        val state = job.state
        assertTrue("expected Completed, got $state", state is MediaJobState.Completed)
        return state as MediaJobState.Completed
    }

    private fun assertMeasuredConversion(completed: MediaJobState.Completed) {
        val evidence = completed.transformEvidence
        assertNotNull(evidence)
        assertTrue(
            "compression must record a measured conversion path",
            evidence?.classification in setOf(
                MediaConversionClassification.TRANSCODE,
                MediaConversionClassification.MIXED,
            ),
        )
        assertNotNull("video encoder identity must be reported for compression", evidence?.videoEncoderName)
    }

    private fun assertCodecContract(inspection: MediaOutputInspection) {
        assertEquals("video/mp4", inspection.containerMimeType)
        assertEquals("video/avc", inspection.videoTrack().mimeType)
        assertTrue(
            "compressed output has unexpected audio track count",
            inspection.audioTracks().size <= 1,
        )
        inspection.audioTracks().singleOrNull()?.let { audio ->
            assertEquals("audio/mp4a-latm", audio.mimeType)
        }
        assertTrue("compressed output is empty", inspection.fileSizeBytes > 0L)
    }

    private fun MediaOutputInspection.videoTrack() =
        tracks.single { it.mimeType.startsWith("video/") }

    private fun MediaOutputInspection.audioTracks() =
        tracks.filter { it.mimeType.startsWith("audio/") }

    private fun displayDimensions(inspection: MediaOutputInspection): Pair<Int, Int> {
        val video = inspection.videoTrack()
        val width = requireNotNull(video.width)
        val height = requireNotNull(video.height)
        val rotation = ((inspection.rotationDegrees ?: 0) % 360 + 360) % 360
        return if (rotation == 90 || rotation == 270) height to width else width to height
    }

    private fun printEvidence(label: String, source: File, run: CompressionRun) {
        val completed = run.job.state as? MediaJobState.Completed
        val failed = run.job.state as? MediaJobState.Failed
        val inspection = requireNotNull(run.inspection)
        val video = inspection.videoTrack()
        val audio = inspection.audioTracks().singleOrNull()
        println(
            "PHASE0_COMPRESS_EVIDENCE label=$label inputBytes=${source.length()} " +
                "outputBytes=${run.outputBytes} ratio=${run.outputBytes.toDouble() / source.length()} " +
                "durationMs=${inspection.durationMs} resolution=${video.width}x${video.height} " +
                "rotation=${inspection.rotationDegrees} videoMime=${video.mimeType} " +
                "audioMime=${audio?.mimeType} videoBitrate=${video.bitrateBps} " +
                "audioBitrate=${audio?.bitrateBps} terminal=${run.job.state::class.simpleName} " +
                "failureCategory=${failed?.category} " +
                "classification=${completed?.transformEvidence?.classification} " +
                "videoEncoder=${completed?.transformEvidence?.videoEncoderName} " +
                "audioEncoder=${completed?.transformEvidence?.audioEncoderName}"
        )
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

    private fun withFixture(name: String, block: (File) -> Unit) {
        val file = File.createTempFile("phase0-compress-input-", "-$name", targetContext.cacheDir)
        try {
            instrumentation.context.assets.open("media/$name").use { input ->
                file.outputStream().use { output -> input.copyTo(output) }
            }
            block(file)
        } finally {
            file.delete()
        }
    }
}
