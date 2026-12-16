package com.watermelon.mediatools.job

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.ExportResult
import com.watermelon.mediatools.engine.classifyMedia3Conversion
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(UnstableApi::class)
class MediaTransformEvidenceTest {

    @Test
    fun bothPresentTracksTransmuxed_isTransmuxNotStreamCopy() {
        assertEquals(
            MediaConversionClassification.TRANSMUX,
            classifyMedia3Conversion(
                ExportResult.CONVERSION_PROCESS_TRANSMUXED,
                ExportResult.CONVERSION_PROCESS_TRANSMUXED,
            ),
        )
    }

    @Test
    fun transmuxedVideoWithAbsentAudio_isTransmux() {
        assertEquals(
            MediaConversionClassification.TRANSMUX,
            classifyMedia3Conversion(
                ExportResult.CONVERSION_PROCESS_NA,
                ExportResult.CONVERSION_PROCESS_TRANSMUXED,
            ),
        )
    }

    @Test
    fun bothPresentTracksTranscoded_isTranscode() {
        assertEquals(
            MediaConversionClassification.TRANSCODE,
            classifyMedia3Conversion(
                ExportResult.CONVERSION_PROCESS_TRANSCODED,
                ExportResult.CONVERSION_PROCESS_TRANSCODED,
            ),
        )
    }

    @Test
    fun differentProcessesAcrossTracks_isMixed() {
        assertEquals(
            MediaConversionClassification.MIXED,
            classifyMedia3Conversion(
                ExportResult.CONVERSION_PROCESS_TRANSMUXED,
                ExportResult.CONVERSION_PROCESS_TRANSCODED,
            ),
        )
    }

    @Test
    fun media3CombinedProcess_isMixed() {
        assertEquals(
            MediaConversionClassification.MIXED,
            classifyMedia3Conversion(
                ExportResult.CONVERSION_PROCESS_NA,
                ExportResult.CONVERSION_PROCESS_TRANSMUXED_AND_TRANSCODED,
            ),
        )
    }

    @Test
    fun noOutputTracks_isUnknown() {
        assertEquals(
            MediaConversionClassification.UNKNOWN,
            classifyMedia3Conversion(
                ExportResult.CONVERSION_PROCESS_NA,
                ExportResult.CONVERSION_PROCESS_NA,
            ),
        )
    }

    @Test
    fun unknownFutureConversionValue_doesNotFabricateClassification() {
        assertEquals(
            MediaConversionClassification.UNKNOWN,
            classifyMedia3Conversion(99, ExportResult.CONVERSION_PROCESS_NA),
        )
    }
}
