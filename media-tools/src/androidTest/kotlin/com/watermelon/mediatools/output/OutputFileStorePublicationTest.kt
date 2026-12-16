package com.watermelon.mediatools.output

import android.os.Build
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.watermelon.mediatools.job.MediaJobType
import java.io.File
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OutputFileStorePublicationTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun validOutput_publishesExactlyOneFinalizedRowAndDeletesStaging() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        val store = OutputFileStore(context)
        val displayName = "phase0-publication-${UUID.randomUUID()}.mp4"
        val staging = File(store.stagingPathFor(MediaJobType.TRIM, displayName))
        copyFixture("h264_aac_320x180_60.mp4", staging)

        val uri = requireNotNull(
            store.publish(MediaJobType.TRIM, staging.absolutePath, displayName),
        )

        try {
            assertFalse("successful publication must remove staging", staging.exists())
            assertEquals(1, countVideoRows(displayName))
            context.contentResolver.query(
                uri,
                arrayOf(
                    MediaStore.MediaColumns.DISPLAY_NAME,
                    MediaStore.MediaColumns.SIZE,
                    MediaStore.MediaColumns.IS_PENDING,
                ),
                null,
                null,
                null,
            )!!.use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(displayName, cursor.getString(0))
                assertTrue(cursor.getLong(1) > 0L)
                assertEquals(0, cursor.getInt(2))
                assertFalse(cursor.moveToNext())
            }
        } finally {
            context.contentResolver.delete(uri, null, null)
        }
        assertEquals(0, countVideoRows(displayName))
    }

    @Test
    fun invalidOutput_createsZeroMediaStoreRowsAndCallerCanCleanStaging() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        val store = OutputFileStore(context)
        val displayName = "phase0-invalid-${UUID.randomUUID()}.mp4"
        val staging = File(store.stagingPathFor(MediaJobType.TRIM, displayName))
        copyFixture("corrupt_header.mp4", staging)

        val failure = runCatching {
            store.publish(MediaJobType.TRIM, staging.absolutePath, displayName)
        }.exceptionOrNull()

        assertTrue(failure is MediaOutputValidationException)
        assertEquals(0, countVideoRows(displayName))
        assertTrue("validation failure keeps staging for manager cleanup", staging.exists())

        store.deleteStaging(staging.absolutePath)
        assertFalse(staging.exists())
    }

    @Test
    fun rollbackPublished_removesTheActualMediaStoreRow() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        val store = OutputFileStore(context)
        val displayName = "phase0-rollback-${UUID.randomUUID()}.mp4"
        val staging = File(store.stagingPathFor(MediaJobType.TRIM, displayName))
        copyFixture("h264_aac_320x180_60.mp4", staging)
        val uri = requireNotNull(
            store.publish(MediaJobType.TRIM, staging.absolutePath, displayName),
        )

        assertEquals(1, countVideoRows(displayName))
        store.rollbackPublished(uri)
        assertEquals(0, countVideoRows(displayName))
    }

    private fun countVideoRows(displayName: String): Int =
        context.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.DISPLAY_NAME} = ?",
            arrayOf(displayName),
            null,
        )?.use { it.count } ?: 0

    private fun copyFixture(name: String, destination: File) {
        destination.parentFile?.mkdirs()
        instrumentation.context.assets.open("media/$name").use { input ->
            destination.outputStream().use { output -> input.copyTo(output) }
        }
        assertNotNull(destination.takeIf { it.isFile && it.length() > 0L })
    }
}
