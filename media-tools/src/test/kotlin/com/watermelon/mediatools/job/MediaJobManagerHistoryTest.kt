package com.watermelon.mediatools.job

import com.watermelon.mediatools.engine.MediaEngineException
import com.watermelon.mediatools.engine.MediaFailureCategory
import com.watermelon.mediatools.engine.CompressionPreset
import com.watermelon.mediatools.engine.MediaEngineId
import com.watermelon.mediatools.engine.MediaEngineRegistry
import com.watermelon.mediatools.engine.MediaEngineSelector
import com.watermelon.mediatools.engine.TestMediaEngine
import com.watermelon.mediatools.engine.completeStaging
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * WM-403 evidence that the *real* MediaJobManager state machine still feeds durable history
 * after the Phase 1 engine refactor: an active-to-terminal transition is recorded, failures
 * carry their reason, and dismissals remove the record even when the job only survives in
 * history (after a restart).
 *
 * The fake engine and output store replace the Transformer/MediaStore implementations (which
 * cannot be constructed on the JVM) without changing anything about job state transitions.
 */
class MediaJobManagerHistoryTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun manager(
        history: MediaJobHistory = MediaJobHistory(),
        engine: TestMediaEngine = TestMediaEngine(MediaEngineId.ANDROID_SYSTEM) { request, _ ->
            request.completeStaging(MediaEngineId.ANDROID_SYSTEM)
        },
    ): MediaJobManager {
        val registry = MediaEngineRegistry(listOf(engine))
        return MediaJobManager(
            outputFileStore = TestMediaJobOutputStore(temporaryFolder.newFolder()) { null },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            appContext = null, // no foreground service in JVM tests
            jobHistory = history,
            engineRegistry = registry,
            engineSelector = MediaEngineSelector(registry),
            outputDurationReader = MediaOutputDurationReader { null },
        )
    }

    private suspend fun awaitRecord(history: MediaJobHistory) {
        withTimeout(10_000L) { history.entries.first { it.isNotEmpty() } }
    }

    @Test
    fun `a running job is not in history until it is cancelled`() = runBlocking {
        val started = CountDownLatch(1)
        val history = MediaJobHistory()
        val jobs = manager(
            history,
            TestMediaEngine(MediaEngineId.ANDROID_SYSTEM) { _, _ ->
                started.countDown()
                awaitCancellation()
            },
        )
        val id = jobs.compress("content://media/video/1", "clip.mp4", CompressionPreset.BALANCED)
        assertTrue(started.await(5, TimeUnit.SECONDS))

        assertEquals(1, jobs.jobs.value.size)
        assertTrue(history.entries.value.isEmpty())

        jobs.cancel(id)

        val entry = history.entries.value.single()
        assertEquals(id, entry.id)
        assertEquals(MediaJobTerminalState.CANCELLED, entry.terminalState)
        assertTrue(entry.finishedAtEpochMs > 0L)
    }

    @Test
    fun `an engine failure is recorded as failed with its reason`() = runBlocking {
        val history = MediaJobHistory()
        val jobs = manager(
            history,
            TestMediaEngine(MediaEngineId.ANDROID_SYSTEM) { _, _ ->
                throw MediaEngineException(
                    MediaFailureCategory.ENCODER_FAILED,
                    "encoder unavailable",
                )
            },
        )
        jobs.extractAudio("content://media/video/2", "clip.mp4")

        awaitRecord(history)

        val entry = history.entries.value.single()
        assertEquals(MediaJobTerminalState.FAILED, entry.terminalState)
        assertEquals("encoder unavailable", entry.failureReason)
        assertEquals(null, entry.outputUri)
        assertTrue(jobs.jobs.value.single().state is MediaJobState.Failed)
    }

    @Test
    fun `a job whose output cannot be published is recorded as a terminal failure`() = runBlocking {
        val history = MediaJobHistory()
        val jobs = manager(history)
        jobs.extractAudio("content://media/video/3", "clip.mp4")

        awaitRecord(history)

        val entry = history.entries.value.single()
        assertEquals(MediaJobTerminalState.FAILED, entry.terminalState)
        assertTrue(entry.failureReason!!.contains("publishing the output file failed"))
    }

    @Test
    fun `dismiss removes a live terminal job and a history-only record after restart`() = runBlocking {
        val started = CountDownLatch(1)
        val history = MediaJobHistory()
        val jobs = manager(
            history,
            TestMediaEngine(MediaEngineId.ANDROID_SYSTEM) { _, _ ->
                started.countDown()
                awaitCancellation()
            },
        )
        val id = jobs.trim("content://media/video/4", "clip.mp4", startMs = 0L, endMs = 1_000L)
        assertTrue(started.await(5, TimeUnit.SECONDS))
        jobs.cancel(id)
        assertEquals(1, history.entries.value.size)

        jobs.dismiss(id)
        assertTrue(jobs.jobs.value.isEmpty())
        assertTrue(history.entries.value.isEmpty())

        // A record restored from disk has no live job behind it: Dismiss must still work.
        history.onJobUpdated(
            MediaJob(
                id = "stale",
                type = MediaJobType.COMPRESS,
                inputUri = "content://media/video/5",
                outputPath = "/tmp/stale.mp4",
                state = MediaJobState.Completed("content://media/video/5/out.mp4"),
            )
        )
        jobs.dismiss("stale")
        assertTrue(history.entries.value.isEmpty())
    }

    @Test
    fun `cancelling an already failed job preserves its terminal result`() = runBlocking {
        val history = MediaJobHistory()
        val jobs = manager(
            history,
            TestMediaEngine(MediaEngineId.ANDROID_SYSTEM) { _, _ ->
                throw MediaEngineException(
                    MediaFailureCategory.ENCODER_FAILED,
                    "encoder unavailable",
                )
            },
        )
        val id = jobs.extractAudio("content://media/video/6", "clip.mp4")
        awaitRecord(history)
        jobs.cancel(id)
        jobs.cancel(id)
        assertTrue(jobs.jobs.value.single().state is MediaJobState.Failed)
        assertEquals(MediaJobTerminalState.FAILED, history.entries.value.single().terminalState)
    }

    @Test
    fun `clearing history does not cancel or drop live jobs`() = runBlocking {
        val started = CountDownLatch(1)
        val history = MediaJobHistory()
        val jobs = manager(
            history,
            TestMediaEngine(MediaEngineId.ANDROID_SYSTEM) { _, _ ->
                started.countDown()
                awaitCancellation()
            },
        )
        val id = jobs.compress("content://media/video/7", "clip.mp4", CompressionPreset.BALANCED)
        assertTrue(started.await(5, TimeUnit.SECONDS))
        history.onJobUpdated(
            MediaJob(
                id = "old",
                type = MediaJobType.TRIM,
                inputUri = "content://media/video/8",
                outputPath = "/tmp/old.mp4",
                state = MediaJobState.Cancelled,
            )
        )

        jobs.clearHistory()

        assertTrue(history.entries.value.isEmpty())
        assertEquals(1, jobs.jobs.value.size)
        assertTrue(jobs.jobs.value.single().state is MediaJobState.Running)
        jobs.cancel(id)
    }
}
