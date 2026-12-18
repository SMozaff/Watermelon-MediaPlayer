package com.watermelon.mediatools.engine

/**
 * User-selectable preference for one operation, including "inherit the global preference".
 *
 * [INHERIT] is distinct from [AUTO]: INHERIT defers to [EngineRoutingPolicy.globalPreference],
 * while AUTO is an explicit operation-level request for automatic selection.
 */
enum class EnginePreferenceOverride(val storageId: String) {
    INHERIT("inherit"),
    AUTO("auto"),
    ANDROID("android"),
    RUST("rust"),
    ;

    fun toPreferenceOrNull(): MediaEnginePreference? = when (this) {
        INHERIT -> null
        AUTO -> MediaEnginePreference.AUTO
        ANDROID -> MediaEnginePreference.ANDROID
        RUST -> MediaEnginePreference.RUST
    }

    companion object {
        /** Tolerant lookup: unknown/absent values fall back to [INHERIT]. */
        fun fromStorageId(value: String?): EnginePreferenceOverride {
            val stored = value?.trim().orEmpty()
            return entries.firstOrNull { it.storageId == stored || it.name == stored } ?: INHERIT
        }

        fun fromPreference(preference: MediaEnginePreference): EnginePreferenceOverride = when (preference) {
            MediaEnginePreference.AUTO -> AUTO
            MediaEnginePreference.ANDROID -> ANDROID
            MediaEnginePreference.RUST -> RUST
        }
    }
}

/** Operation ids used by policy/diagnostics. Stable storage ids. */
enum class MediaToolOperation(val storageId: String, val operation: MediaOperation) {
    MP3_EXTRACT("mp3_extract", MediaOperation.EXTRACT_MP3),
    VIDEO_TRIM("video_trim", MediaOperation.TRIM),
    VIDEO_COMPRESS("video_compress", MediaOperation.COMPRESS),
    ;

    companion object {
        fun forOperation(operation: MediaOperation): MediaToolOperation = when (operation) {
            MediaOperation.EXTRACT_MP3 -> MP3_EXTRACT
            MediaOperation.TRIM -> VIDEO_TRIM
            MediaOperation.COMPRESS -> VIDEO_COMPRESS
        }
    }
}

/**
 * Authoritative routing policy snapshot. Captured when a job is submitted so settings changes
 * do not unpredictably alter a running job.
 */
data class EngineRoutingPolicy(
    val globalPreference: MediaEnginePreference = MediaEnginePreference.AUTO,
    val mp3Override: EnginePreferenceOverride = EnginePreferenceOverride.INHERIT,
    val trimOverride: EnginePreferenceOverride = EnginePreferenceOverride.INHERIT,
    val compressOverride: EnginePreferenceOverride = EnginePreferenceOverride.INHERIT,
    val autoFallbackEnabled: Boolean = false,
    val rustExperimentalEnabled: Boolean = false,
) {
    fun overrideFor(operation: MediaOperation): EnginePreferenceOverride = when (operation) {
        MediaOperation.EXTRACT_MP3 -> mp3Override
        MediaOperation.TRIM -> trimOverride
        MediaOperation.COMPRESS -> compressOverride
    }

    companion object {
        val ProductionDefault = EngineRoutingPolicy()
    }
}

/** Result of resolving an effective preference for one request. */
data class ResolvedEnginePreference(
    val requestedPreference: MediaEnginePreference,
    val source: PreferenceResolutionSource,
)

enum class PreferenceResolutionSource(val storageId: String) {
    JOB_REQUEST("job_request"),
    OPERATION_OVERRIDE("operation_override"),
    GLOBAL("global"),
    DEFAULT_AUTO("default_auto"),
}

/** Resolves the effective engine preference. */
object EnginePreferenceResolver {
    fun resolve(
        operation: MediaOperation,
        explicitRequestPreference: MediaEnginePreference?,
        policy: EngineRoutingPolicy,
    ): ResolvedEnginePreference {
        if (explicitRequestPreference != null) {
            return ResolvedEnginePreference(explicitRequestPreference, PreferenceResolutionSource.JOB_REQUEST)
        }
        val override = policy.overrideFor(operation).toPreferenceOrNull()
        if (override != null) {
            return ResolvedEnginePreference(override, PreferenceResolutionSource.OPERATION_OVERRIDE)
        }
        // Global preference is explicit when not AUTO? It's still the global value; source is GLOBAL.
        return ResolvedEnginePreference(policy.globalPreference, PreferenceResolutionSource.GLOBAL)
    }
}
