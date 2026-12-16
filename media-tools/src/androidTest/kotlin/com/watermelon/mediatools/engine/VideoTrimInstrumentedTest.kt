package com.watermelon.mediatools.engine

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.watermelon.mediatools.job.MediaConversionClassification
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class VideoTrimInstrumentedTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val targetContext = instrumentation.targetContext
    private val inspector = MediaOutputInspector()

    private class RetainingOutputStore(
        private val stagingRoot: File,
    ) : MediaJobOutputStore {
        val published = CopyOnWriteArrayList<String>()
        val deletedStaging = CopyOnWriteArrayList<String>()
        val rolledBack = CopyOnWriteArrayList<Uri>()

        override fun stagingPathFor(type: MediaJobType, displayName: String): String {
            stagingRoot.mkdirs()
            return File(stagingRoot, "trim-$displayName").absolutePath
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
            File(stagingPath).delete()
        }
    }

    private data class TrimRun(
        val job: MediaJob,
        val inspection: MediaOutputInspection?,
        val outputFile: File?,
    )

    @Test
    fun t1_keyframeAligned_recordsActualConversionAndPreservesCodecs() =
        withFixture("h264_aac_short_gop.mp4") { source ->
            val run = runTrim(
                source = source,
                originalDisplayName = "aligned.mp4",
                startMs = 500L,
                endMs = 2_000L,
                startIsVerifiedKeyframe = true,
            )

            val completed = assertCompleted(run.job)
            val inspection = requireNotNull(run.inspection)
            assertEquals("video/mp4", inspection.containerMimeType)
            assertEquals("video/avc", inspection.videoTrack().mimeType)
            assertEquals("audio/mp4a-latm", inspection.audioTracks().single().mimeType)
            assertDurationNear(1_500L, inspection.durationMs, 250L)
            assertAvSync(inspection)
            assertMeasuredConversion(completed)
            printEvidence("T1", run.job, inspection)
        }

    @Test
    fun t2_nonKeyframeStart_doesNotClaimVerifiedKeyframeAndRecordsConversion() =
        withFixture("h264_aac_long_gop.mp4") { source ->
            val run = runTrim(
                source = source,
                originalDisplayName = "non-keyframe.mp4",
                startMs = 700L,
                endMs = 2_200L,
                startIsVerifiedKeyframe = false,
            )

            val completed = assertCompleted(run.job)
            val inspection = requireNotNull(run.inspection)
            assertDurationNear(1_500L, inspection.durationMs, 350L)
            assertAvSync(inspection)
            assertMeasuredConversion(completed)
            printEvidence("T2", run.job, inspection)
        }

    @Test
    fun t3_shorterThanOneGop_producesSanePlayableClip() =
        withFixture("h264_aac_long_gop.mp4") { source ->
            val run = runTrim(
                source = source,
                originalDisplayName = "short.mp4",
                startMs = 1_000L,
                endMs = 1_400L,
                startIsVerifiedKeyframe = false,
            )

            val completed = assertCompleted(run.job)
            val inspection = requireNotNull(run.inspection)
            assertTrue("short trim duration must be positive", (inspection.durationMs ?: 0L) > 0L)
            assertTrue(
                "short trim unexpectedly expanded: ${inspection.durationMs}ms",
                requireNotNull(inspection.durationMs) <= 900L,
            )
            assertMeasuredConversion(completed)
            printEvidence("T3", run.job, inspection)
        }

    @Test
    fun t4_rotation_preservesDisplayOrientationSemantics() =
        withFixture("h264_aac_rotation_90.mp4") { source ->
            val sourceInspection = inspector.inspect(source.absolutePath)
            val run = runTrim(
                source = source,
                originalDisplayName = "rotation.mp4",
                startMs = 0L,
                endMs = 1_500L,
                startIsVerifiedKeyframe = true,
            )

            assertCompleted(run.job)
            val output = requireNotNull(run.inspection)
            assertEquals(displayDimensions(sourceInspection), displayDimensions(output))
            assertAvSync(output)
            printEvidence("T4", run.job, output)
        }

    @Test
    fun t5_vfr_preservesPlayableTimingAndRecordsOutputRate() =
        withFixture("h264_aac_vfr.mp4") { source ->
            val run = runTrim(
                source = source,
                originalDisplayName = "vfr.mp4",
                startMs = 0L,
                endMs = 2_000L,
                startIsVerifiedKeyframe = true,
            )

            assertCompleted(run.job)
            val output = requireNotNull(run.inspection)
            assertDurationNear(2_000L, output.durationMs, 350L)
            assertTrue((output.videoTrack().frameRate ?: 0.0) > 0.0)
            assertAvSync(output)
            printEvidence("T5", run.job, output)
        }

    @Test
    fun t6_multipleAudioTracks_recordsCurrentTransformerPreservationBehavior() =
        withFixture("h264_two_audio_tracks.mp4") { source ->
            val run = runTrim(
                source = source,
                originalDisplayName = "two-audio.mp4",
                startMs = 0L,
                endMs = 1_500L,
                startIsVerifiedKeyframe = true,
            )

            assertCompleted(run.job)
            val output = requireNotNull(run.inspection)
            // Phase 0 records the current Media3 behavior: the export is a single video plus
            // at most one audio track. The fixture itself contains two source audio tracks.
            assertEquals(1, output.audioTracks().size)
            printEvidence("T6", run.job, output)
        }

    @Test
    fun t7_noAudioSource_remainsVideoOnly() =
        withFixture("h264_no_audio.mp4") { source ->
            val run = runTrim(
                source = source,
                originalDisplayName = "no-audio.mp4",
                startMs = 0L,
                endMs = 1_500L,
                startIsVerifiedKeyframe = true,
            )

            assertCompleted(run.job)
            val output = requireNotNull(run.inspection)
            assertTrue(output.audioTracks().isEmpty())
            assertEquals("video/avc", output.videoTrack().mimeType)
            printEvidence("T7", run.job, output)
        }

    @Test
    fun t8_corruptSource_failsSafelyWithoutPublishedOutput() =
        withFixture("corrupt_header.mp4") { source ->
            val store = RetainingOutputStore(stagingRoot())
            val manager = manager(store)
            val sourceHashBefore = sha256(source)
            var jobId: String? = null

            instrumentation.runOnMainSync {
                jobId = manager.trim(
                    inputUri = Uri.fromFile(source).toString(),
                    originalDisplayName = "corrupt.mp4",
                    startMs = 0L,
                    endMs = 500L,
                    startIsVerifiedKeyframe = false,
                )
            }

            val job = awaitTerminal(manager, requireNotNull(jobId))
            assertTrue(job.state is MediaJobState.Failed)
            assertTrue(store.published.isEmpty())
            assertEquals(sourceHashBefore, sha256(source))
            assertFalse(File(job.outputPath).exists())
        }

    @Test
    fun cancellationImmediatelyAfterTransformerStart_leavesNoSuccessfulOutput() =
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
                jobId = manager.trim(
                    inputUri = Uri.fromFile(source).toString(),
                    originalDisplayName = "cancelled.mp4",
                    startMs = 0L,
                    endMs = 800L,
                    startIsVerifiedKeyframe = true,
                )
            }

            val job = awaitTerminal(manager, requireNotNull(jobId))
            assertTrue(job.state is MediaJobState.Cancelled)
            assertTrue(store.published.isEmpty())
            assertEquals(sourceHashBefore, sha256(source))
            assertFalse(File(job.outputPath).exists())
        }

    private fun stagingRoot(): File {
        val created = File.createTempFile("phase0-trim-staging-", "", targetContext.cacheDir)
        created.delete()
        created.mkdirs()
        return created
    }

    /**
     * Production composition for the Android backend, with an injectable Phase 0 observation
     * seam. The job manager keeps publication ownership; the engine only writes staging.
     */
    private fun manager(
        store: MediaJobOutputStore,
        hooks: AndroidMediaEngine.Hooks = AndroidMediaEngine.Hooks(),
    ): MediaJobManager {
        val engine = AndroidMediaEngine(targetContext, hooks = hooks)
        val registry = com.watermelon.mediatools.engine.MediaEngineRegistry(listOf(engine))
        return MediaJobManager(
            outputFileStore = store,
            appContext = null,
            engineRegistry = registry,
            engineSelector = com.watermelon.mediatools.engine.MediaEngineSelector(registry),
            outputDurationReader = com.watermelon.mediatools.job.AndroidMediaOutputDurationReader(),
        )
    }

    private fun runTrim(
        source: File,
        originalDisplayName: String,
        startMs: Long,
        endMs: Long,
        startIsVerifiedKeyframe: Boolean,
    ): TrimRun {
        val sourceHashBefore = sha256(source)
        val store = RetainingOutputStore(stagingRoot())
        val manager = manager(store)
        var jobId: String? = null

        instrumentation.runOnMainSync {
            jobId = manager.trim(
                inputUri = Uri.fromFile(source).toString(),
                originalDisplayName = originalDisplayName,
                startMs = startMs,
                endMs = endMs,
                startIsVerifiedKeyframe = startIsVerifiedKeyframe,
            )
        }

        val job = awaitTerminal(manager, requireNotNull(jobId))
        assertEquals(sourceHashBefore, sha256(source))
        val outputFile = File(job.outputPath)
        val inspection = if (outputFile.isFile && outputFile.length() > 0L) {
            inspector.inspect(outputFile.absolutePath)
        } else {
            null
        }

        try {
            return TrimRun(job, inspection, outputFile.takeIf { it.exists() })
        } finally {
            // The retaining test store intentionally leaves successful staging bytes in place
            // so this test can inspect them. Remove them only after the inspection is captured.
            outputFile.delete()
            outputFile.parentFile?.let { dir -> if (dir.list()?.isEmpty() == true) dir.delete() }
        }
    }

    private fun awaitTerminal(manager: MediaJobManager, id: String): MediaJob = runBlocking {
        withTimeout(60_000L) {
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

    private fun assertCompleted(job: MediaJob): MediaJobState.Completed {
        val state = job.state
        assertTrue("expected Completed, got $state", state is MediaJobState.Completed)
        return state as MediaJobState.Completed
    }

    private fun assertMeasuredConversion(completed: MediaJobState.Completed) {
        val evidence = completed.transformEvidence
        assertNotNull("Transformer completion must carry ExportResult evidence", evidence)
        assertTrue(
            "valid export must not have UNKNOWN conversion evidence: ${evidence?.classification}",
            evidence?.classification in setOf(
                MediaConversionClassification.TRANSMUX,
                MediaConversionClassification.TRANSCODE,
                MediaConversionClassification.MIXED,
            ),
        )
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

    private fun assertAvSync(inspection: MediaOutputInspection) {
        val audio = inspection.audioTracks().singleOrNull() ?: return
        val video = inspection.videoTrack()
        val audioEndUs = audio.lastSampleTimeUs ?: audio.durationUs
        val videoEndUs = video.lastSampleTimeUs ?: video.durationUs
        requireNotNull(audioEndUs)
        requireNotNull(videoEndUs)
        assertTrue(
            "A/V end timestamps drifted: audio=$audioEndUs us video=$videoEndUs us",
            abs(audioEndUs - videoEndUs) <= 250_000L,
        )
    }

    private fun assertDurationNear(expectedMs: Long, actualMs: Long?, toleranceMs: Long) {
        val actual = requireNotNull(actualMs)
        assertTrue(
            "expected approximately $expectedMs ms, actual=$actual ms tolerance=$toleranceMs ms",
            abs(expectedMs - actual) <= toleranceMs,
        )
    }

    private fun printEvidence(label: String, job: MediaJob, inspection: MediaOutputInspection) {
        val completed = job.state as MediaJobState.Completed
        val video = inspection.videoTrack()
        val audio = inspection.audioTracks()
        println(
            "PHASE0_TRIM_EVIDENCE label=$label " +
                "requested=${job.requestedStartMs}-${job.requestedEndMs} " +
                "actualRange=${completed.actualTrimRangeMs} " +
                "durationMs=${inspection.durationMs} " +
                "videoMime=${video.mimeType} audioMimes=${audio.map { it.mimeType }} " +
                "resolution=${video.width}x${video.height} frameRate=${video.frameRate} " +
                "rotation=${inspection.rotationDegrees} classification=${completed.transformEvidence?.classification} " +
                "audioProcess=${completed.transformEvidence?.audioConversionProcess} " +
                "videoProcess=${completed.transformEvidence?.videoConversionProcess} " +
                "audioEncoder=${completed.transformEvidence?.audioEncoderName} " +
                "videoEncoder=${completed.transformEvidence?.videoEncoderName}"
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
        val file = File.createTempFile("phase0-trim-input-", "-$name", targetContext.cacheDir)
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
