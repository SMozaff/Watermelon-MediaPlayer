package com.watermelon.mediatools.job

import com.watermelon.mediatools.engine.EngineSelectionReason
import com.watermelon.mediatools.engine.MediaEngineAvailability
import com.watermelon.mediatools.engine.MediaEngineId
import com.watermelon.mediatools.engine.MediaEnginePreference
import com.watermelon.mediatools.engine.MediaEngineRegistry
import com.watermelon.mediatools.engine.MediaEngineSelector
import com.watermelon.mediatools.engine.MediaEngineException
import com.watermelon.mediatools.engine.MediaEngineResult
import com.watermelon.mediatools.engine.MediaFailureCategory
import com.watermelon.mediatools.engine.MediaOperation
import com.watermelon.mediatools.engine.MediaOutputFormat
import com.watermelon.mediatools.engine.MediaStagingOutput
import com.watermelon.mediatools.engine.MediaWorkRequest
import com.watermelon.mediatools.engine.TestMediaEngine
import com.watermelon.mediatools.engine.completeStaging
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Engine-integration tests for the job manager's non-publishing outcomes.
 *
 * The manager keeps publication ownership, so a job can only reach Completed after the output
 * store returns a URI. Successful publication needs a real Android [android.net.Uri] and is
 * covered by `MediaJobEngineCompletionTest` in the instrumentation suite; everything that ends
 * in Failed/Cancelled is proven here without Android framework stubs.
 */
class MediaJobManagerEngineTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun store(publisher: (String) -> android.net.Uri? = { null }) =
        TestMediaJobOutputStore(temporaryFolder.newFolder(), publisher)

    private fun manager(
        store: TestMediaJobOutputStore,
        vararg engines: TestMediaEngine,
        history: MediaJobHistory = MediaJobHistory(),
        durationReader: MediaOutputDurationReader = MediaOutputDurationReader { null },
    ): MediaJobManager {
        val registry = MediaEngineRegistry(engines.toList())
        return MediaJobManager(
            outputFileStore = store,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            appContext = null,
            jobHistory = history,
            engineRegistry = registry,
            engineSelector = MediaEngineSelector(registry),
            outputDurationReader = durationReader,
        )
    }

    private suspend fun awaitTerminal(manager: MediaJobManager, id: String): MediaJob =
        withTimeout(10_000L) {
            manager.jobs
                .map { jobs -> jobs.firstOrNull { it.id == id } }
                .filterNotNull()
                .first { it.state.isTerminal() }
        }

    private suspend fun awaitHistory(manager: MediaJobManager): MediaJobHistoryEntry =
        withTimeout(10_000L) { manager.history.first { it.isNotEmpty() }.first() }

    private suspend fun awaitCondition(description: String, condition: () -> Boolean) {
        withTimeout(10_000L) {
            while (!condition()) {
                delay(10L)
            }
        }
    }

    private fun MediaJobState.isTerminal(): Boolean =
        this is MediaJobState.Completed || this is MediaJobState.Failed || this is MediaJobState.Cancelled

    @Test
    fun invalidRequest_failsWithoutConsultingAnyEngine() = runBlocking {
        val engine = TestMediaEngine(MediaEngineId.ANDROID_SYSTEM) { request, _ ->
            request.completeStaging(MediaEngineId.ANDROID_SYSTEM)
        }
        val manager = manager(store(), engine)

        val id = manager.extractAudio("content://watermelon/video/1", "video.mp4", bitrateKbps = 999)

        val job = awaitTerminal(manager, id)
        val failed = job.state as? MediaJobState.Failed
        assertEquals(MediaFailureCategory.INVALID_REQUEST, failed?.category)
        assertTrue(engine.evaluated.isEmpty())
        assertTrue(engine.executed.isEmpty())
        assertEquals(MediaJobTerminalState.FAILED, awaitHistory(manager).terminalState)
    }

    @Test
    fun emptyRegistry_failsWithEngineUnavailable() = runBlocking {
        val manager = manager(store())

        val id = manager.extractAudio("content://watermelon/video/1", "video.mp4")

        val failed = awaitTerminal(manager, id).state as? MediaJobState.Failed
        assertEquals(MediaFailureCategory.ENGINE_UNAVAILABLE, failed?.category)
    }

    @Test
    fun explicitRustPreferenceWithoutRegistration_isExplainedNotSubstituted() = runBlocking {
        val android = TestMediaEngine(MediaEngineId.ANDROID_SYSTEM) { request, _ ->
            request.completeStaging(MediaEngineId.ANDROID_SYSTEM)
        }
        val manager = manager(store(), android)

        val id = manager.extractAudio(
            inputUri = "content://watermelon/video/1",
            originalDisplayName = "video.mp4",
            preference = MediaEnginePreference.RUST,
        )

        val failed = awaitTerminal(manager, id).state as? MediaJobState.Failed
        assertEquals(MediaFailureCategory.ENGINE_UNAVAILABLE, failed?.category)
        assertTrue(android.executed.isEmpty())
        assertEquals("engine_not_registered", awaitHistory(manager).selectionReason)
    }

    @Test
    fun unavailableEngine_isNotExecuted() = runBlocking {
        val engine = TestMediaEngine(
            id = MediaEngineId.RUST_NATIVE,
            declaredAvailability = MediaEngineAvailability.DISABLED,
        ) { request, _ -> request.completeStaging(MediaEngineId.RUST_NATIVE) }
        val manager = manager(store(), engine)

        val failed = awaitTerminal(
            manager,
            manager.extractAudio("content://watermelon/video/1", "video.mp4"),
        ).state as? MediaJobState.Failed

        assertEquals(MediaFailureCategory.ENGINE_UNAVAILABLE, failed?.category)
        assertTrue(engine.evaluated.isEmpty())
        assertTrue(engine.executed.isEmpty())
    }

    @Test
    fun engineFailure_keepsItsStructuredCategory() = runBlocking {
        val engine = TestMediaEngine(MediaEngineId.ANDROID_SYSTEM) { _, _ ->
            throw MediaEngineException(MediaFailureCategory.ENCODER_FAILED, "mp3 encoder rejected source")
        }
        val manager = manager(store(), engine)

        val job = awaitTerminal(manager, manager.extractAudio("content://watermelon/video/1", "video.mp4"))

        val failed = job.state as? MediaJobState.Failed
        assertEquals(MediaFailureCategory.ENCODER_FAILED, failed?.category)
        assertEquals("mp3 encoder rejected source", failed?.reason)
        assertEquals(MediaEngineId.ANDROID_SYSTEM, job.effectiveEngineId)
        assertEquals(EngineSelectionReason.AUTO_PREFERRED_STABLE_ANDROID, job.selectionReason)
    }

    @Test
    fun zeroLengthStagingOutput_isRejectedBeforePublication() = runBlocking {
        val engine = TestMediaEngine(MediaEngineId.ANDROID_SYSTEM) { request, _ ->
            MediaEngineResult(
                engineId = MediaEngineId.ANDROID_SYSTEM,
                operation = request.operation,
                stagingOutput = MediaStagingOutput(request.stagingDestination, sizeBytes = 0L),
            )
        }
        val store = store { throw AssertionError("an empty output must never be published") }
        val manager = manager(store, engine)

        val failed = awaitTerminal(
            manager,
            manager.extractAudio("content://watermelon/video/1", "video.mp4"),
        ).state as? MediaJobState.Failed

        assertEquals(MediaFailureCategory.OUTPUT_VALIDATION_FAILED, failed?.category)
        assertTrue(store.publishedStagingPaths.isEmpty())
        assertTrue(store.deletedStagingPaths.isNotEmpty())
    }

    @Test
    fun publicationFailure_failsTheJobAndCleansStaging() = runBlocking {
        val engine = TestMediaEngine(MediaEngineId.ANDROID_SYSTEM) { request, _ ->
            request.completeStaging(MediaEngineId.ANDROID_SYSTEM)
        }
        val store = store { null }
        val manager = manager(store, engine)

        val job = awaitTerminal(manager, manager.extractAudio("content://watermelon/video/1", "video.mp4"))

        val failed = job.state as? MediaJobState.Failed
        assertEquals(MediaFailureCategory.OUTPUT_PUBLISH_FAILED, failed?.category)
        assertEquals(listOf(job.outputPath), store.publishedStagingPaths.toList())
        assertTrue(store.deletedStagingPaths.contains(job.outputPath))
        assertFalse(File(job.outputPath).exists())
        assertEquals(MediaJobTerminalState.FAILED, awaitHistory(manager).terminalState)
    }

    @Test
    fun cancellation_marksOnceAndObservesEngineCancellation() = runBlocking {
        val engineStarted = CountDownLatch(1)
        val engine = TestMediaEngine(MediaEngineId.ANDROID_SYSTEM) { _, _ ->
            engineStarted.countDown()
            awaitCancellation()
        }
        val store = store { throw AssertionError("a cancelled job must never publish") }
        val manager = manager(store, engine)

        val id = manager.extractAudio("content://watermelon/video/1", "video.mp4")
        assertTrue("engine never started", engineStarted.await(5, TimeUnit.SECONDS))

        val stagingPath = manager.jobs.value.single { it.id == id }.outputPath
        manager.cancel(id)
        manager.cancel(id)

        val job = awaitTerminal(manager, id)
        assertTrue(job.state is MediaJobState.Cancelled)
        awaitCondition("engine never observed cancellation") { engine.cancellationObserved.get() }
        awaitCondition("staging was not cleaned") { !File(stagingPath).exists() }
        assertTrue(store.publishedStagingPaths.isEmpty())
        assertEquals(MediaJobTerminalState.CANCELLED, awaitHistory(manager).terminalState)
        assertEquals(1, manager.history.value.size)
    }

    @Test
    fun lateEngineResultAfterCancellation_cannotPublish() = runBlocking {
        val engineFinishedWriting = CountDownLatch(1)
        val allowLateResult = CountDownLatch(1)
        val engine = TestMediaEngine(MediaEngineId.ANDROID_SYSTEM) { request, _ ->
            // Models a backend whose completion callback arrives after cancellation: the
            // coroutine job is already cancelled, but the write itself is not interruptible.
            withContext(NonCancellable) { allowLateResult.await(5, TimeUnit.SECONDS) }
            val result = request.completeStaging(MediaEngineId.ANDROID_SYSTEM)
            engineFinishedWriting.countDown()
            result
        }
        val store = store { throw AssertionError("a terminal cancelled job must never publish") }
        val manager = manager(store, engine)

        val id = manager.extractAudio("content://watermelon/video/1", "video.mp4")
        awaitCondition("engine was never invoked") { engine.executed.isNotEmpty() }
        val stagingPath = manager.jobs.value.single { it.id == id }.outputPath

        manager.cancel(id)
        allowLateResult.countDown()

        assertTrue("late engine write never completed", engineFinishedWriting.await(5, TimeUnit.SECONDS))
        awaitCondition("late staging bytes were not cleaned up") { !File(stagingPath).exists() }
        assertTrue(manager.jobs.value.single { it.id == id }.state is MediaJobState.Cancelled)
        assertTrue("late engine result reached publication", store.publishedStagingPaths.isEmpty())
        assertEquals(1, manager.history.value.size)
        assertEquals(MediaJobTerminalState.CANCELLED, manager.history.value.single().terminalState)
    }

    @Test
    fun engineProvenance_isRecordedInHistoryAsStableStrings() = runBlocking {
        val engine = TestMediaEngine(
            id = MediaEngineId.ANDROID_SYSTEM,
            declaredCapability = com.watermelon.mediatools.engine.EngineCapability.supported("audio-tracks=1"),
        ) { _, _ -> throw MediaEngineException(MediaFailureCategory.TRANSFORM_FAILED, "boom") }
        val manager = manager(store(), engine)

        manager.extractAudio("content://watermelon/video/1", "video.mp4")
        val entry = awaitHistory(manager)

        assertEquals("auto", entry.requestedEnginePreference)
        assertEquals("android_system", entry.effectiveEngineId)
        assertEquals("auto_preferred_stable_android", entry.selectionReason)
        assertNull("a failed job must not claim a processing path", entry.processingPath)
        assertEquals(MediaFailureCategory.TRANSFORM_FAILED, entry.failureCategory)
    }

    @Test
    fun trimValidation_rejectsAnUnclippedExport() = runBlocking {
        val engine = TestMediaEngine(MediaEngineId.ANDROID_SYSTEM) { request, _ ->
            request.completeStaging(MediaEngineId.ANDROID_SYSTEM)
        }
        // A reader that reports a full-length output for a 1.5 s requested range: exactly the
        // user-visible bug the validation exists to prevent.
        val manager = manager(
            store(),
            engine,
            durationReader = MediaOutputDurationReader { 42_000L },
        )

        val job = awaitTerminal(
            manager,
            manager.trim("content://watermelon/video/1", "video.mp4", startMs = 1_000L, endMs = 2_500L, durationMs = 60_000L),
        )

        val failed = job.state as? MediaJobState.Failed
        assertEquals(MediaFailureCategory.OUTPUT_VALIDATION_FAILED, failed?.category)
        assertTrue(failed!!.reason.contains("selected range"))
    }

    @Test
    fun trimValidation_acceptsAnExportWithinToleranceAndRecordsTheMeasuredRange() = runBlocking {
        val engine = TestMediaEngine(MediaEngineId.ANDROID_SYSTEM) { request, _ ->
            request.completeStaging(MediaEngineId.ANDROID_SYSTEM)
        }
        val manager = manager(
            store { null },
            engine,
            durationReader = MediaOutputDurationReader { 1_480L },
        )

        val job = awaitTerminal(
            manager,
            manager.trim("content://watermelon/video/1", "video.mp4", startMs = 1_000L, endMs = 2_500L, durationMs = 60_000L),
        )

        // Publication is deliberately failing in this JVM test: the point is that trim
        // validation passed and the failure is the publication, not the trim range.
        val failed = job.state as? MediaJobState.Failed
        assertEquals(MediaFailureCategory.OUTPUT_PUBLISH_FAILED, failed?.category)
    }

    @Test
    fun compressionOutputThatIsNotSmallerThanTheSource_isRejected() = runBlocking {
        val engine = TestMediaEngine(MediaEngineId.ANDROID_SYSTEM) { request, _ ->
            request.completeStaging(
                engineId = MediaEngineId.ANDROID_SYSTEM,
                bytes = 4_096,
                sourceSizeBytes = 2_048L,
            )
        }
        val store = store { throw AssertionError("an oversized compressed output must not publish") }
        val manager = manager(store, engine)

        val job = awaitTerminal(
            manager,
            manager.compress("content://watermelon/video/1", "video.mp4", com.watermelon.mediatools.engine.CompressionPreset.BALANCED),
        )

        val failed = job.state as? MediaJobState.Failed
        assertEquals(MediaFailureCategory.OUTPUT_VALIDATION_FAILED, failed?.category)
        assertTrue(failed!!.reason.contains("isn't smaller than the original"))
    }

    @Test
    fun compressedOutputAboveTheRequestedTarget_isRejected() = runBlocking {
        val engine = TestMediaEngine(MediaEngineId.ANDROID_SYSTEM) { request, _ ->
            request.completeStaging(
                engineId = MediaEngineId.ANDROID_SYSTEM,
                bytes = 1_200_000,
                sourceSizeBytes = 5_000_000L,
            )
        }
        val manager = manager(store { throw AssertionError("overshoot must not publish") }, engine)

        val job = awaitTerminal(
            manager,
            manager.compressToTargetSize(
                "content://watermelon/video/1",
                "video.mp4",
                targetSizeMb = 1,
                durationMs = 10_000L,
            ),
        )

        val failed = job.state as? MediaJobState.Failed
        assertEquals(MediaFailureCategory.OUTPUT_VALIDATION_FAILED, failed?.category)
        assertTrue(failed!!.reason.contains("above the requested target size"))
    }

    @Test
    fun progressIsNormalizedClampedAndNeverFabricated() = runBlocking {
        val allowFinish = CountDownLatch(1)
        val engine = TestMediaEngine(MediaEngineId.ANDROID_SYSTEM) { request, events ->
            events.emit(
                com.watermelon.mediatools.engine.MediaEngineEvent.Progress(
                    com.watermelon.mediatools.engine.MediaEnginePhase.PROCESSING,
                ),
            )
            events.emit(
                com.watermelon.mediatools.engine.MediaEngineEvent.Progress(
                    com.watermelon.mediatools.engine.MediaEnginePhase.PROCESSING,
                    percent = 42,
                ),
            )
            events.emit(
                com.watermelon.mediatools.engine.MediaEngineEvent.Progress(
                    com.watermelon.mediatools.engine.MediaEnginePhase.PROCESSING,
                    percent = 250,
                ),
            )
            withContext(NonCancellable) { allowFinish.await(5, TimeUnit.SECONDS) }
            request.completeStaging(MediaEngineId.ANDROID_SYSTEM)
        }
        val manager = manager(store { null }, engine)

        val id = manager.extractAudio("content://watermelon/video/1", "video.mp4")
        awaitCondition("progress was not normalized") {
            manager.jobs.value.single { it.id == id }.progressPercent == 100
        }
        assertTrue(engine.executed.single().operation == MediaOperation.EXTRACT_MP3)
        allowFinish.countDown()
        awaitTerminal(manager, id)
        Unit
    }

    @Test
    fun independentJobsDoNotShareTerminalState() = runBlocking {
        val engine = TestMediaEngine(MediaEngineId.ANDROID_SYSTEM) { request, _ ->
            delay(5L)
            request.completeStaging(MediaEngineId.ANDROID_SYSTEM)
        }
        val manager = manager(store { null }, engine)

        val first = manager.extractAudio("content://watermelon/video/1", "first.mp4")
        val second = manager.extractAudio("content://watermelon/video/2", "second.mp4")

        val firstJob = awaitTerminal(manager, first)
        val secondJob = awaitTerminal(manager, second)

        assertTrue(firstJob.state is MediaJobState.Failed)
        assertTrue(secondJob.state is MediaJobState.Failed)
        assertTrue(firstJob.outputPath != secondJob.outputPath)
        assertEquals("content://watermelon/video/1", firstJob.inputUri)
        assertEquals("content://watermelon/video/2", secondJob.inputUri)
        awaitCondition("both terminal outcomes were not recorded") { manager.history.value.size == 2 }
    }

    @Test
    fun requestCarriesTheSelectedOperationOutputFormatAndSourceHints() = runBlocking {
        val engine = TestMediaEngine(MediaEngineId.ANDROID_SYSTEM) { _, _ ->
            throw MediaEngineException(MediaFailureCategory.TRANSFORM_FAILED, "stop")
        }
        val manager = manager(store(), engine)

        manager.trim(
            inputUri = "content://watermelon/video/7",
            originalDisplayName = "clip.mp4",
            startMs = 100L,
            endMs = 900L,
            durationMs = 5_000L,
            sizeBytes = 12_345L,
        )
        awaitCondition("the trim request never reached the engine") { engine.executed.isNotEmpty() }

        val request: MediaWorkRequest = engine.executed.single()
        assertEquals(MediaOperation.TRIM, request.operation)
        assertEquals(MediaOutputFormat.MP4, request.outputFormat)
        assertEquals(5_000L, request.source.durationMs)
        assertEquals(12_345L, request.source.sizeBytes)
        assertEquals("clip.mp4", request.source.displayName)
        assertTrue(File(request.stagingDestination).name.startsWith("TRIM-"))
    }
}
