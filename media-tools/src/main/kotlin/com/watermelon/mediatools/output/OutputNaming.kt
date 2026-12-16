package com.watermelon.mediatools.output

import java.util.concurrent.TimeUnit

/** Builds output display names while keeping the source base name and the real output format. */
object OutputNaming {

    /** "video.mp4", 15000L, 16450L -> "video_trimmed_00-00-15_00-00-16.mp4" */
    fun trimmedName(originalDisplayName: String, startMs: Long, endMs: Long): String {
        val (base, _) = splitExtension(originalDisplayName, fallbackExt = "mp4")
        // Media3 Transformer writes MP4 with the default muxer. Never preserve a source
        // extension such as .mkv for bytes that are actually an MP4 container.
        return "${base}_trimmed_${formatTimestamp(startMs)}_${formatTimestamp(endMs)}.mp4"
    }

    /** "video.mp4" -> "video_compressed.mp4" */
    fun compressedName(originalDisplayName: String): String {
        val (base, _) = splitExtension(originalDisplayName, fallbackExt = "mp4")
        // Compressor explicitly requests H.264/AAC through Media3's MP4 output path.
        return "${base}_compressed.mp4"
    }

    /** "video.mp4" -> "video_audio.mp3" (extension always forced to mp3 regardless of input) */
    fun extractedAudioName(originalDisplayName: String): String {
        val (base, _) = splitExtension(originalDisplayName, fallbackExt = "mp4")
        return "${base}_audio.mp3"
    }

    private fun splitExtension(name: String, fallbackExt: String): Pair<String, String> {
        val dot = name.lastIndexOf('.')
        return if (dot in 1 until name.length - 1) {
            name.substring(0, dot) to name.substring(dot + 1)
        } else {
            name to fallbackExt
        }
    }

    private fun formatTimestamp(ms: Long): String {
        val totalSeconds = TimeUnit.MILLISECONDS.toSeconds(ms)
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        return "%02d-%02d-%02d".format(h, m, s)
    }
}
