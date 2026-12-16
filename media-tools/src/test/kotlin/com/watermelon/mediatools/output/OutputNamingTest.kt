package com.watermelon.mediatools.output

import org.junit.Assert.assertEquals
import org.junit.Test

class OutputNamingTest {

    @Test
    fun trimAlwaysUsesMp4ContainerExtension() {
        assertEquals(
            "source_trimmed_00-00-01_00-00-02.mp4",
            OutputNaming.trimmedName("source.mkv", 1_000L, 2_000L),
        )
    }

    @Test
    fun compressionAlwaysUsesMp4ContainerExtension() {
        assertEquals(
            "source_compressed.mp4",
            OutputNaming.compressedName("source.webm"),
        )
    }

    @Test
    fun mp3ExtractionAlwaysUsesMp3Extension() {
        assertEquals(
            "source_audio.mp3",
            OutputNaming.extractedAudioName("source.mkv"),
        )
    }

    @Test
    fun sourceWithoutExtensionKeepsBaseName() {
        assertEquals(
            "source_compressed.mp4",
            OutputNaming.compressedName("source"),
        )
    }
}
