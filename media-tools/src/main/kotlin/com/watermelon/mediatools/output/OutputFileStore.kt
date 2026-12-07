package com.watermelon.mediatools.output

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.watermelon.common.util.FileLogger
import com.watermelon.mediatools.job.MediaJobType
import java.io.File
import java.util.UUID

private const val TAG = "OutputFileStore"

/**
 * Publishes a finished job's output file into MediaStore so it shows up in the user's
 * gallery/file manager, same intent as this app's existing MediaStoreIndexer -- but that
 * indexer only *queries* MediaStore for files that already exist; there is no existing
 * insert path anywhere in this repo to follow, so this is new, not a followed convention.
 *
 * Important constraint: `Transformer.start(editedMediaItem, path)` takes a plain file path,
 * not a content:// Uri -- Transformer cannot write directly into a MediaStore pending entry.
 * So the flow here is: engines write to an app-private staging file first (see
 * [stagingPathFor]); once Transformer's onCompleted fires, [publish] copies that finished
 * file into the appropriate MediaStore collection and deletes the staging file.
 *
 * `onError` leaves the partial output file on disk (Media3 doesn't delete it) -- callers
 * should call [deleteStaging] on failure/cancellation to avoid orphaned files.
 *
 * Output locations, per product requirement: Music/Watermelon (audio), Movies/Watermelon/compressed
 * and Movies/Watermelon/trimmed (video). All three use MediaStore's proper top-level
 * directories (Music/, Movies/) so they're indexed correctly by other apps, rather than a
 * fully custom top-level folder name.
 * All three are user-configurable via [mp3RelativePath]/[compressedRelativePath]/
 * [trimmedRelativePath] -- callers read the current value from settings (same
 * SharedPreferences-backed pattern as FolderVisibilityStoreImpl's getString/putString in
 * library-storage) and pass it in here; this class doesn't own settings persistence itself,
 * to avoid media-tools depending on library-storage for a few strings.
 * Placed behind [MediaJobOutputStore] so MediaJobManager (and its unit tests) depend on the
 * contract rather than on this Android-backed class; this remains the only production
 * implementation.
 */
class OutputFileStore(
    private val context: Context,
    private val mp3RelativePath: () -> String = { "Music/Watermelon" },
    private val compressedRelativePath: () -> String = { "Movies/Watermelon/compressed" },
    private val trimmedRelativePath: () -> String = { "Movies/Watermelon/trimmed" },
) : MediaJobOutputStore {

    /**
     * App-private staging path for [type]'s output before it's published to MediaStore.
     *
     * Every call gets its own directory: the file name alone is NOT unique (two library
     * videos can both be "video.mp4", and the user can start the same operation twice), and
     * staging paths are also the handles used by [deleteStaging] -- sharing one would let
     * concurrent jobs overwrite each other's output and let a failing job delete a
     * still-running job's file. [type] is not part of the path because the per-call UUID
     * already guarantees uniqueness.
     */
    override fun stagingPathFor(type: MediaJobType, displayName: String): String {
        val root = File(context.filesDir, "media-tools-staging").apply { mkdirs() }
        val jobDir = File(root, UUID.randomUUID().toString()).apply { mkdirs() }
        val file = File(jobDir, safeStagingFileName(displayName))
        // Defensive containment check: displayName is a MediaStore value today, but the
        // invariant "staging output never escapes the app-private staging root" should fail
        // loudly here rather than silently write somewhere else if that ever changes.
        check(file.canonicalPath.startsWith(root.canonicalPath + File.separator)) {
            "staging path escaped the staging root: ${file.canonicalPath}"
        }
        return file.absolutePath
    }

    /**
     * Reduces a display name to a single safe path segment. Separators and traversal
     * segments are stripped/replaced rather than trusted, so `File(jobDir, name)` can never
     * point outside [stagingPathFor]'s per-job directory.
     */
    private fun safeStagingFileName(displayName: String): String =
        displayName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace("..", "_")
            .ifBlank { "output" }

    /**
     * Copies the finished staging file into MediaStore and returns its content Uri.
     * Collision naming ("(n)" suffix) is handled by MediaStore itself on API 29+ when
     * IS_PENDING isn't used; on API < 29 we resolve collisions manually since the legacy
     * DATA-path insert doesn't dedupe display names for us.
     */
    override fun publish(type: MediaJobType, stagingPath: String, displayName: String): Uri? {
        val stagingFile = File(stagingPath)
        if (!stagingFile.exists()) {
            FileLogger.e(TAG, "publish called but staging file missing: $stagingPath")
            return null
        }

        val (collection, mimeType, relativePath) = when (type) {
            MediaJobType.EXTRACT_AUDIO -> Triple(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                "audio/mpeg", // Real MP3 via java-lame (pure-Java LAME port), not AAC/.m4a
                mp3RelativePath()
            )
            MediaJobType.COMPRESS -> Triple(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                "video/mp4",
                compressedRelativePath()
            )
            MediaJobType.TRIM -> Triple(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                "video/mp4",
                trimmedRelativePath()
            )
        }

        val hasApi29 = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        val resolvedName = if (hasApi29) displayName else resolveNameCollision(displayName)

        // The relative path is typed by the user in Settings, so it is untrusted input:
        // MediaStore throws (it does not return null) for an absolute path, a traversal
        // segment or an empty value. Refuse to publish instead of letting that exception
        // escape into the caller's completion callback.
        val safeRelativePath = if (hasApi29) sanitizeRelativePath(relativePath) else null
        if (hasApi29 && safeRelativePath == null) {
            FileLogger.e(
                TAG,
                "invalid MediaStore relative path '$relativePath' -- refusing to publish $resolvedName"
            )
            return null
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, resolvedName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            if (safeRelativePath != null) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, safeRelativePath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }

        val resolver = context.contentResolver
        // insert() itself can throw (invalid values, SecurityException, provider state), so it
        // belongs inside the guarded region too -- previously only the byte copy was guarded,
        // and an insert failure propagated out and killed the process.
        val itemUri = try {
            resolver.insert(collection, values)
        } catch (e: Exception) {
            FileLogger.e(TAG, "MediaStore insert failed for $resolvedName", e)
            null
        } ?: run {
            FileLogger.e(TAG, "MediaStore insert returned no uri for $resolvedName")
            return null
        }

        return runCatching {
            resolver.openOutputStream(itemUri)?.use { out ->
                stagingFile.inputStream().use { it.copyTo(out) }
            } ?: throw IllegalStateException("openOutputStream returned null")

            if (hasApi29) {
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(itemUri, values, null, null)
            }
            if (!stagingFile.delete()) {
                FileLogger.w(TAG, "staging file could not be deleted after publish: $stagingPath")
            }
            FileLogger.i(TAG, "published $resolvedName -> $itemUri (relativePath=$relativePath)")
            itemUri
        }.getOrElse { e ->
            FileLogger.e(TAG, "publish failed for $resolvedName, rolling back insert", e)
            runCatching { resolver.delete(itemUri, null, null) }
                .onFailure { rollbackError ->
                    FileLogger.e(TAG, "rollback delete failed for $itemUri", rollbackError)
                }
            // The staging file is intentionally left in place here: the caller's failure path
            // owns it and removes it through deleteStaging(). Destroying the only copy of the
            // output inside publish() would make a transient MediaStore error unrecoverable.
            null
        }
    }

    /** Deletes an orphaned staging file after a failed or cancelled job. */
    override fun deleteStaging(stagingPath: String) {
        val file = File(stagingPath)
        val deleted = file.delete()
        // Each staging file lives in its own per-job directory (see stagingPathFor); drop the
        // directory once it is empty so the staging area doesn't accumulate empty dirs.
        file.parentFile?.let { dir -> if (dir.list()?.isEmpty() == true) dir.delete() }
        FileLogger.i(TAG, "deleteStaging path=$stagingPath deleted=$deleted")
    }

    /**
     * Normalises a user-supplied MediaStore RELATIVE_PATH to the "Dir/Sub/" shape MediaStore
     * expects, or returns null when it cannot be used. Rejects empty values, NUL characters,
     * and "."/".." segments; strips leading/trailing separators and collapses duplicates.
     * Returning null (rather than throwing) keeps an invalid Settings value a failed job
     * instead of a process crash.
     */
    private fun sanitizeRelativePath(raw: String): String? {
        val segments = raw.trim()
            .split('/', '\\')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (segments.isEmpty()) return null
        if (segments.any { it == "." || it == ".." || it.any { c -> c == '\u0000' } }) return null
        return segments.joinToString("/") + "/"
    }

    /**
     * Legacy (API < 29) collision handling: MediaStore's DATA-path insert doesn't dedupe
     * display names automatically the way scoped-storage inserts do, so we check ourselves
     * and append " (n)" -- same convention noted in the blueprint.
     *
     * NOTE: on API < 29 the RELATIVE_PATH/subfolder split (compressed vs trimmed) above
     * has no effect -- legacy inserts via this ContentValues shape land in the default
     * DCIM/Movies location, not a custom subfolder. Placing files into an arbitrary custom
     * folder pre-API 29 requires writing directly to the legacy external storage path
     * (Environment.getExternalStoragePublicDirectory, deprecated but still functional pre-Q)
     * instead of a plain MediaStore insert. Not implemented here -- flagging rather than
     * silently ignoring on legacy devices.
     */
    private fun resolveNameCollision(displayName: String): String {
        val dotIndex = displayName.lastIndexOf('.')
        val base = if (dotIndex > 0) displayName.substring(0, dotIndex) else displayName
        val ext = if (dotIndex > 0) displayName.substring(dotIndex) else ""

        var candidate = displayName
        var n = 1
        val resolver = context.contentResolver
        while (nameExists(resolver, candidate)) {
            candidate = "$base ($n)$ext"
            n++
        }
        return candidate
    }

    private fun nameExists(resolver: android.content.ContentResolver, displayName: String): Boolean {
        val projection = arrayOf(MediaStore.MediaColumns._ID)
        val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} = ?"
        // Checking both collections since we don't know the type at this call site;
        // cheap enough given this only runs on legacy (API < 29) devices.
        for (uri in listOf(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)) {
            resolver.query(uri, projection, selection, arrayOf(displayName), null)?.use {
                if (it.count > 0) return true
            }
        }
        return false
    }
}
