package com.watermelon.mediatools.job

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.ExportException
import com.watermelon.mediatools.engine.classifyTransformerFailure
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(UnstableApi::class)
class MediaFailureTaxonomyTest {

    @Test
    fun unsupportedEncoder_isCodecUnavailable() {
        assertEquals(
            MediaFailureCategory.CODEC_UNAVAILABLE,
            classifyTransformerFailure(ExportException.ERROR_CODE_ENCODING_FORMAT_UNSUPPORTED),
        )
    }

    @Test
    fun encoderInitializationFailure_isCodecInitFailed() {
        assertEquals(
            MediaFailureCategory.CODEC_INIT_FAILED,
            classifyTransformerFailure(ExportException.ERROR_CODE_ENCODER_INIT_FAILED),
        )
    }

    @Test
    fun encodingFailure_isEncoderFailed() {
        assertEquals(
            MediaFailureCategory.ENCODER_FAILED,
            classifyTransformerFailure(ExportException.ERROR_CODE_ENCODING_FAILED),
        )
    }

    @Test
    fun unsupportedDecoderFormat_isSourceUnsupported() {
        assertEquals(
            MediaFailureCategory.SOURCE_UNSUPPORTED,
            classifyTransformerFailure(ExportException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED),
        )
    }

    @Test
    fun muxerFailures_areMuxerFailed() {
        listOf(
            ExportException.ERROR_CODE_MUXING_FAILED,
            ExportException.ERROR_CODE_MUXING_TIMEOUT,
            ExportException.ERROR_CODE_MUXING_APPEND,
        ).forEach { errorCode ->
            assertEquals(
                MediaFailureCategory.MUXER_FAILED,
                classifyTransformerFailure(errorCode),
            )
        }
    }

    @Test
    fun unknownTransformerFailure_doesNotFabricatePrecision() {
        assertEquals(
            MediaFailureCategory.TRANSFORM_FAILED,
            classifyTransformerFailure(ExportException.ERROR_CODE_FAILED_RUNTIME_CHECK),
        )
    }
}
