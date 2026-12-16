package com.watermelon.mediatools.engine

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import com.watermelon.common.util.FileLogger
import java.io.File
import java.io.FileNotFoundException

private const val TAG = "MediaSourceProbe"

/** One audio track discovered without decoding any sample. */
data class AudioTrackDescriptor(
    val mimeType: String?,
    val channelCount: Int?,
    val sampleRateHz: Int?,
)

/**
 * Result of a cheap source inspection. [Probed] means the container opened and its track
 * table could be read; it does not prove the source is decodable end-to-end.
 */
sealed interface MediaSourceProbeResult {
    data class Probed(
        val audioTracks: List<AudioTrackDescriptor>,
        val videoMimeTypes: List<String>,
        val durationMs: Long?,
        val sizeBytes: Long?,
    ) : MediaSourceProbeResult

    data class Unreadable(
        val reason: String,
        val category: MediaFailureCategory,
    ) : MediaSourceProbeResult
}

/**
 * Cheap, side-effect-free source inspection seam used by [AndroidMediaEngine.evaluate].
 * Implementations must not decode media, modify the source, publish output or retain open
 * descriptors after returning.
 */
interface MediaSourceProbe {
    fun probe(uri: String): MediaSourceProbeResult
    fun sizeBytes(uri: String): Long?
}

/**
 * Android implementation: opens a [MediaExtractor], reads the track table and releases it.
 * Handles `content://`, `android.resource://`, `file://` and plain filesystem paths, matching
 * the source handling of [AudioExtractor].
 */
class AndroidMediaSourceProbe(private val context: Context) : MediaSourceProbe {

    override fun probe(uri: String): MediaSourceProbeResult {
        val extractor = MediaExtractor()
        return try {
            setDataSource(extractor, uri)

            val audioTracks = mutableListOf<AudioTrackDescriptor>()
            val videoMimeTypes = mutableListOf<String>()
            var durationMs: Long? = null

            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                when {
                    mime.startsWith("audio/") -> {
                        audioTracks += AudioTrackDescriptor(
                            mimeType = mime,
                            channelCount = format.optionalInt(MediaFormat.KEY_CHANNEL_COUNT),
                            sampleRateHz = format.optionalInt(MediaFormat.KEY_SAMPLE_RATE),
                        )
                    }
                    mime.startsWith("video/") -> videoMimeTypes += mime
                }
                if (durationMs == null && format.containsKey(MediaFormat.KEY_DURATION)) {
                    durationMs = (format.getLong(MediaFormat.KEY_DURATION) / 1_000L)
                        .takeIf { it > 0L }
                }
            }

            MediaSourceProbeResult.Probed(
                audioTracks = audioTracks,
                videoMimeTypes = videoMimeTypes,
                durationMs = durationMs,
                sizeBytes = sizeBytes(uri),
            )
        } catch (notFound: FileNotFoundException) {
            MediaSourceProbeResult.Unreadable(
                reason = "Source not found: $uri",
                category = MediaFailureCategory.SOURCE_NOT_FOUND,
            )
        } catch (denied: SecurityException) {
            MediaSourceProbeResult.Unreadable(
                reason = "Permission denied reading source: $uri",
                category = MediaFailureCategory.PERMISSION_DENIED,
            )
        } catch (failure: Exception) {
            FileLogger.e(TAG, "source probe failed for $uri", failure)
            MediaSourceProbeResult.Unreadable(
                reason = "Source could not be opened: ${failure.message ?: failure::class.simpleName}",
                category = MediaFailureCategory.SOURCE_UNREADABLE,
            )
        } finally {
            runCatching { extractor.release() }
        }
    }

    override fun sizeBytes(uri: String): Long? {
        val parsed = Uri.parse(uri)
        if (parsed.scheme == null || parsed.scheme == "file") {
            val path = parsed.path ?: uri
            return File(path).takeIf { it.isFile }?.length()?.takeIf { it > 0L }
        }
        return try {
            context.contentResolver.query(
                parsed,
                arrayOf(OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                val index = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (index == -1 || !cursor.moveToFirst()) {
                    null
                } else {
                    cursor.getLong(index).takeIf { it > 0L }
                }
            }
        } catch (failure: Exception) {
            FileLogger.e(TAG, "source size query failed for $uri", failure)
            null
        }
    }

    private fun setDataSource(extractor: MediaExtractor, uri: String) {
        val parsed = Uri.parse(uri)
        when {
            parsed.scheme == null -> extractor.setDataSource(uri)
            parsed.scheme == "content" || parsed.scheme == "android.resource" ->
                extractor.setDataSource(context, parsed, null)
            parsed.scheme == "file" -> extractor.setDataSource(requireNotNull(parsed.path))
            else -> extractor.setDataSource(uri)
        }
    }

    private fun MediaFormat.optionalInt(key: String): Int? =
        if (containsKey(key)) getInteger(key) else null
}
