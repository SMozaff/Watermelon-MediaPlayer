package com.watermelon.mediatools.engine

/** User-facing/status-reporting availability for an engine. */
data class EngineAvailabilityInfo(
    val engineId: MediaEngineId,
    val availability: MediaEngineAvailability,
    val reason: String? = null,
    val supportsMp3: Boolean = false,
    val supportsTrim: Boolean = false,
    val supportsCompress: Boolean = false,
    val experimental: Boolean = false,
    val details: Map<String, String> = emptyMap(),
) {
    fun supports(operation: MediaOperation): Boolean = when (operation) {
        MediaOperation.EXTRACT_MP3 -> supportsMp3
        MediaOperation.TRIM -> supportsTrim
        MediaOperation.COMPRESS -> supportsCompress
    }
}

interface EngineAvailabilityProvider {
    fun availability(engineId: MediaEngineId): EngineAvailabilityInfo
    fun all(): List<EngineAvailabilityInfo>
}
