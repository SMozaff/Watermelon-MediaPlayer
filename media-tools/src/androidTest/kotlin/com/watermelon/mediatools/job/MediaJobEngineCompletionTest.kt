package com.watermelon.mediatools.job

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.watermelon.mediatools.engine.CompressionPreset
import com.watermelon.mediatools.engine.EngineCapability
import com.watermelon.mediatools.engine.EngineSelectionReason
import com.watermelon.mediatools.engine.MediaCodecInfo
import com.watermelon.mediatools.engine.MediaEngineEvent
import com.watermelon.mediatools.engine.MediaEngineEventSink
import com.watermelon.mediatools.engine.MediaEngineId
import com.watermelon.mediatools.engine.MediaEnginePhase
import com.watermelon.mediatools.engine.MediaEngineRegistry
import com.watermelon.mediatools.engine.MediaEngineSelector
import com.watermelon.mediatools.engine.MediaOperation
import com.watermelon.mediatools.engine.MediaProcessingPath
import com.watermelon.mediatools.engine.MediaStagingOutput
import com.watermelon.mediatools.engine.MediaWorkRequest
import com.watermelon.mediatools.output.MediaJobOutputStore
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Phase 1 integration evidence for the *publishing* half of the job manager.
 *
 * These tests need a real `android.net.Uri` and real staging files, which is why they are
 * instrumentation tests: the store is still a deterministic fake, but the manager's
 * validation, publication-ownership and exactly-one-terminal-outcome logic is the production
 * code path.
 */
@RunWith(AndroidJUnit4::class)
class MediaJobEngineCompletionTest {

    private val cacheDir: File = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir

    private class FakeEngine(
        private val bytes: Int = 128,
        private val emitProgress: Boolean = false,
    ) : com.watermelon.mediatools.engine.MediaEngine {
        override val id = MediaEngineId.ANDROID_SYSTEM

        val executed = CopyOnWriteArrayList<MediaWorkRequest>()

        override suspend fun evaluate(request: MediaWorkRequest): EngineCapability =
            EngineCapability.supported("test")

        override suspend fun execute(
            request: MediaWorkRequest,
            events: MediaEngineEventSink,
        ): com.watermelon.mediatools.engine.MediaEngineResult {
            executed += request
            val file = File(request.stagingDestination)
            file.parentFile?.mkdirs()
            file.writeBytes(ByteArray(bytes))
            if (emitProgress) {
                events.emit(MediaEngineEvent.Progress(MediaEnginePhase.PROCESSING, percent = 37))
            }
            return com.watermelon.mediatools.engine.MediaEngineResult(
                engineId = id,
                operation = request.operation,
                stagingOutput = MediaStagingOutput(file.absolutePath, file.length()),
                processingPath = MediaProcessingPath.MIXED,
                codecInfo = MediaCodecInfo(
                    videoMimeType = "video/avc",
                    audioMimeType = "audio/mp4a-latm",
                    videoEncoderName = "fake.avc.encoder",
                ),
                sourceSizeBytes = 4L * 1024L * 1024L,
            )
        }
    }

    private class FakeStore(private val stagingRoot: File) : MediaJobOutputStore {
        val published = CopyOnWriteArrayList<String>()

        override fun stagingPathFor(type: MediaJobType, displayName: String): String {
            stagingRoot.mkdirs()
            return File(stagingRoot, "complete-$displayName").absolutePath
        }

        override fun publish(type: MediaJobType, stagingPath: String, displayName: String): Uri {
            published += stagingPath
            return Uri.parse("content://watermelon/engine-test/$type/$displayName")
        }

        override fun rollbackPublished(uri: Uri) = Unit

        override fun deleteStaging(stagingPath: String) {
            File(stagingPath).delete()
        }
    }

    private fun manager(
        store: FakeStore,
        engine: FakeEngine,
        durationMs: Long? = null,
    ): MediaJobManager {
        val registry = MediaEngineRegistry(listOf(engine))
        return MediaJobManager(
            outputFileStore = store,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            appContext = null,
            engineRegistry = registry,
            engineSelector = MediaEngineSelector(registry),
            outputDurationReader = MediaOutputDurationReader { durationMs },
        )
    }

    private fun awaitTerminal(manager: MediaJobManager, id: String): MediaJob = runBlocking {
        withTimeout(20_000L) {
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

    @Test
    fun successfulExtraction_publishesExactlyOnceAndCompletes() {
        val store = FakeStore(cacheDir)
        val engine = FakeEngine(emitProgress = true)
        val jobs = manager(store, engine)

        val id = jobs.extractAudio("content://watermelon/video/1", "clip.mp4", bitrateKbps = 128)
        val job = awaitTerminal(jobs, id)

        val completed = job.state as? MediaJobState.Completed
        assertNotNull("expected Completed, got ${job.state}", completed)
        assertTrue(completed!!.outputUri.startsWith("content://watermelon/engine-test/EXTRACT_AUDIO/"))
        assertFalse("audio extraction never replaces the source", completed.awaitingOriginalFileDecision)
        assertEquals(MediaEngineId.ANDROID_SYSTEM, job.effectiveEngineId)
        assertEquals(EngineSelectionReason.AUTO_PREFERRED_STABLE_ANDROID, job.selectionReason)
        assertEquals(MediaProcessingPath.MIXED, job.processingPath)
        assertEquals("fake.avc.encoder", job.codecInfo?.videoEncoderName)
        assertEquals(37, job.progressPercent)
        assertEquals(listOf(job.outputPath), store.published.toList())

        val entry = runBlocking { withTimeout(10_000L) { jobs.history.first { it.isNotEmpty() }.single() } }
        assertEquals(MediaJobTerminalState.COMPLETED, entry.terminalState)
        assertEquals(completed.outputUri, entry.outputUri)
        assertEquals("auto", entry.requestedEnginePreference)
        assertEquals("android_system", entry.effectiveEngineId)
        assertEquals("mixed", entry.processingPath)
        assertEquals("auto_preferred_stable_android", entry.selectionReason)
        assertEquals("video/avc", entry.codecInfo?.videoMimeType)
    }

    @Test
    fun trimCompletion_recordsMeasuredRangeAndAsksAboutTheOriginal() {
        val store = FakeStore(cacheDir)
        val engine = FakeEngine()
        val jobs = manager(store, engine, durationMs = 1_500L)

        val id = jobs.trim(
            inputUri = "content://watermelon/video/2",
            originalDisplayName = "clip.mp4",
            startMs = 1_000L,
            endMs = 2_500L,
            durationMs = 30_000L,
        )
        val job = awaitTerminal(jobs, id)

        val completed = job.state as? MediaJobState.Completed
        assertNotNull("expected Completed, got ${job.state}", completed)
        assertTrue(completed!!.awaitingOriginalFileDecision)
        assertEquals(1_000L to 2_500L, completed.actualTrimRangeMs)
        assertEquals(MediaOperation.TRIM, engine.executed.single().operation)
    }

    @Test
    fun compressCompletion_reportsTheStagedOutputSize() {
        val store = FakeStore(cacheDir)
        val engine = FakeEngine(bytes = 2_048)
        val jobs = manager(store, engine)

        val id = jobs.compress(
            inputUri = "content://watermelon/video/3",
            originalDisplayName = "clip.mp4",
            preset = CompressionPreset.SMALL_FILE,
        )
        val completed = awaitTerminal(jobs, id).state as? MediaJobState.Completed

        assertNotNull("expected Completed", completed)
        assertEquals(2_048L, completed!!.outputSizeBytes)
        assertTrue(completed.awaitingOriginalFileDecision)
    }

    @Test
    fun targetSizeCompressionWithinTolerance_completes() {
        val store = FakeStore(cacheDir)
        val engine = FakeEngine(bytes = 1_000_000)
        val jobs = manager(store, engine)

        val id = jobs.compressToTargetSize(
            inputUri = "content://watermelon/video/4",
            originalDisplayName = "clip.mp4",
            targetSizeMb = 1,
            durationMs = 20_000L,
        )

        val completed = awaitTerminal(jobs, id).state as? MediaJobState.Completed
        assertNotNull("expected Completed, got ${jobs.jobs.value.single().state}", completed)
        assertEquals(1_000_000L, completed!!.outputSizeBytes)
    }

    @Test
    fun dismissAfterCompletion_removesLiveJobAndHistoryRecord() {
        val store = FakeStore(cacheDir)
        val jobs = manager(store, FakeEngine())

        val id = jobs.extractAudio("content://watermelon/video/5", "clip.mp4")
        awaitTerminal(jobs, id)
        runBlocking { withTimeout(10_000L) { jobs.history.first { it.isNotEmpty() } } }

        jobs.dismiss(id)

        assertTrue(jobs.jobs.value.isEmpty())
        assertTrue(jobs.history.value.isEmpty())
    }
}
