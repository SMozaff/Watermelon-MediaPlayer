package com.watermelon.subtitle.text

import java.nio.charset.Charset

/**
 * Decodes subtitle file bytes to text.
 *
 * Subtitle files are usually UTF-8, but legacy Persian/Arabic subtitles are commonly
 * Windows-1256. A strict UTF-8 decode of those produces U+FFFD replacement characters,
 * which the SRT parser then either rejects ("no valid cues") or renders as garbage.
 *
 * Strategy: strip a UTF-8 BOM, try UTF-8, and only when the result contains replacement
 * characters fall back to the legacy code page. If the fallback cannot be decoded either,
 * the UTF-8 result is returned so behaviour is never worse than before.
 *
 * Known limitation: a legacy *Western* (Windows-1252/Latin-1) file also fails the UTF-8
 * decode, so it is decoded as Windows-1256. Picking between the two without a declared
 * charset is guesswork; the app is Persian/Arabic-first, and local sidecars already used
 * Windows-1256, so this keeps one consistent rule instead of two different ones.
 */
object SubtitleTextDecoder {

    /** Windows-1256 is present on the JVM and on Android; null only if a host lacks it. */
    private val LEGACY_CHARSET: Charset? =
        runCatching { Charset.forName("windows-1256") }.getOrNull()

    fun decode(bytes: ByteArray): String {
        val hasUtf8Bom = bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        if (hasUtf8Bom) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        val utf8 = String(bytes, Charsets.UTF_8)
        if (!utf8.contains('\uFFFD')) return utf8
        val legacy = LEGACY_CHARSET ?: return utf8
        val decoded = String(bytes, legacy)
        return if (decoded.contains('\uFFFD')) utf8 else decoded
    }
}
