package com.watermelon.mediatools.output

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import com.watermelon.mediatools.job.MediaJobType
import java.io.File
import java.io.FileInputStream
import kotlin.math.max
import kotlin.math.min

data class MediaTrackInspection(
    val index: Int,
    val mimeType: String,
    val durationUs: Long?,
    val lastSampleTimeUs: Long?,
    val width: Int?,
    val height: Int?,
    val frameRate: Double?,
    val channelCount: Int?,
    val sampleRateHz: Int?,
    val bitrateBps: Int?,
)

data class MediaOutputInspection(
    val fileSizeBytes: Long,
    val containerMimeType: String?,
    val durationMs: Long?,
    val rotationDegrees: Int?,
    val tracks: List<MediaTrackInspection>,
)

data class MediaOutputValidation(
    val isValid: Boolean,
    val reason: String?,
    val inspection: MediaOutputInspection?,
)

class MediaOutputValidationException(message: String) : IllegalStateException(message)

/**
 * Reusable Phase 0 inspection/validation layer for staged output files.
 *
 * Android's public APIs expose a data-source MIME type and per-track formats, not a canonical
 * container-name enum. [containerMimeType] therefore records MediaMetadataRetriever's reported
 * MIME type; host-side ffprobe remains the stronger container probe in fixture/CI evidence.
 *
 * Validation also seeks near the declared end of tracks where Android exposes a seekable
 * sample timeline. This catches fast-start files whose headers remain readable after their
 * media payload was truncated. Android MP3 extraction can expose duration/format while an
 * EOS seek yields no sample timestamp; MP3 validation therefore uses parseability, track
 * identity, positive duration and non-zero bytes rather than fabricating an EOS timestamp.
 */
class MediaOutputInspector {

    fun inspect(path: String): MediaOutputInspection {
        val file = File(path)
        require(file.isFile) { "Output does not exist: $path" }
        require(file.length() > 0L) { "Output is empty: $path" }

        val extractor = MediaExtractor()
        val formats = try {
            FileInputStream(file).use { input -> extractor.setDataSource(input.fd) }
            List(extractor.trackCount) { index -> extractor.getTrackFormat(index) }
        } finally {
            extractor.release()
        }
        require(formats.isNotEmpty()) { "Output contains no media tracks: $path" }

        val metadata = readContainerMetadata(file)
        val tracks = formats.mapIndexed { index, format ->
            val durationUs = longOrNull(format, MediaFormat.KEY_DURATION)
            MediaTrackInspection(
                index = index,
                mimeType = format.getString(MediaFormat.KEY_MIME)
                    ?: error("Track $index has no MIME type"),
                durationUs = durationUs,
                lastSampleTimeUs = probeLastSampleTimeUs(file, index, durationUs),
                width = intOrNull(format, MediaFormat.KEY_WIDTH),
                height = intOrNull(format, MediaFormat.KEY_HEIGHT),
                frameRate = numberOrNull(format, MediaFormat.KEY_FRAME_RATE),
                channelCount = intOrNull(format, MediaFormat.KEY_CHANNEL_COUNT),
                sampleRateHz = intOrNull(format, MediaFormat.KEY_SAMPLE_RATE),
                bitrateBps = intOrNull(format, MediaFormat.KEY_BIT_RATE),
            )
        }

        return MediaOutputInspection(
            fileSizeBytes = file.length(),
            containerMimeType = metadata.first,
            durationMs = metadata.second,
            rotationDegrees = metadata.third,
            tracks = tracks,
        )
    }

    fun validate(type: MediaJobType, path: String): MediaOutputValidation {
        val inspection = runCatching { inspect(path) }.getOrElse { error ->
            return MediaOutputValidation(false, error.message ?: error.javaClass.simpleName, null)
        }

        if (inspection.durationMs == null || inspection.durationMs <= 0L) {
            return invalid("Output duration is missing or non-positive", inspection)
        }

        val incompleteTrack = inspection.tracks.firstOrNull { track ->
            val durationUs = track.durationUs
            val lastSampleUs = track.lastSampleTimeUs
            // Android's MP3 extractor can report a valid duration/track while seekTo near
            // EOS leaves sampleTime unset. Do not turn that platform limitation into a
            // false invalid-output verdict for MP3. MP3 still must parse as audio/mpeg,
            // have one audio track, be non-empty and have a sane positive duration.
            val mp3SampleTimelineUnavailable =
                type == MediaJobType.EXTRACT_AUDIO &&
                    track.mimeType == "audio/mpeg" &&
                    lastSampleUs == null
            durationUs != null &&
                durationUs > 0L &&
                !mp3SampleTimelineUnavailable &&
                (
                    lastSampleUs == null ||
                        lastSampleUs < durationUs - endCoverageToleranceUs(durationUs)
                    )
        }
        if (incompleteTrack != null) {
            return invalid(
                "Track ${incompleteTrack.index} ends at ${incompleteTrack.lastSampleTimeUs}us " +
                    "but declares ${incompleteTrack.durationUs}us",
                inspection,
            )
        }

        val audio = inspection.tracks.filter { it.mimeType.startsWith("audio/") }
        val video = inspection.tracks.filter { it.mimeType.startsWith("video/") }

        return when (type) {
            MediaJobType.EXTRACT_AUDIO -> when {
                inspection.containerMimeType != "audio/mpeg" ->
                    invalid("Expected MP3 container MIME, got ${inspection.containerMimeType}", inspection)
                audio.size != 1 || audio.single().mimeType != "audio/mpeg" ->
                    invalid("Expected exactly one audio/mpeg track", inspection)
                video.isNotEmpty() -> invalid("MP3 output unexpectedly contains video", inspection)
                else -> valid(inspection)
            }

            MediaJobType.TRIM -> when {
                inspection.containerMimeType != "video/mp4" ->
                    invalid("Expected MP4 container MIME, got ${inspection.containerMimeType}", inspection)
                video.size != 1 -> invalid("Expected exactly one video track", inspection)
                audio.size > 1 -> invalid("Transformer output contains more than one audio track", inspection)
                else -> valid(inspection)
            }

            MediaJobType.COMPRESS -> when {
                inspection.containerMimeType != "video/mp4" ->
                    invalid("Expected MP4 container MIME, got ${inspection.containerMimeType}", inspection)
                video.size != 1 || video.single().mimeType != "video/avc" ->
                    invalid("Expected exactly one H.264 video track", inspection)
                audio.size > 1 -> invalid("Compressed output contains more than one audio track", inspection)
                audio.any { it.mimeType != "audio/mp4a-latm" } ->
                    invalid("Compressed audio is not AAC", inspection)
                else -> valid(inspection)
            }
        }
    }

    private fun probeLastSampleTimeUs(file: File, trackIndex: Int, durationUs: Long?): Long? {
        val extractor = MediaExtractor()
        return try {
            FileInputStream(file).use { input -> extractor.setDataSource(input.fd) }
            extractor.selectTrack(trackIndex)
            if (durationUs != null && durationUs > 0L) {
                extractor.seekTo(
                    (durationUs - 1L).coerceAtLeast(0L),
                    MediaExtractor.SEEK_TO_PREVIOUS_SYNC,
                )
            }
            var lastSampleTimeUs: Long? = null
            do {
                val sampleTimeUs = extractor.sampleTime
                if (sampleTimeUs < 0L) break
                lastSampleTimeUs = sampleTimeUs
            } while (extractor.advance())
            lastSampleTimeUs
        } finally {
            extractor.release()
        }
    }

    private fun readContainerMetadata(file: File): Triple<String?, Long?, Int?> {
        val retriever = MediaMetadataRetriever()
        return try {
            FileInputStream(file).use { input -> retriever.setDataSource(input.fd) }
            Triple(
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE),
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull(),
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull(),
            )
        } finally {
            retriever.release()
        }
    }

    private fun intOrNull(format: MediaFormat, key: String): Int? =
        if (!format.containsKey(key)) null else runCatching { format.getInteger(key) }.getOrNull()

    private fun longOrNull(format: MediaFormat, key: String): Long? =
        if (!format.containsKey(key)) null else runCatching { format.getLong(key) }.getOrNull()

    private fun numberOrNull(format: MediaFormat, key: String): Double? {
        if (!format.containsKey(key)) return null
        return runCatching { format.getInteger(key).toDouble() }.getOrElse {
            runCatching { format.getFloat(key).toDouble() }.getOrNull()
        }
    }

    private fun endCoverageToleranceUs(durationUs: Long): Long =
        max(500_000L, min(5_000_000L, durationUs / 4L))

    private fun valid(inspection: MediaOutputInspection) =
        MediaOutputValidation(true, null, inspection)

    private fun invalid(reason: String, inspection: MediaOutputInspection) =
        MediaOutputValidation(false, reason, inspection)
}
