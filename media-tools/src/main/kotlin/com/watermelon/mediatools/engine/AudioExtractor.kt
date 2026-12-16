package com.watermelon.mediatools.engine

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.content.Context
import android.net.Uri
import com.watermelon.common.util.FileLogger
import com.watermelon.mediatools.job.MediaFailureCategory
import com.watermelon.mediatools.job.MediaProcessingException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream

private const val TAG = "AudioExtractor"
private const val TIMEOUT_US = 10_000L

/**
 * Extracts a video's audio track and encodes it to a real .mp3 file, using java-lame (a
 * pure-Java, LGPL port of LAME -- see Mp3Encoder's doc for why this replaced an earlier
 * JNI/libmp3lame plan).
 *
 * Deliberately bypasses Media3 Transformer for this one path. Transformer's encode-side
 * only targets codecs MediaCodec itself provides (no MP3 encoder exists on Android), so
 * this uses plain MediaExtractor + MediaCodec decode (stable, well-documented Android SDK,
 * not Media3) to get raw PCM, then feeds that to Mp3Encoder.
 *
 * This means AudioExtractor does NOT go through MediaJobManager/Transformer.Listener like
 * VideoTrimmer/VideoCompressor will — it needs its own progress/cancel plumbing. Callers
 * should run [extract] on a background thread/coroutine; it blocks.
 *
 * NOT tested on-device. MediaCodec's synchronous API shape here is the standard decode-loop
 * pattern, but this specific file has not been run against a real device/emulator.
 */
class AudioExtractor(
    private val context: Context,
    private val phase0Hooks: Phase0Hooks = Phase0Hooks(),
) {

    /**
     * Narrow Phase 0 synchronization seam used to cancel at real decode/encode boundaries.
     * Defaults are no-ops; no production behavior depends on these hooks.
     */
    class Phase0Hooks(
        val afterInputQueued: () -> Unit = {},
        val beforeEncodeChunk: () -> Unit = {},
        val onDecoderCreated: (codecName: String) -> Unit = {},
        val onPipelineInitialized: () -> Unit = {},
    )

    class Result(val outputPath: String, val durationUs: Long)

    /** Bitrate presets for the "pick a size vs. quality tradeoff" UI (per product request). */
    enum class BitratePreset(val kbps: Int, val label: String) {
        SMALLER_SIZE(96, "Smaller size"),
        STANDARD(128, "Standard"),
        ORIGINAL_QUALITY(320, "Original quality"),
    }

    /**
     * Suspend entry point for use with MediaJobManager.registerCoroutineJob. Runs the
     * blocking [extract] work, checking real coroutine cancellation (so MediaJobManager.cancel()
     * actually interrupts the decode loop, not just marks state as Cancelled).
     */
    suspend fun extractSuspending(
        inputPath: String,
        outputPath: String,
        bitrateKbps: Int = BitratePreset.STANDARD.kbps,
        onProgress: (Int) -> Unit,
    ): Result {
        val ctx = currentCoroutineContext()
        return extract(
            inputPath, outputPath, bitrateKbps,
            isCancelled = { !ctx.isActive },
            onProgress = onProgress,
        )
    }

    /**
     * @param onProgress called with 0-100 as decoding advances, from the calling thread.
     * @throws IllegalStateException if the input has no audio track, or on codec/IO failure.
     */
    fun extract(
        inputPath: String,
        outputPath: String,
        bitrateKbps: Int = BitratePreset.STANDARD.kbps,
        isCancelled: () -> Boolean = { false },
        onProgress: (Int) -> Unit = {},
    ): Result {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var codecStarted = false
        var encoder: Mp3Encoder? = null
        try {
            // Video rows supply MediaStore content:// URIs. Treating one as a filesystem path
            // makes MediaExtractor fail on scoped-storage devices before the job can report an
            // error. Let ContentResolver open it for content/resource schemes instead.
            val inputUri = Uri.parse(inputPath)
            try {
                if (inputUri.scheme == "content" || inputUri.scheme == "android.resource") {
                    extractor.setDataSource(context, inputUri, null)
                } else if (inputUri.scheme == "file") {
                    extractor.setDataSource(requireNotNull(inputUri.path))
                } else {
                    extractor.setDataSource(inputPath)
                }
            } catch (failure: Exception) {
                val category = when (failure) {
                    is java.io.FileNotFoundException -> MediaFailureCategory.SOURCE_NOT_FOUND
                    is SecurityException -> MediaFailureCategory.PERMISSION_DENIED
                    else -> MediaFailureCategory.SOURCE_UNREADABLE
                }
                throw MediaProcessingException(
                    category,
                    "Could not read audio source: $inputPath",
                    failure,
                )
            }

            val (trackIndex, format) = findAudioTrack(extractor)
                ?: throw MediaProcessingException(
                    MediaFailureCategory.NO_AUDIO_TRACK,
                    "No audio track found in $inputPath",
                )
            extractor.selectTrack(trackIndex)

            val mime = format.getString(MediaFormat.KEY_MIME)
                ?: error("Audio track has no MIME type")
            val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val channelCount = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            if (channelCount !in 1..2) {
                throw MediaProcessingException(
                    MediaFailureCategory.UNSUPPORTED_CHANNEL_LAYOUT,
                    "MP3 export supports mono and stereo audio, but this source has $channelCount channels",
                )
            }
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION))
                format.getLong(MediaFormat.KEY_DURATION) else 0L

            codec = try {
                MediaCodec.createDecoderByType(mime)
            } catch (failure: Exception) {
                throw MediaProcessingException(
                    MediaFailureCategory.CODEC_UNAVAILABLE,
                    "No decoder is available for $mime",
                    failure,
                )
            }
            phase0Hooks.onDecoderCreated(codec.name)
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                codecStarted = true
            } catch (failure: Exception) {
                throw MediaProcessingException(
                    MediaFailureCategory.CODEC_INIT_FAILED,
                    "Audio decoder failed to initialize: ${codec.name}",
                    failure,
                )
            }

            encoder = try {
                Mp3Encoder(sampleRate, channelCount, bitrateKbps)
            } catch (failure: Exception) {
                throw MediaProcessingException(
                    MediaFailureCategory.ENCODER_FAILED,
                    "MP3 encoder failed to initialize",
                    failure,
                )
            }
            phase0Hooks.onPipelineInitialized()
            File(outputPath).parentFile?.mkdirs()

            BufferedOutputStream(FileOutputStream(outputPath)).use { out ->
                runDecodeLoop(extractor, codec, encoder, out, durationUs, isCancelled, onProgress)
                // Flush only after a normal EOS. Cancellation/failure must not manufacture a
                // seemingly complete MP3 from an incomplete decode.
                encoder.flush(out)
            }

            FileLogger.i(TAG, "extract complete outputPath=$outputPath bitrateKbps=$bitrateKbps")
            return Result(outputPath, durationUs)
        } catch (e: Exception) {
            File(outputPath).delete()
            throw e
        } catch (e: LinkageError) {
            File(outputPath).delete()
            throw e
        } finally {
            runCatching { encoder?.close() }
                .onFailure { FileLogger.e(TAG, "MP3 encoder close failed", it) }
            if (codecStarted) {
                runCatching { codec?.stop() }
                    .onFailure { FileLogger.e(TAG, "audio decoder stop failed", it) }
            }
            runCatching { codec?.release() }
                .onFailure { FileLogger.e(TAG, "audio decoder release failed", it) }
            runCatching { extractor.release() }
                .onFailure { FileLogger.e(TAG, "MediaExtractor release failed", it) }
        }
    }

    private fun findAudioTrack(extractor: MediaExtractor): Pair<Int, MediaFormat>? {
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) return i to format
        }
        return null
    }

    private fun runDecodeLoop(
        extractor: MediaExtractor,
        codec: MediaCodec,
        encoder: Mp3Encoder,
        out: java.io.OutputStream,
        durationUs: Long,
        isCancelled: () -> Boolean,
        onProgress: (Int) -> Unit,
    ) {
        val bufferInfo = MediaCodec.BufferInfo()
        var sawInputEos = false
        var sawOutputEos = false

        while (!sawOutputEos) {
            if (isCancelled()) {
                FileLogger.i(TAG, "extract cancelled mid-decode")
                throw CancellationException("MP3 extraction cancelled")
            }

            // Feed input.
            if (!sawInputEos) {
                val inIndex = codec.dequeueInputBuffer(TIMEOUT_US)
                if (inIndex >= 0) {
                    val inBuffer = codec.getInputBuffer(inIndex)!!
                    val sampleSize = extractor.readSampleData(inBuffer, 0)
                    if (sampleSize < 0) {
                        codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        sawInputEos = true
                    } else {
                        val presentationTimeUs = extractor.sampleTime
                        codec.queueInputBuffer(inIndex, 0, sampleSize, presentationTimeUs, 0)
                        extractor.advance()
                        phase0Hooks.afterInputQueued()
                        if (isCancelled()) {
                            FileLogger.i(TAG, "extract cancelled after decoder input was queued")
                            throw CancellationException("MP3 extraction cancelled during decode")
                        }
                    }
                }
            }

            // Drain output.
            val outIndex = codec.dequeueOutputBuffer(bufferInfo, TIMEOUT_US)
            if (outIndex >= 0) {
                if (bufferInfo.size > 0) {
                    val outBuffer = codec.getOutputBuffer(outIndex)!!
                    // LAME consumes 16-bit interleaved PCM. Reject other codec output
                    // encodings rather than writing distorted/corrupt MP3 audio.
                    val outputFormat = codec.getOutputFormat(outIndex)
                    val encoding = if (outputFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                        outputFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                    } else AudioFormat.ENCODING_PCM_16BIT
                    if (encoding != AudioFormat.ENCODING_PCM_16BIT) {
                        throw MediaProcessingException(
                            MediaFailureCategory.UNSUPPORTED_PCM_FORMAT,
                            "Audio decoder produced unsupported PCM encoding: $encoding",
                        )
                    }
                    val pcmBytes = ByteArray(bufferInfo.size)
                    outBuffer.position(bufferInfo.offset)
                    outBuffer.limit(bufferInfo.offset + bufferInfo.size)
                    outBuffer.get(pcmBytes)
                    phase0Hooks.beforeEncodeChunk()
                    if (isCancelled()) {
                        FileLogger.i(TAG, "extract cancelled immediately before MP3 encoding")
                        throw CancellationException("MP3 extraction cancelled during encoding")
                    }
                    encoder.encodeChunk(pcmBytes, 0, pcmBytes.size, out)
                }
                codec.releaseOutputBuffer(outIndex, false)

                if (durationUs > 0) {
                    val pct = ((bufferInfo.presentationTimeUs.toDouble() / durationUs) * 100)
                        .toInt().coerceIn(0, 100)
                    onProgress(pct)
                }

                if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                    sawOutputEos = true
                }
            }
        }
        onProgress(100)
    }
}
