package com.watermelon.mediatools.benchmark

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import com.watermelon.mediatools.diagnostics.CodecCapabilityRecord
import com.watermelon.mediatools.diagnostics.DeviceCapabilityProfile
import com.watermelon.mediatools.job.MediaConversionClassification
import com.watermelon.mediatools.job.MediaFailureCategory
import com.watermelon.mediatools.job.MediaJobManager
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.pow
import kotlin.math.sqrt
import org.json.JSONArray
import org.json.JSONObject

internal enum class BenchmarkOperation { MP3, TRIM, COMPRESS }

internal enum class BenchmarkStatus { PASS, FAIL, CANCELLED }

internal data class FixtureEvidence(
    val id: String,
    val file: String,
    val sha256: String,
    val inputBytes: Long,
)

internal data class DeviceEvidence(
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
)

internal data class EnvironmentSnapshot(
    val elapsedRealtimeNanos: Long,
    val processCpuTimeMs: Long,
    val thermalStatus: Int?,
    val batteryPercent: Double?,
    val charging: Boolean?,
    val powerSaveMode: Boolean,
)

internal data class MemoryObservation(
    val sampleCount: Int,
    val sampleIntervalMs: Long,
    val maxObservedPssKb: Long,
    val maxObservedJavaHeapBytes: Long,
    val maxObservedNativeHeapBytes: Long,
)

internal data class BenchmarkTiming(
    val queueLatencyMs: Double?,
    val initializationMs: Double?,
    val processingDurationMs: Double?,
    val publicationDurationMs: Double?,
    val totalDurationMs: Double,
)

internal data class BenchmarkResult(
    val status: BenchmarkStatus,
    val timing: BenchmarkTiming,
    val inputBytes: Long,
    val outputBytes: Long?,
    val memory: MemoryObservation,
    val processCpuTimeMs: Long,
    val environmentStart: EnvironmentSnapshot,
    val environmentEnd: EnvironmentSnapshot,
    val codec: String?,
    val codecComponents: List<String>,
    val codecPath: String,
    val conversionClassification: MediaConversionClassification?,
    val failureCategory: MediaFailureCategory?,
    val failureReason: String?,
)

internal data class Phase0BenchmarkRecord(
    val schemaVersion: Int = 1,
    val runId: String,
    val timestampUtc: String,
    val commit: String?,
    val warmup: Boolean,
    val repetition: Int,
    val device: DeviceEvidence,
    val fixture: FixtureEvidence,
    val operation: BenchmarkOperation,
    val parameters: Map<String, Any?>,
    val result: BenchmarkResult,
)

internal class BenchmarkTimingCapture(
    private val queueLatencyApplicable: Boolean = true,
) {
    private val invokedNanos = AtomicLong(UNSET)
    private val processingStartedNanos = AtomicLong(UNSET)
    private val initializationCompleteNanos = AtomicLong(UNSET)
    private val processingFinishedNanos = AtomicLong(UNSET)
    private val publicationStartedNanos = AtomicLong(UNSET)
    private val publicationFinishedNanos = AtomicLong(UNSET)
    private val terminalNanos = AtomicLong(UNSET)

    fun markInvocation() = markOnce(invokedNanos)

    fun markProcessingStarted() = markOnce(processingStartedNanos)

    fun markInitializationComplete() = markOnce(initializationCompleteNanos)

    fun markProcessingFinished() = markOnce(processingFinishedNanos)

    fun markPublicationStarted() = markOnce(publicationStartedNanos)

    fun markPublicationFinished() = markOnce(publicationFinishedNanos)

    fun markTerminal() = markOnce(terminalNanos)

    fun managerHooks(): MediaJobManager.Phase0Hooks =
        MediaJobManager.Phase0Hooks(
            onCoroutineWorkStarted = { markProcessingStarted() },
            onProcessingFinished = { markProcessingFinished() },
            onPublicationStarted = { markPublicationStarted() },
            onPublicationFinished = { _, _ -> markPublicationFinished() },
        )

    fun result(): BenchmarkTiming {
        val invoked = requireSet(invokedNanos, "invocation")
        val terminal = requireSet(terminalNanos, "terminal")
        return BenchmarkTiming(
            queueLatencyMs =
                if (queueLatencyApplicable) durationMs(invoked, processingStartedNanos.get()) else null,
            initializationMs = durationMs(processingStartedNanos.get(), initializationCompleteNanos.get()),
            processingDurationMs = durationMs(processingStartedNanos.get(), processingFinishedNanos.get()),
            publicationDurationMs = durationMs(publicationStartedNanos.get(), publicationFinishedNanos.get()),
            totalDurationMs = nanosToMs(terminal - invoked),
        )
    }

    private fun markOnce(target: AtomicLong) {
        target.compareAndSet(UNSET, SystemClock.elapsedRealtimeNanos())
    }

    private fun requireSet(target: AtomicLong, label: String): Long {
        val value = target.get()
        check(value != UNSET) { "Benchmark timing boundary '$label' was not recorded" }
        return value
    }

    private fun durationMs(start: Long, end: Long): Double? =
        if (start == UNSET || end == UNSET || end < start) null else nanosToMs(end - start)

    private fun nanosToMs(nanos: Long): Double = nanos / 1_000_000.0

    private companion object {
        const val UNSET = -1L
    }
}

/**
 * Samples memory at a fixed interval. The result is deliberately named maxObserved*: sampling
 * can miss an instantaneous peak and must never be reported as an exact process peak.
 */
internal class Phase0MemorySampler(
    private val sampleIntervalMs: Long = 50L,
) {
    private val running = AtomicBoolean(false)
    private val lock = Any()
    private var sampleCount = 0
    private var maxPssKb = 0L
    private var maxJavaHeapBytes = 0L
    private var maxNativeHeapBytes = 0L
    private var thread: Thread? = null

    fun start() {
        check(running.compareAndSet(false, true)) { "Memory sampler already running" }
        sampleOnce()
        thread = Thread(
            {
                while (running.get()) {
                    try {
                        Thread.sleep(sampleIntervalMs)
                    } catch (_: InterruptedException) {
                        if (!running.get()) break
                    }
                    if (running.get()) sampleOnce()
                }
            },
            "phase0-memory-sampler",
        ).also { sampler ->
            sampler.isDaemon = true
            sampler.start()
        }
    }

    fun stop(): MemoryObservation {
        if (running.compareAndSet(true, false)) {
            thread?.interrupt()
            thread?.join(1_000L)
        }
        sampleOnce()
        synchronized(lock) {
            return MemoryObservation(
                sampleCount = sampleCount,
                sampleIntervalMs = sampleIntervalMs,
                maxObservedPssKb = maxPssKb,
                maxObservedJavaHeapBytes = maxJavaHeapBytes,
                maxObservedNativeHeapBytes = maxNativeHeapBytes,
            )
        }
    }

    private fun sampleOnce() {
        val memoryInfo = Debug.MemoryInfo()
        Debug.getMemoryInfo(memoryInfo)
        val runtime = Runtime.getRuntime()
        val javaHeap = runtime.totalMemory() - runtime.freeMemory()
        val nativeHeap = Debug.getNativeHeapAllocatedSize()

        synchronized(lock) {
            sampleCount += 1
            maxPssKb = maxOf(maxPssKb, memoryInfo.totalPss.toLong())
            maxJavaHeapBytes = maxOf(maxJavaHeapBytes, javaHeap)
            maxNativeHeapBytes = maxOf(maxNativeHeapBytes, nativeHeap)
        }
    }
}

internal fun captureEnvironment(context: Context): EnvironmentSnapshot {
    val powerManager = context.getSystemService(PowerManager::class.java)
    val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
    val status = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
    val charging = if (status == -1) {
        null
    } else {
        status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
    }

    return EnvironmentSnapshot(
        elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos(),
        processCpuTimeMs = Process.getElapsedCpuTime(),
        thermalStatus =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                powerManager.currentThermalStatus
            } else {
                null
            },
        batteryPercent =
            if (level >= 0 && scale > 0) level.toDouble() * 100.0 / scale.toDouble() else null,
        charging = charging,
        powerSaveMode = powerManager.isPowerSaveMode,
    )
}

internal fun DeviceCapabilityProfile.toDeviceEvidence(): DeviceEvidence =
    DeviceEvidence(
        manufacturer = manufacturer,
        model = model,
        device = device,
        sdkInt = sdkInt,
        supportedAbis = supportedAbis,
        availableProcessors = availableProcessors,
        memoryClassMb = memoryClassMb,
        largeMemoryClassMb = largeMemoryClassMb,
        totalMemoryBytes = totalMemoryBytes,
        lowRamDevice = lowRamDevice,
    )

internal fun classifyCodecPath(
    codecProfile: DeviceCapabilityProfile,
    encoderNames: List<String>,
    conversionClassification: MediaConversionClassification?,
    mp3DecoderName: String? = null,
): String {
    if (
        encoderNames.isEmpty() &&
        conversionClassification == MediaConversionClassification.TRANSMUX
    ) {
        return "TRANSMUX"
    }

    val classifications = encoderNames.map { name -> classifyCodec(codecProfile.codecs, name) }
        .toMutableList()

    if (mp3DecoderName != null) {
        // MP3 encoding is always the java-lame software path. Combine it with the selected
        // Android decoder rather than claiming the whole pipeline is hardware accelerated.
        classifications += classifyCodec(codecProfile.codecs, mp3DecoderName)
        classifications += "SOFTWARE"
    }

    if (classifications.isEmpty()) return "UNKNOWN"
    if (classifications.any { it == "UNKNOWN" }) return "UNKNOWN"
    val unique = classifications.toSet()
    return if (unique.size == 1) unique.single() else "MIXED"
}

private fun classifyCodec(codecs: List<CodecCapabilityRecord>, codecName: String): String {
    val matches = codecs.filter { it.name == codecName }
    if (matches.any { it.hardwareAccelerated == true }) return "HARDWARE"
    if (matches.any { it.softwareOnly == true }) return "SOFTWARE"
    return "UNKNOWN"
}

internal fun codecComponentNames(codecEvidence: String?): List<String> =
    codecEvidence
        .orEmpty()
        .split(';')
        .mapNotNull { field ->
            val separator = field.indexOf('=')
            if (separator <= 0 || separator == field.lastIndex) {
                null
            } else {
                val key = field.substring(0, separator)
                val value = field.substring(separator + 1)
                if (key == "decoder" || key == "videoEncoder" || key == "audioEncoder") {
                    value
                } else {
                    null
                }
            }
        }
        .distinct()

/**
 * Promotes only codec components proven by successful benchmark records.
 *
 * Warm-up success is sufficient for SUCCESSFULLY_PROCESSED; BENCHMARKED requires a successful
 * measured (non-warm-up) repetition. Codec advertisement/initialization remain independent facts.
 */
internal fun applyBenchmarkTruth(
    profile: DeviceCapabilityProfile,
    records: List<Phase0BenchmarkRecord>,
): DeviceCapabilityProfile {
    val successfullyProcessed = records
        .filter { it.result.status == BenchmarkStatus.PASS }
        .flatMap { it.result.codecComponents }
        .toSet()
    val benchmarked = records
        .filter { !it.warmup && it.result.status == BenchmarkStatus.PASS }
        .flatMap { it.result.codecComponents }
        .toSet()

    return profile.copy(
        codecs = profile.codecs.map { codec ->
            codec.copy(
                truth = codec.truth.copy(
                    successfullyProcessed =
                        codec.truth.successfullyProcessed || codec.name in successfullyProcessed,
                    benchmarked = codec.truth.benchmarked || codec.name in benchmarked,
                ),
            )
        },
    )
}

internal class FixtureCatalog(private val instrumentationContext: Context) {
    private val manifest: JSONObject by lazy {
        val text = instrumentationContext.assets.open("media/manifest.json")
            .bufferedReader()
            .use { it.readText() }
        JSONObject(text)
    }

    fun copyVerified(id: String, destinationDirectory: File): Pair<File, FixtureEvidence> {
        val fixture = fixtureObject(id)
        val filename = fixture.getString("file")
        val expectedSha = fixture.getString("sha256")
        val expectedBytes = fixture.getLong("fileSizeBytes")
        destinationDirectory.mkdirs()
        val destination = File(destinationDirectory, filename)
        instrumentationContext.assets.open("media/$filename").use { input ->
            destination.outputStream().use { output -> input.copyTo(output) }
        }

        val actualSha = sha256(destination)
        check(actualSha == expectedSha) {
            "Fixture $id checksum mismatch expected=$expectedSha actual=$actualSha"
        }
        check(destination.length() == expectedBytes) {
            "Fixture $id size mismatch expected=$expectedBytes actual=${destination.length()}"
        }
        return destination to FixtureEvidence(
            id = id,
            file = filename,
            sha256 = expectedSha,
            inputBytes = expectedBytes,
        )
    }

    private fun fixtureObject(id: String): JSONObject {
        val fixtures = manifest.getJSONArray("fixtures")
        for (index in 0 until fixtures.length()) {
            val fixture = fixtures.getJSONObject(index)
            if (fixture.getString("id") == id) return fixture
        }
        error("Unknown fixture id: $id")
    }
}

internal data class DurationStatistics(
    val count: Int,
    val meanMs: Double,
    val medianMs: Double,
    val minMs: Double,
    val maxMs: Double,
    val standardDeviationMs: Double,
)

internal data class OperationSummary(
    val operation: BenchmarkOperation,
    val measuredCount: Int,
    val successCount: Int,
    val failureCount: Int,
    val cancelledCount: Int,
    val statisticallyLimited: Boolean,
    val successfulTotalDuration: DurationStatistics?,
)

internal fun summarize(records: List<Phase0BenchmarkRecord>): List<OperationSummary> =
    BenchmarkOperation.entries.mapNotNull { operation ->
        val measured = records.filter { !it.warmup && it.operation == operation }
        if (measured.isEmpty()) return@mapNotNull null
        val successDurations = measured
            .filter { it.result.status == BenchmarkStatus.PASS }
            .map { it.result.timing.totalDurationMs }
        OperationSummary(
            operation = operation,
            measuredCount = measured.size,
            successCount = measured.count { it.result.status == BenchmarkStatus.PASS },
            failureCount = measured.count { it.result.status == BenchmarkStatus.FAIL },
            cancelledCount = measured.count { it.result.status == BenchmarkStatus.CANCELLED },
            // Performance statistics are derived only from successful measured runs.
            // Three attempts with one success are not statistically meaningful for timing.
            statisticallyLimited = successDurations.size < 3,
            successfulTotalDuration = durationStatistics(successDurations),
        )
    }

internal fun durationStatistics(values: List<Double>): DurationStatistics? {
    if (values.isEmpty()) return null
    val sorted = values.sorted()
    val mean = values.average()
    val median =
        if (sorted.size % 2 == 1) {
            sorted[sorted.size / 2]
        } else {
            (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) / 2.0
        }
    val variance = values.sumOf { (it - mean).pow(2) } / values.size.toDouble()
    return DurationStatistics(
        count = values.size,
        meanMs = mean,
        medianMs = median,
        minMs = sorted.first(),
        maxMs = sorted.last(),
        standardDeviationMs = sqrt(variance),
    )
}

internal fun writeBenchmarkEvidence(
    directory: File,
    records: List<Phase0BenchmarkRecord>,
): Pair<File, File> {
    directory.mkdirs()
    val raw = File(directory, "raw-results.json")
    val summary = File(directory, "summary.json")
    raw.writeText(
        JSONObject()
            .put("schemaVersion", 1)
            .put("records", JSONArray(records.map { it.toJson() }))
            .toString(2),
    )
    summary.writeText(
        JSONObject()
            .put("schemaVersion", 1)
            .put("summaries", JSONArray(summarize(records).map { it.toJson() }))
            .toString(2),
    )
    return raw to summary
}

internal fun utcTimestamp(): String =
    SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }.format(Date())

internal fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

private fun Phase0BenchmarkRecord.toJson(): JSONObject =
    JSONObject()
        .put("schemaVersion", schemaVersion)
        .put("runId", runId)
        .put("timestamp", timestampUtc)
        .putNullable("commit", commit)
        .put("warmup", warmup)
        .put("repetition", repetition)
        .put("device", device.toJson())
        .put("fixture", fixture.toJson())
        .put("operation", operation.name)
        .put("parameters", JSONObject(parameters))
        .put("result", result.toJson())

private fun DeviceEvidence.toJson(): JSONObject =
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
        .put("lowRamDevice", lowRamDevice)

private fun FixtureEvidence.toJson(): JSONObject =
    JSONObject()
        .put("id", id)
        .put("file", file)
        .put("sha256", sha256)
        .put("inputBytes", inputBytes)

private fun BenchmarkResult.toJson(): JSONObject =
    JSONObject()
        .put("status", status.name)
        .put("timing", timing.toJson())
        .put("inputBytes", inputBytes)
        .putNullable("outputBytes", outputBytes)
        .put("memory", memory.toJson())
        .put("processCpuTimeMs", processCpuTimeMs)
        .put("environmentStart", environmentStart.toJson())
        .put("environmentEnd", environmentEnd.toJson())
        .putNullable("codec", codec)
        .put("codecComponents", JSONArray(codecComponents))
        .put("codecPath", codecPath)
        .putNullable("conversionClassification", conversionClassification?.name)
        .putNullable("failureCategory", failureCategory?.name)
        .putNullable("failureReason", failureReason)

private fun BenchmarkTiming.toJson(): JSONObject =
    JSONObject()
        .putNullable("queueLatencyMs", queueLatencyMs)
        .putNullable("initializationMs", initializationMs)
        .putNullable("processingDurationMs", processingDurationMs)
        .putNullable("publicationDurationMs", publicationDurationMs)
        .put("totalDurationMs", totalDurationMs)

private fun MemoryObservation.toJson(): JSONObject =
    JSONObject()
        .put("sampleCount", sampleCount)
        .put("sampleIntervalMs", sampleIntervalMs)
        .put("maxObservedPssKb", maxObservedPssKb)
        .put("maxObservedJavaHeapBytes", maxObservedJavaHeapBytes)
        .put("maxObservedNativeHeapBytes", maxObservedNativeHeapBytes)

private fun EnvironmentSnapshot.toJson(): JSONObject =
    JSONObject()
        .put("elapsedRealtimeNanos", elapsedRealtimeNanos)
        .put("processCpuTimeMs", processCpuTimeMs)
        .putNullable("thermalStatus", thermalStatus)
        .putNullable("batteryPercent", batteryPercent)
        .putNullable("charging", charging)
        .put("powerSaveMode", powerSaveMode)

private fun OperationSummary.toJson(): JSONObject =
    JSONObject()
        .put("operation", operation.name)
        .put("count", measuredCount)
        .put("successCount", successCount)
        .put("failureCount", failureCount)
        .put("cancelledCount", cancelledCount)
        .put("statisticallyLimited", statisticallyLimited)
        .putNullable("successfulTotalDuration", successfulTotalDuration?.toJson())

private fun DurationStatistics.toJson(): JSONObject =
    JSONObject()
        .put("count", count)
        .put("meanMs", meanMs)
        .put("medianMs", medianMs)
        .put("minMs", minMs)
        .put("maxMs", maxMs)
        .put("standardDeviationMs", standardDeviationMs)

private fun JSONObject.putNullable(name: String, value: Any?): JSONObject =
    put(name, value ?: JSONObject.NULL)
