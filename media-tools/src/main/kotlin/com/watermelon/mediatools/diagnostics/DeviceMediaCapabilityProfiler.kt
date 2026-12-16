package com.watermelon.mediatools.diagnostics

import android.app.ActivityManager
import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

private val PHASE0_RELEVANT_MIME_TYPES = setOf(
    "video/avc",
    "video/hevc",
    "video/x-vnd.on2.vp9",
    "video/av01",
    "audio/mp4a-latm",
    "audio/mpeg",
)

enum class CapabilityTruthLevel {
    ADVERTISED,
    INITIALIZED,
    SUCCESSFULLY_PROCESSED,
    BENCHMARKED,
}

data class CapabilityTruth(
    val advertised: Boolean,
    val initialized: Boolean,
    val successfullyProcessed: Boolean = false,
    val benchmarked: Boolean = false,
) {
    val highestLevel: CapabilityTruthLevel
        get() = when {
            benchmarked -> CapabilityTruthLevel.BENCHMARKED
            successfullyProcessed -> CapabilityTruthLevel.SUCCESSFULLY_PROCESSED
            initialized -> CapabilityTruthLevel.INITIALIZED
            else -> CapabilityTruthLevel.ADVERTISED
        }
}

data class DeviceCapabilityProfile(
    val schemaVersion: Int,
    val manufacturer: String,
    val model: String,
    val device: String,
    val sdkInt: Int,
    val supportedAbis: List<String>,
    val availableProcessors: Int,
    val memoryClassMb: Int,
    val largeMemoryClassMb: Int,
    val totalMemoryBytes: Long,
    val lowRamDevice: Boolean,
    val codecs: List<CodecCapabilityRecord>,
)

data class CodecCapabilityRecord(
    val name: String,
    val mimeType: String,
    val encoder: Boolean,
    val hardwareAccelerated: Boolean?,
    val softwareOnly: Boolean?,
    val vendor: Boolean?,
    val classificationBasis: String,
    val profiles: List<CodecProfileLevelRecord>,
    val colorFormats: List<Int>,
    val bitrateRange: NumericRangeRecord?,
    val widthRange: NumericRangeRecord?,
    val heightRange: NumericRangeRecord?,
    val frameRateRange: DecimalRangeRecord?,
    val maxInputChannelCount: Int?,
    val complexityRange: NumericRangeRecord?,
    val qualityRange: NumericRangeRecord?,
    val supportedBitrateModes: List<String>,
    val truth: CapabilityTruth,
    val initializationErrorType: String?,
)

data class CodecProfileLevelRecord(
    val profile: Int,
    val level: Int,
)

data class NumericRangeRecord(
    val lower: Long,
    val upper: Long,
)

data class DecimalRangeRecord(
    val lower: Double,
    val upper: Double,
)

/**
 * Local-only Phase 0 Android media capability profiler.
 *
 * It deliberately collects no serial number, Android ID, advertising ID, account, network
 * address, location or other unique identifier. Hardware/software/vendor codec classification
 * uses platform flags only on API 29+, where Android exposes them. On older releases those
 * fields are null instead of applying an undocumented codec-name heuristic.
 *
 * ADVERTISED means MediaCodecList exposes the codec/MIME capability. INITIALIZED means
 * MediaCodec.createByCodecName successfully instantiated the component and it could be released.
 * SUCCESSFULLY_PROCESSED and BENCHMARKED remain false here; operation/benchmark evidence raises
 * those truth levels later rather than treating advertisement as proof.
 */
class DeviceMediaCapabilityProfiler(
    private val context: Context,
) {

    fun profile(): DeviceCapabilityProfile {
        val activityManager = context.getSystemService(ActivityManager::class.java)
        val memoryInfo = ActivityManager.MemoryInfo().also(activityManager::getMemoryInfo)

        return DeviceCapabilityProfile(
            schemaVersion = 1,
            manufacturer = Build.MANUFACTURER,
            model = Build.MODEL,
            device = Build.DEVICE,
            sdkInt = Build.VERSION.SDK_INT,
            supportedAbis = Build.SUPPORTED_ABIS.toList(),
            availableProcessors = Runtime.getRuntime().availableProcessors(),
            memoryClassMb = activityManager.memoryClass,
            largeMemoryClassMb = activityManager.largeMemoryClass,
            totalMemoryBytes = memoryInfo.totalMem,
            lowRamDevice = activityManager.isLowRamDevice,
            codecs = inspectCodecs(),
        )
    }

    fun exportJson(
        destination: File,
        profile: DeviceCapabilityProfile = profile(),
    ): File {
        destination.parentFile?.mkdirs()
        destination.writeText(profile.toJson().toString(2))
        return destination
    }

    private fun inspectCodecs(): List<CodecCapabilityRecord> {
        val codecInfos = MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos
        return codecInfos
            .flatMap { codecInfo ->
                codecInfo.supportedTypes
                    .filter { it.lowercase() in PHASE0_RELEVANT_MIME_TYPES }
                    .mapNotNull { mimeType ->
                        inspectCodecMime(codecInfo, mimeType)
                    }
            }
            .sortedWith(compareBy<CodecCapabilityRecord> { it.mimeType }.thenBy { it.encoder }.thenBy { it.name })
    }

    private fun inspectCodecMime(
        codecInfo: MediaCodecInfo,
        mimeType: String,
    ): CodecCapabilityRecord? {
        val capabilities = runCatching { codecInfo.getCapabilitiesForType(mimeType) }.getOrNull()
            ?: return null
        val init = initialize(codecInfo.name)
        val classification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            CodecClassification(
                hardwareAccelerated = codecInfo.isHardwareAccelerated,
                softwareOnly = codecInfo.isSoftwareOnly,
                vendor = codecInfo.isVendor,
                basis = "PLATFORM_API_29_PLUS",
            )
        } else {
            CodecClassification(
                hardwareAccelerated = null,
                softwareOnly = null,
                vendor = null,
                basis = "UNAVAILABLE_BELOW_API_29",
            )
        }

        val video = runCatching { capabilities.videoCapabilities }.getOrNull()
        val audio = runCatching { capabilities.audioCapabilities }.getOrNull()
        val encoder = if (codecInfo.isEncoder) {
            runCatching { capabilities.encoderCapabilities }.getOrNull()
        } else {
            null
        }

        return CodecCapabilityRecord(
            name = codecInfo.name,
            mimeType = mimeType.lowercase(),
            encoder = codecInfo.isEncoder,
            hardwareAccelerated = classification.hardwareAccelerated,
            softwareOnly = classification.softwareOnly,
            vendor = classification.vendor,
            classificationBasis = classification.basis,
            profiles = capabilities.profileLevels.map {
                CodecProfileLevelRecord(profile = it.profile, level = it.level)
            },
            colorFormats = capabilities.colorFormats.toList(),
            bitrateRange = (video?.bitrateRange ?: audio?.bitrateRange)?.let {
                NumericRangeRecord(it.lower.toLong(), it.upper.toLong())
            },
            widthRange = video?.supportedWidths?.let {
                NumericRangeRecord(it.lower.toLong(), it.upper.toLong())
            },
            heightRange = video?.supportedHeights?.let {
                NumericRangeRecord(it.lower.toLong(), it.upper.toLong())
            },
            frameRateRange = video?.supportedFrameRates?.let {
                DecimalRangeRecord(it.lower.toDouble(), it.upper.toDouble())
            },
            maxInputChannelCount = audio?.maxInputChannelCount,
            complexityRange = encoder?.complexityRange?.let {
                NumericRangeRecord(it.lower.toLong(), it.upper.toLong())
            },
            qualityRange =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    encoder?.qualityRange?.let {
                        NumericRangeRecord(it.lower.toLong(), it.upper.toLong())
                    }
                } else {
                    null
                },
            supportedBitrateModes = encoder?.let(::supportedBitrateModes).orEmpty(),
            truth = CapabilityTruth(
                advertised = true,
                initialized = init.errorType == null,
            ),
            initializationErrorType = init.errorType,
        )
    }

    private fun initialize(codecName: String): InitializationResult {
        var codec: MediaCodec? = null
        return try {
            codec = MediaCodec.createByCodecName(codecName)
            InitializationResult(errorType = null)
        } catch (error: Exception) {
            InitializationResult(errorType = error.javaClass.simpleName)
        } catch (error: LinkageError) {
            InitializationResult(errorType = error.javaClass.simpleName)
        } finally {
            runCatching { codec?.release() }
        }
    }

    private fun supportedBitrateModes(
        encoder: MediaCodecInfo.EncoderCapabilities,
    ): List<String> = buildList {
        if (encoder.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ)) {
            add("CQ")
        }
        if (encoder.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)) {
            add("VBR")
        }
        if (encoder.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)) {
            add("CBR")
        }
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            encoder.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR_FD)
        ) {
            add("CBR_FD")
        }
    }

    private data class CodecClassification(
        val hardwareAccelerated: Boolean?,
        val softwareOnly: Boolean?,
        val vendor: Boolean?,
        val basis: String,
    )

    private data class InitializationResult(
        val errorType: String?,
    )
}

private fun DeviceCapabilityProfile.toJson(): JSONObject = JSONObject()
    .put("schemaVersion", schemaVersion)
    .put(
        "device",
        JSONObject()
            .put("manufacturer", manufacturer)
            .put("model", model)
            .put("device", device)
            .put("sdkInt", sdkInt)
            .put("supportedAbis", JSONArray(supportedAbis))
            .put("availableProcessors", availableProcessors)
            .put("memoryClassMb", memoryClassMb)
            .put("largeMemoryClassMb", largeMemoryClassMb)
            .put("totalMemoryBytes", totalMemoryBytes)
            .put("lowRamDevice", lowRamDevice),
    )
    .put("codecs", JSONArray(codecs.map { it.toJson() }))

private fun CodecCapabilityRecord.toJson(): JSONObject = JSONObject()
    .put("name", name)
    .put("mimeType", mimeType)
    .put("encoder", encoder)
    .putNullable("hardwareAccelerated", hardwareAccelerated)
    .putNullable("softwareOnly", softwareOnly)
    .putNullable("vendor", vendor)
    .put("classificationBasis", classificationBasis)
    .put(
        "profiles",
        JSONArray(
            profiles.map { profile ->
                JSONObject().put("profile", profile.profile).put("level", profile.level)
            },
        ),
    )
    .put("colorFormats", JSONArray(colorFormats))
    .putNullable("bitrateRange", bitrateRange?.toJson())
    .putNullable("widthRange", widthRange?.toJson())
    .putNullable("heightRange", heightRange?.toJson())
    .putNullable("frameRateRange", frameRateRange?.toJson())
    .putNullable("maxInputChannelCount", maxInputChannelCount)
    .putNullable("complexityRange", complexityRange?.toJson())
    .putNullable("qualityRange", qualityRange?.toJson())
    .put("supportedBitrateModes", JSONArray(supportedBitrateModes))
    .put(
        "truth",
        JSONObject()
            .put("advertised", truth.advertised)
            .put("initialized", truth.initialized)
            .put("successfullyProcessed", truth.successfullyProcessed)
            .put("benchmarked", truth.benchmarked)
            .put("highestLevel", truth.highestLevel.name),
    )
    .putNullable("initializationErrorType", initializationErrorType)

private fun NumericRangeRecord.toJson(): JSONObject =
    JSONObject().put("lower", lower).put("upper", upper)

private fun DecimalRangeRecord.toJson(): JSONObject =
    JSONObject().put("lower", lower).put("upper", upper)

private fun JSONObject.putNullable(name: String, value: Any?): JSONObject =
    put(name, value ?: JSONObject.NULL)
