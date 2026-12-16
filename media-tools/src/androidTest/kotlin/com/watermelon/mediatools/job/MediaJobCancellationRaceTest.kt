package com.watermelon.mediatools.job

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.watermelon.mediatools.engine.MediaEngineAvailability
import com.watermelon.mediatools.engine.MediaEngineEventSink
import com.watermelon.mediatools.engine.MediaEngineException
import com.watermelon.mediatools.engine.MediaEngineId
import com.watermelon.mediatools.engine.MediaEngineRegistry
import com.watermelon.mediatools.engine.MediaEngineResult
import com.watermelon.mediatools.engine.MediaEngineSelector
import com.watermelon.mediatools.engine.MediaFailureCategory
import com.watermelon.mediatools.engine.MediaStagingOutput
import com.watermelon.mediatools.engine.MediaWorkRequest
import com.watermelon.mediatools.output.MediaJobOutputStore
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Cancellation and publication-ownership races, rewritten in Phase 1 against deterministic
 * fake engines instead of real Transformers.
 *
 * The invariants under test are the Phase 0 ones, now enforced by the engine seam:
 * cancellation is terminal, a late engine result/completion must never publish, staging is
 * cleaned, and a publication that loses the race is rolled back.
 */
@RunWith(AndroidJUnit4::class)
class MediaJobCancellationRaceTest {

    private val cacheDir: File = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir

    private class DeterministicEngine(
        private val block: suspend (MediaWorkRequest, MediaEngineEventSink) -> MediaEngineResult,
    ) : com.watermelon.mediatools.engine.MediaEngine {
        override val id = MediaEngineId.ANDROID_SYSTEM
        override val availability = MediaEngineAvailability.AVAILABLE
        val started = CountDownLatch(1)

        override suspend fun evaluate(
            request: MediaWorkRequest,
        ) = com.watermelon.mediatools.engine.EngineCapability.supported("test")

        override suspend fun execute(
            request: MediaWorkRequest,
            events: MediaEngineEventSink,
        ): MediaEngineResult {
            started.countDown()
            return block(request, events)
        }
    }

    private class RecordingOutputStore(
        private val stagingRoot: File,
        private val publisher: () -> Uri?,
    ) : MediaJobOutputStore {
        val deletedStaging = CopyOnWriteArrayList<String>()
        val rolledBack = CopyOnWriteArrayList<Uri>()
        val rollbackObserved = CountDownLatch(1)

        override fun stagingPathFor(type: MediaJobType, displayName: String): String {
            stagingRoot.mkdirs()
            return File(stagingRoot, "race-$displayName").absolutePath
        }

        override fun publish(
            type: MediaJobType,
            stagingPath: String,
            displayName: String,
        ): Uri? = publisher()

        override fun rollbackPublished(uri: Uri) {
            rolledBack += uri
            rollbackObserved.countDown()
        }

        override fun deleteStaging(stagingPath: String) {
            deletedStaging += stagingPath
            File(stagingPath).delete()
        }
    }

    private fun stagingResult(request: MediaWorkRequest): MediaEngineResult {
        val file = File(request.stagingDestination)
        file.parentFile?.mkdirs()
        file.writeBytes(ByteArray(64))
        return MediaEngineResult(
            engineId = MediaEngineId.ANDROID_SYSTEM,
            operation = request.operation,
            stagingOutput = MediaStagingOutput(file.absolutePath, file.length()),
        )
    }

    private fun manager(
        store: RecordingOutputStore,
        engine: DeterministicEngine,
        beforeTerminalCompletionCommit: () -> Unit = {},
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ): MediaJobManager {
        val registry = MediaEngineRegistry(listOf(engine))
        return MediaJobManager(
            outputFileStore = store,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            appContext = null,
            ioDispatcher = ioDispatcher,
            beforeTerminalCompletionCommit = beforeTerminalCompletionCommit,
            engineRegistry = registry,
            engineSelector = MediaEngineSelector(registry),
            outputDurationReader = MediaOutputDurationReader { null },
        )
    }

    @Test
    fun cancelWhilePublishIsBlocked_keepsCancelledAndRollsBackLatePublication() {
        val publishEntered = CountDownLatch(1)
        val allowPublishToReturn = CountDownLatch(1)
        val publishedUri = Uri.parse("content://watermelon/phase0/published-a")
        val store = RecordingOutputStore(cacheDir) {
            publishEntered.countDown()
            check(allowPublishToReturn.await(5, TimeUnit.SECONDS)) {
                "test did not release blocked publication"
            }
            publishedUri
        }
        val engine = DeterministicEngine { request, _ -> stagingResult(request) }
        val jobs = manager(store, engine)

        val id = jobs.extractAudio("content://watermelon/source/original-a", "original-a.mp4")
        val stagingPath = jobs.jobs.value.single { it.id == id }.outputPath

        assertTrue("publication did not start", publishEntered.await(5, TimeUnit.SECONDS))
        jobs.cancel(id)
        allowPublishToReturn.countDown()

        assertTrue("late publication was not rolled back", store.rollbackObserved.await(5, TimeUnit.SECONDS))
        assertTrue(jobs.jobs.value.single().state is MediaJobState.Cancelled)
        assertEquals(listOf(publishedUri), store.rolledBack.toList())
        assertTrue(store.deletedStaging.contains(stagingPath))
        assertEquals(MediaJobTerminalState.CANCELLED, jobs.history.value.single().terminalState)
        assertEquals("content://watermelon/source/original-a", jobs.jobs.value.single().inputUri)
    }

    @Test
    fun cancelAfterPublishReturnsButBeforeCompletedCommit_winsAndRollsBackPublishedUri() {
        val beforeCommitEntered = CountDownLatch(1)
        val allowCommitAttempt = CountDownLatch(1)
        val publishedUri = Uri.parse("content://watermelon/phase0/published-b")
        val store = RecordingOutputStore(cacheDir) { publishedUri }
        val engine = DeterministicEngine { request, _ -> stagingResult(request) }
        val jobs = manager(
            store,
            engine,
            beforeTerminalCompletionCommit = {
                beforeCommitEntered.countDown()
                check(allowCommitAttempt.await(5, TimeUnit.SECONDS)) {
                    "test did not release terminal completion barrier"
                }
            },
        )

        val id = jobs.extractAudio("content://watermelon/source/original-b", "original-b.mp4")

        assertTrue(
            "manager never reached post-publication/pre-terminal barrier",
            beforeCommitEntered.await(5, TimeUnit.SECONDS),
        )
        jobs.cancel(id)
        allowCommitAttempt.countDown()

        assertTrue("published URI was not rolled back", store.rollbackObserved.await(5, TimeUnit.SECONDS))
        assertTrue(jobs.jobs.value.single().state is MediaJobState.Cancelled)
        assertEquals(listOf(publishedUri), store.rolledBack.toList())
        assertEquals(MediaJobTerminalState.CANCELLED, jobs.history.value.single().terminalState)
    }

    @Test
    fun publicationFailure_afterSuccessfulProcessing_failsAndCleansStaging() {
        val store = RecordingOutputStore(cacheDir) { null }
        val engine = DeterministicEngine { request, _ -> stagingResult(request) }
        val jobs = manager(store, engine, ioDispatcher = Dispatchers.Unconfined)

        val id = jobs.extractAudio("content://watermelon/source/original-publication-failure", "publication-failure.mp4")
        val stagingPath = jobs.jobs.value.single { it.id == id }.outputPath
        awaitCondition("job did not reach a terminal state") {
            jobs.jobs.value.single { it.id == id }.state.let {
                it is MediaJobState.Failed || it is MediaJobState.Completed || it is MediaJobState.Cancelled
            }
        }

        val job = jobs.jobs.value.single { it.id == id }
        assertTrue("job did not fail: ${job.state}", job.state is MediaJobState.Failed)
        val failed = job.state as MediaJobState.Failed
        assertEquals(MediaFailureCategory.OUTPUT_PUBLISH_FAILED, failed.category)
        assertTrue("publication failure should retain a useful reason", failed.reason.isNotBlank())
        assertTrue(store.deletedStaging.contains(stagingPath))
        assertTrue(store.rolledBack.isEmpty())
        assertEquals(MediaJobTerminalState.FAILED, jobs.history.value.single().terminalState)
    }

    @Test
    fun engineFailureAfterCancellation_cannotRewriteTerminalState() {
        val allowLateFailure = CountDownLatch(1)
        val lateFailureDelivered = CountDownLatch(1)
        val store = RecordingOutputStore(cacheDir) {
            throw AssertionError("a terminal cancelled job must never reach publication")
        }
        val engine = DeterministicEngine { _, _ ->
            withContext(NonCancellable) { allowLateFailure.await(5, TimeUnit.SECONDS) }
            lateFailureDelivered.countDown()
            throw MediaEngineException(MediaFailureCategory.TRANSFORM_FAILED, "late failure")
        }
        val jobs = manager(store, engine, ioDispatcher = Dispatchers.Unconfined)

        val id = jobs.extractAudio("content://watermelon/source/original-c", "original-c.mp4")
        assertTrue("engine did not start", engine.started.await(5, TimeUnit.SECONDS))
        jobs.cancel(id)
        allowLateFailure.countDown()
        assertTrue("late failure was never delivered", lateFailureDelivered.await(5, TimeUnit.SECONDS))

        awaitCondition("late failure rewrote history") {
            jobs.history.value.singleOrNull()?.terminalState == MediaJobTerminalState.CANCELLED
        }
        assertTrue(jobs.jobs.value.single().state is MediaJobState.Cancelled)
        assertEquals(1, jobs.history.value.size)
        assertTrue(store.rolledBack.isEmpty())
    }

    @Test
    fun lateEngineResultAfterCancellation_cannotResurrectOrPublish() {
        val allowLateResult = CountDownLatch(1)
        val lateResultWritten = CountDownLatch(1)
        val store = RecordingOutputStore(cacheDir) {
            throw AssertionError("a terminal cancelled job must never reach publication")
        }
        val engine = DeterministicEngine { request, _ ->
            withContext(NonCancellable) { allowLateResult.await(5, TimeUnit.SECONDS) }
            val result = stagingResult(request)
            lateResultWritten.countDown()
            result
        }
        val jobs = manager(store, engine, ioDispatcher = Dispatchers.Unconfined)

        val id = jobs.extractAudio("content://watermelon/source/original-d", "original-d.mp4")
        assertTrue("engine did not start", engine.started.await(5, TimeUnit.SECONDS))
        jobs.cancel(id)
        allowLateResult.countDown()

        assertTrue("late result was never produced", lateResultWritten.await(5, TimeUnit.SECONDS))
        awaitCondition("late staging bytes were not cleaned up") {
            jobs.jobs.value.single { it.id == id }.let { job -> !File(job.outputPath).exists() }
        }
        assertTrue(jobs.jobs.value.single().state is MediaJobState.Cancelled)
        assertEquals(MediaJobTerminalState.CANCELLED, jobs.history.value.single().terminalState)
        assertEquals(1, jobs.history.value.size)
        assertTrue(store.rolledBack.isEmpty())
    }

    @Test
    fun cancellationBeforeEngineCompletes_cleansUpAndStopsTheEngine() {
        val engine = DeterministicEngine { _, _ -> awaitCancellation() }
        val store = RecordingOutputStore(cacheDir) {
            throw AssertionError("a cancelled job must never publish")
        }
        val jobs = manager(store, engine)
        val id = jobs.extractAudio("content://watermelon/source/original-e", "original-e.mp4")
        assertTrue("engine did not start", engine.started.await(5, TimeUnit.SECONDS))
        val stagingPath = jobs.jobs.value.single { it.id == id }.outputPath

        jobs.cancel(id)

        awaitCondition("staging was not cleaned up") { !File(stagingPath).exists() }
        assertTrue(jobs.jobs.value.single().state is MediaJobState.Cancelled)
        assertEquals(MediaJobTerminalState.CANCELLED, jobs.history.value.single().terminalState)
        assertTrue(store.deletedStaging.contains(stagingPath))
    }

    private fun awaitCondition(description: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000L
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { description }
            Thread.sleep(10L)
        }
    }
}
