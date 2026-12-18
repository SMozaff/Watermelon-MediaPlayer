package com.watermelon.mediatools.diagnostics

import android.app.ActivityManager
import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import com.watermelon.mediatools.engine.EngineAvailabilityInfo
import com.watermelon.mediatools.engine.EngineAvailabilityProvider
import com.watermelon.mediatools.engine.EngineRoutingPolicy
import com.watermelon.mediatools.engine.MediaEngineAvailability
import com.watermelon.mediatools.engine.MediaEngineId
import com.watermelon.mediatools.engine.MediaOperation
import com.watermelon.mediatools.engine.MediaWorkRequest
import java.util.concurrent.ConcurrentHashMap

data class DeviceRuntimeSnapshot(
    val apiLevel: Int = Build.VERSION.SDK_INT,
    val supportedAbis: List<String> = Build.SUPPORTED_ABIS.toList(),
    val isTelevision: Boolean = false,
    val availableMemoryMb: Long? = null,
    val lowRamDevice: Boolean = false,
    val thermalStatus: Int? = null,
)

data class CodecSupportSummary(
    val mimeType: String,
    val encoder: Boolean,
    val decoder: Boolean,
    val hardwareAccelerated: Boolean? = null,
    val softwareOnly: Boolean? = null,
    val maxChannels: Int? = null,
    val sampleRates: List<Int> = emptyList(),
)

data class DeviceCapabilityReport(
    val runtime: DeviceRuntimeSnapshot,
    val codecs: List<CodecSupportSummary>,
    val engines: List<EngineAvailabilityInfo>,
    val policy: EngineRoutingPolicy,
    val notes: List<String> = emptyList(),
)

class DeviceCapabilityService(
    private val context: Context,
    private val availabilityProvider: EngineAvailabilityProvider,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    @Volatile private var cachedCodecs: List<CodecSupportSummary>? = null
    @Volatile private var cachedAtMs: Long = 0L
    private val cacheTtlMs = 5 * 60 * 1000L

    fun runtimeSnapshot(): DeviceRuntimeSnapshot {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val mem = ActivityManager.MemoryInfo()
        val availableMb = runCatching {
            if (am != null) {
                am.getMemoryInfo(mem)
                mem.availMem / (1024L * 1024L)
            } else null
        }.getOrNull()
        val lowRam = runCatching { am?.isLowRamDevice == true }.getOrDefault(false)
        val isTv = context.packageManager?.hasSystemFeature("android.software.leanback") == true
        val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                val ps = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
                ps?.currentThermalStatus
            }.getOrNull()
        } else null
        return DeviceRuntimeSnapshot(
            isTelevision = isTv,
            availableMemoryMb = availableMb,
            lowRamDevice = lowRam,
            thermalStatus = thermal,
        )
    }

    fun codecSummaries(): List<CodecSupportSummary> {
        val now = nowMs()
        val cached = cachedCodecs
        if (cached != null && now - cachedAtMs < cacheTtlMs) return cached
        val built = inspectCodecs()
        cachedCodecs = built
        cachedAtMs = now
        return built
    }

    fun report(policy: EngineRoutingPolicy): DeviceCapabilityReport {
        return DeviceCapabilityReport(
            runtime = runtimeSnapshot(),
            codecs = codecSummaries(),
            engines = availabilityProvider.all(),
            policy = policy,
        )
    }

    fun supportsMime(mime: String, encoder: Boolean): Boolean {
        val needle = mime.lowercase()
        return codecSummaries().any { it.mimeType.lowercase() == needle && if (encoder) it.encoder else it.decoder }
    }

    fun evaluateRequestConstraints(request: MediaWorkRequest): List<String> {
        val reasons = mutableListOf<String>()
        val runtime = runtimeSnapshot()
        // Resource guard: on low-RAM/critical thermal devices avoid preferring experimental heavy paths automatically.
        if (runtime.lowRamDevice) reasons += "low_ram"
        val thermal = runtime.thermalStatus
        if (thermal != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && thermal >= android.os.PowerManager.THERMAL_STATUS_SEVERE) {
            reasons += "thermal_severe"
        }
        return reasons
    }

    private fun inspectCodecs(): List<CodecSupportSummary> {
        return runCatching {
            val list = MediaCodecList(MediaCodecList.ALL_CODECS)
            list.codecInfos.flatMap { info ->
                info.supportedTypes.mapNotNull { type ->
                    val caps = runCatching { info.getCapabilitiesForType(type) }.getOrNull() ?: return@mapNotNull null
                    val isHw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) info.isHardwareAccelerated else null
                    val isSw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) info.isSoftwareOnly else null
                    val audio = runCatching { caps.audioCapabilities }.getOrNull()
                    CodecSupportSummary(
                        mimeType = type,
                        encoder = info.isEncoder,
                        decoder = !info.isEncoder,
                        hardwareAccelerated = isHw,
                        softwareOnly = isSw,
                        maxChannels = audio?.maxInputChannelCount,
                        sampleRates = audio?.supportedSampleRates?.toList() ?: emptyList(),
                    )
                }
            }.groupBy { Triple(it.mimeType.lowercase(), it.encoder, it.decoder) }
                .map { (_, v) ->
                    v.first().copy(
                        hardwareAccelerated = v.firstOrNull { it.hardwareAccelerated == true }?.hardwareAccelerated ?: v.first().hardwareAccelerated,
                        softwareOnly = if (v.any { it.softwareOnly == false }) false else v.first().softwareOnly,
                        maxChannels = v.mapNotNull { it.maxChannels }.maxOrNull(),
                        sampleRates = v.flatMap { it.sampleRates }.distinct().sorted(),
                    )
                }
                .sortedBy { it.mimeType }
        }.getOrElse { emptyList() }
    }
}
