package com.watermelon.mediatools.job

import android.net.Uri
import com.watermelon.mediatools.output.MediaJobOutputStore
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * JVM-safe [MediaJobOutputStore] for engine-integration tests.
 *
 * Publication is injected because the real store needs MediaStore and a Context. Returning
 * `null` models a publication failure; on the JVM it is also the only path that never has to
 * construct a real [Uri] (android.jar methods are stubs there). Tests that need a successful
 * publication live in the instrumentation suite.
 */
class TestMediaJobOutputStore(
    private val stagingRoot: File,
    private val publisher: (String) -> Uri? = { null },
) : MediaJobOutputStore {

    val publishedStagingPaths = CopyOnWriteArrayList<String>()
    val deletedStagingPaths = CopyOnWriteArrayList<String>()
    val rolledBackUris = CopyOnWriteArrayList<Uri>()

    override fun stagingPathFor(type: MediaJobType, displayName: String): String {
        stagingRoot.mkdirs()
        return File(stagingRoot, "$type-$displayName").absolutePath
    }

    override fun publish(type: MediaJobType, stagingPath: String, displayName: String): Uri? {
        publishedStagingPaths += stagingPath
        return publisher(stagingPath)
    }

    override fun rollbackPublished(uri: Uri) {
        rolledBackUris += uri
    }

    override fun deleteStaging(stagingPath: String) {
        deletedStagingPaths += stagingPath
        File(stagingPath).delete()
    }
}
