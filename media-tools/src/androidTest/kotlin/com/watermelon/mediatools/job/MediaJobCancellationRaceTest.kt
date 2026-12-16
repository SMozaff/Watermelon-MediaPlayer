package com.watermelon.mediatools.job

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import com.watermelon.mediatools.output.MediaJobOutputStore
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MediaJobCancellationRaceTest {

    private class RecordingOutputStore(
        private val publisher: () -> Uri?,
    ) : MediaJobOutputStore {
        val deletedStaging = CopyOnWriteArrayList<String>()
        val rolledBack = CopyOnWriteArrayList<Uri>()
        val rollbackObserved = CountDownLatch(1)

        override fun stagingPathFor(type: MediaJobType, displayName: String): String =
            "/tmp/$displayName"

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
        }
    }

    private fun manager(
        store: RecordingOutputStore,
        beforeTerminalCompletionCommit: () -> Unit = {},
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ) = MediaJobManager(
        outputFileStore = store,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        appContext = null,
        ioDispatcher = ioDispatcher,
        beforeTerminalCompletionCommit = beforeTerminalCompletionCommit,
    )

    @Test
    fun cancelWhilePublishIsBlocked_keepsCancelledAndRollsBackLatePublication() {
        val publishEntered = CountDownLatch(1)
        val allowPublishToReturn = CountDownLatch(1)
        val publishedUri = Uri.parse("content://watermelon/phase0/published-a")
        val store = RecordingOutputStore {
            publishEntered.countDown()
            check(allowPublishToReturn.await(5, TimeUnit.SECONDS)) {
                "test did not release blocked publication"
            }
            publishedUri
        }
        val jobs = manager(store)

        val id = jobs.registerCoroutineJob(
            MediaJobType.EXTRACT_AUDIO,
            "content://watermelon/source/original-a",
            "/tmp/out-a.mp3",
        ) { _ -> Unit }

        assertTrue("publication did not start", publishEntered.await(5, TimeUnit.SECONDS))
        jobs.cancel(id)
        allowPublishToReturn.countDown()

        assertTrue("late publication was not rolled back", store.rollbackObserved.await(5, TimeUnit.SECONDS))
        assertTrue(jobs.jobs.value.single().state is MediaJobState.Cancelled)
        assertEquals(listOf(publishedUri), store.rolledBack.toList())
        assertTrue(store.deletedStaging.contains("/tmp/out-a.mp3"))
        assertEquals(MediaJobTerminalState.CANCELLED, jobs.history.value.single().terminalState)
        assertEquals("content://watermelon/source/original-a", jobs.jobs.value.single().inputUri)
    }

    @Test
    fun cancelAfterPublishReturnsButBeforeCompletedCommit_winsAndRollsBackPublishedUri() {
        val beforeCommitEntered = CountDownLatch(1)
        val allowCommitAttempt = CountDownLatch(1)
        val publishedUri = Uri.parse("content://watermelon/phase0/published-b")
        val store = RecordingOutputStore { publishedUri }
        val jobs = manager(
            store,
            beforeTerminalCompletionCommit = {
                beforeCommitEntered.countDown()
                check(allowCommitAttempt.await(5, TimeUnit.SECONDS)) {
                    "test did not release terminal completion barrier"
                }
            },
        )

        val id = jobs.registerCoroutineJob(
            MediaJobType.EXTRACT_AUDIO,
            "content://watermelon/source/original-b",
            "/tmp/out-b.mp3",
        ) { _ -> Unit }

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
    fun lateFailureSignalAfterCancellation_cannotRewriteTerminalState() {
        val store = RecordingOutputStore { null }
        val jobs = manager(store)
        val id = jobs.registerCoroutineJob(
            MediaJobType.EXTRACT_AUDIO,
            "content://watermelon/source/original-c",
            "/tmp/out-c.mp3",
        ) { _ -> awaitCancellation() }

        jobs.cancel(id)
        jobs.onStartFailure(id, IllegalStateException("late failure"))

        assertTrue(jobs.jobs.value.single().state is MediaJobState.Cancelled)
        assertEquals(MediaJobTerminalState.CANCELLED, jobs.history.value.single().terminalState)
    }

    @Test
    fun publicationFailure_afterSuccessfulProcessing_failsAndCleansStaging() {
        val store = RecordingOutputStore { null }
        val jobs = manager(store, ioDispatcher = Dispatchers.Unconfined)

        jobs.registerCoroutineJob(
            MediaJobType.EXTRACT_AUDIO,
            "content://watermelon/source/original-publication-failure",
            "/tmp/out-publication-failure.mp3",
        ) { _ -> Unit }

        val job = jobs.jobs.value.single()
        assertTrue(job.state is MediaJobState.Failed)
        val failed = job.state as MediaJobState.Failed
        assertEquals(MediaFailureCategory.OUTPUT_PUBLISH_FAILED, failed.category)
        assertTrue("publication failure should retain a useful reason", failed.reason.isNotBlank())
        assertEquals(
            listOf("/tmp/out-publication-failure.mp3"),
            store.deletedStaging.toList(),
        )
        assertTrue(store.rolledBack.isEmpty())
        assertEquals(MediaJobTerminalState.FAILED, jobs.history.value.single().terminalState)
    }

    @Test
    fun lateTransformerCompletionCallbackAfterCancellation_cannotResurrectJob() {
        val store = RecordingOutputStore {
            throw AssertionError("a terminal cancelled job must never reach publication")
        }
        val jobs = manager(store, ioDispatcher = Dispatchers.Unconfined)
        val id = jobs.registerCoroutineJob(
            MediaJobType.TRIM,
            "content://watermelon/source/original-d",
            "/tmp/out-d.mp4",
        ) { _ -> awaitCancellation() }

        jobs.cancel(id)
        jobs.onCompleted(id, ExportResult.Builder().build())

        assertTrue(jobs.jobs.value.single().state is MediaJobState.Cancelled)
        assertEquals(MediaJobTerminalState.CANCELLED, jobs.history.value.single().terminalState)
        assertTrue(store.rolledBack.isEmpty())
    }

    @Test
    fun lateTransformerErrorCallbackAfterCancellation_cannotRewriteTerminalState() {
        val store = RecordingOutputStore { null }
        val jobs = manager(store, ioDispatcher = Dispatchers.Unconfined)
        val id = jobs.registerCoroutineJob(
            MediaJobType.TRIM,
            "content://watermelon/source/original-e",
            "/tmp/out-e.mp4",
        ) { _ -> awaitCancellation() }

        jobs.cancel(id)
        jobs.onError(
            id,
            ExportException.createForUnexpected(IllegalStateException("late transformer failure")),
        )

        assertTrue(jobs.jobs.value.single().state is MediaJobState.Cancelled)
        assertEquals(MediaJobTerminalState.CANCELLED, jobs.history.value.single().terminalState)
    }
}
