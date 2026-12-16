package com.watermelon.mediatools.benchmark

import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.watermelon.mediatools.diagnostics.DeviceMediaCapabilityProfiler
import com.watermelon.mediatools.engine.AndroidMediaEngine
import com.watermelon.mediatools.engine.CompressionPreset
import com.watermelon.mediatools.engine.MediaEngineRegistry
import com.watermelon.mediatools.engine.MediaEngineSelector
import com.watermelon.mediatools.job.MediaConversionClassification
import com.watermelon.mediatools.job.MediaFailureCategory
import com.watermelon.mediatools.job.MediaJob
import com.watermelon.mediatools.job.MediaJobManager
import com.watermelon.mediatools.job.MediaJobState
import com.watermelon.mediatools.output.OutputFileStore
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Phase0MediaBenchmarkInstrumentedTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val instrumentationContext = instrumentation.context
    private val targetContext = instrumentation.targetContext

    @Test
    fun benchmarkSupport_statisticsPreserveFailuresAndMeasuredCounts() {
        val device = DeviceMediaCapabilityProfiler(targetContext).profile().toDeviceEvidence()
        val fixture = FixtureEvidence("fixture", "fixture.mp4", "sha", 100L)
        val timing = BenchmarkTiming(null, null, 10.0, 2.0, 15.0)
        val env = captureEnvironment(targetContext)
        val memory = MemoryObservation(1, 50L, 1L, 2L, 3L)
        val records = listOf(
            recordForSupportTest(device, fixture, timing, env, memory, BenchmarkStatus.PASS, 0),
            recordForSupportTest(device, fixture, timing.copy(totalDurationMs = 25.0), env, memory, BenchmarkStatus.FAIL, 1),
            recordForSupportTest(device, fixture, timing.copy(totalDurationMs = 35.0), env, memory, BenchmarkStatus.CANCELLED, 2),
        )

        val summary = summarize(records).single()
        assertEquals(3, summary.measuredCount)
        assertEquals(1, summary.successCount)
        assertEquals(1, summary.failureCount)
        assertEquals(1, summary.cancelledCount)
        assertEquals(15.0, summary.successfulTotalDuration!!.meanMs, 0.0001)
        assertTrue(
            "one successful timing sample must remain statistically limited",
            summary.statisticallyLimited,
        )
    }

    /**
     * Opt-in evidence run. Merge-blocking connectedAndroidTest compiles this test but skips the
     * expensive repetitions unless runPhase0Benchmarks=true is supplied by the dedicated
     * evidence workflow or a physical-device operator.
     */
    @Test
    fun phase0CurrentEngineBaseline() {
        // Normal connectedAndroidTest compiles and executes this method as a cheap
        // smoke return. The dedicated evidence workflow rewrites the compile-time androidTest
        // config in its ephemeral checkout before building the test APK. This avoids AGP's
        // custom instrumentation-argument USER_CURRENT (-2) issue and avoids runtime asset
        // visibility ambiguity while pinning the measured commit directly into bytecode.
        if (!Phase0BenchmarkExecutionConfig.enabled) return

        val repetitions = maxOf(3, Phase0BenchmarkExecutionConfig.repetitions)
        val commit = Phase0BenchmarkExecutionConfig.commit.takeIf { it.isNotBlank() }
        val runId = UUID.randomUUID().toString()
        val evidenceDirectory = requireNotNull(targetContext.getExternalFilesDir("phase0-benchmarks"))
        evidenceDirectory.deleteRecursively()
        evidenceDirectory.mkdirs()

        val profiler = DeviceMediaCapabilityProfiler(targetContext)
        val codecProfile = profiler.profile()
        val capabilitiesFile = File(evidenceDirectory, "device-capabilities.json")
        profiler.exportJson(capabilitiesFile, codecProfile)

        val fixtureCatalog = FixtureCatalog(instrumentationContext)
        val (fixtureFile, fixtureEvidence) = fixtureCatalog.copyVerified(
            id = "h264_aac_720p_30",
            destinationDirectory = File(targetContext.cacheDir, "phase0-benchmark-fixtures"),
        )
        val source = prepareSource(fixtureFile)
        val records = mutableListOf<Phase0BenchmarkRecord>()

        try {
            // Warm-up is preserved in raw evidence but excluded from summary statistics.
            records += runMp3(runId, commit, codecProfile, fixtureEvidence, source, warmup = true, repetition = 0)
            records += runTrim(runId, commit, codecProfile, fixtureEvidence, source, warmup = true, repetition = 0)
            records += runCompression(runId, commit, codecProfile, fixtureEvidence, source, warmup = true, repetition = 0)

            repeat(repetitions) { index ->
                val repetition = index + 1
                records += runMp3(runId, commit, codecProfile, fixtureEvidence, source, false, repetition)
                records += runTrim(runId, commit, codecProfile, fixtureEvidence, source, false, repetition)
                records += runCompression(runId, commit, codecProfile, fixtureEvidence, source, false, repetition)
            }
        } finally {
            source.cleanup()
            fixtureFile.delete()
        }

        profiler.exportJson(
            capabilitiesFile,
            applyBenchmarkTruth(codecProfile, records),
        )
        val (raw, summary) = writeBenchmarkEvidence(evidenceDirectory, records)
        val publicEvidenceKey = commit ?: runId
        val publicRelativePath = "Download/Watermelon/phase0-evidence/$publicEvidenceKey/"
        publishEvidenceToDownloads(
            files = listOf(raw, summary, capabilitiesFile),
            relativePath = publicRelativePath,
        )
        println("PHASE0_BENCHMARK_RAW=${raw.absolutePath}")
        println("PHASE0_BENCHMARK_SUMMARY=${summary.absolutePath}")
        println("PHASE0_CAPABILITIES=${capabilitiesFile.absolutePath}")
        println("PHASE0_PUBLIC_EVIDENCE_DIR=/storage/emulated/0/$publicRelativePath")
        println("PHASE0_BENCHMARK_SUMMARY_JSON=${summary.readText()}")

        assertTrue(raw.isFile && raw.length() > 0L)
        assertTrue(summary.isFile && summary.length() > 0L)
        assertEquals(3 * (repetitions + 1), records.size)
    }

    private fun runMp3(
        runId: String,
        commit: String?,
        codecProfile: com.watermelon.mediatools.diagnostics.DeviceCapabilityProfile,
        fixture: FixtureEvidence,
        source: BenchmarkSource,
        warmup: Boolean,
        repetition: Int,
    ): Phase0BenchmarkRecord {
        val timing = BenchmarkTimingCapture(queueLatencyApplicable = true)
        val memorySampler = Phase0MemorySampler()
        val decoderName = AtomicReference<String?>(null)
        val manager = benchmarkManager(
            timing = timing,
            hooks = AndroidMediaEngine.Hooks(
                onAudioDecoderCreated = decoderName::set,
                onAudioPipelineInitialized = timing::markInitializationComplete,
            ),
        )

        return runMeasuredJob(
            runId = runId,
            commit = commit,
            codecProfile = codecProfile,
            fixture = fixture,
            operation = BenchmarkOperation.MP3,
            parameters = mapOf("bitrateKbps" to 128),
            warmup = warmup,
            repetition = repetition,
            timing = timing,
            memorySampler = memorySampler,
            codecResolver = { job ->
                val decoder = decoderName.get()
                Triple(
                    decoder?.let { "decoder=$it;encoder=java-lame-v3.98.4" },
                    classifyCodecPath(
                        codecProfile = codecProfile,
                        encoderNames = emptyList(),
                        conversionClassification = null,
                        mp3DecoderName = decoder,
                    ),
                    null,
                )
            },
        ) {
            timing.markInvocation()
            manager.extractAudio(
                inputUri = source.inputPath,
                originalDisplayName = fixture.file,
                bitrateKbps = 128,
            ) to manager
        }
    }

    private fun runTrim(
        runId: String,
        commit: String?,
        codecProfile: com.watermelon.mediatools.diagnostics.DeviceCapabilityProfile,
        fixture: FixtureEvidence,
        source: BenchmarkSource,
        warmup: Boolean,
        repetition: Int,
    ): Phase0BenchmarkRecord {
        val timing = BenchmarkTimingCapture(queueLatencyApplicable = false)
        val memorySampler = Phase0MemorySampler()
        val manager = benchmarkManager(
            timing = timing,
            hooks = AndroidMediaEngine.Hooks(
                afterTransformerStart = { timing.markProcessingStarted() },
            ),
        )

        return runMeasuredJob(
            runId = runId,
            commit = commit,
            codecProfile = codecProfile,
            fixture = fixture,
            operation = BenchmarkOperation.TRIM,
            parameters = mapOf(
                "startMs" to 0L,
                "endMs" to 1_500L,
                "startIsVerifiedKeyframe" to true,
            ),
            warmup = warmup,
            repetition = repetition,
            timing = timing,
            memorySampler = memorySampler,
            codecResolver = { job -> transformCodecEvidence(job, codecProfile) },
        ) {
            timing.markInvocation()
            var id: String? = null
            instrumentation.runOnMainSync {
                id = manager.trim(
                    inputUri = source.uri.toString(),
                    originalDisplayName = fixture.file,
                    startMs = 0L,
                    endMs = 1_500L,
                    startIsVerifiedKeyframe = true,
                )
            }
            requireNotNull(id) to manager
        }
    }

    private fun runCompression(
        runId: String,
        commit: String?,
        codecProfile: com.watermelon.mediatools.diagnostics.DeviceCapabilityProfile,
        fixture: FixtureEvidence,
        source: BenchmarkSource,
        warmup: Boolean,
        repetition: Int,
    ): Phase0BenchmarkRecord {
        val timing = BenchmarkTimingCapture(queueLatencyApplicable = false)
        val memorySampler = Phase0MemorySampler()
        val manager = benchmarkManager(
            timing = timing,
            hooks = AndroidMediaEngine.Hooks(
                afterTransformerStart = { timing.markProcessingStarted() },
            ),
        )

        return runMeasuredJob(
            runId = runId,
            commit = commit,
            codecProfile = codecProfile,
            fixture = fixture,
            operation = BenchmarkOperation.COMPRESS,
            parameters = mapOf("preset" to CompressionPreset.SMALL_FILE.name),
            warmup = warmup,
            repetition = repetition,
            timing = timing,
            memorySampler = memorySampler,
            codecResolver = { job -> transformCodecEvidence(job, codecProfile) },
        ) {
            timing.markInvocation()
            var id: String? = null
            instrumentation.runOnMainSync {
                id = manager.compress(
                    inputUri = source.uri.toString(),
                    originalDisplayName = fixture.file,
                    preset = CompressionPreset.SMALL_FILE,
                )
            }
            requireNotNull(id) to manager
        }
    }

    /**
     * Production composition for the benchmarked Android backend. The engine hooks remain the
     * Phase 0 observation seam; the job manager still owns staging, validation and publication.
     */
    private fun benchmarkManager(
        timing: BenchmarkTimingCapture,
        hooks: AndroidMediaEngine.Hooks,
    ): MediaJobManager {
        val engine = AndroidMediaEngine(targetContext, hooks = hooks)
        val registry = MediaEngineRegistry(listOf(engine))
        return MediaJobManager(
            outputFileStore = OutputFileStore(targetContext),
            appContext = null,
            phase0Hooks = timing.managerHooks(),
            engineRegistry = registry,
            engineSelector = MediaEngineSelector(registry),
        )
    }

    private fun runMeasuredJob(
        runId: String,
        commit: String?,
        codecProfile: com.watermelon.mediatools.diagnostics.DeviceCapabilityProfile,
        fixture: FixtureEvidence,
        operation: BenchmarkOperation,
        parameters: Map<String, Any?>,
        warmup: Boolean,
        repetition: Int,
        timing: BenchmarkTimingCapture,
        memorySampler: Phase0MemorySampler,
        codecResolver: (MediaJob) -> Triple<String?, String, MediaConversionClassification?>,
        starter: () -> Pair<String, MediaJobManager>,
    ): Phase0BenchmarkRecord {
        val environmentStart = captureEnvironment(targetContext)
        val cpuStart = environmentStart.processCpuTimeMs
        memorySampler.start()

        var job: MediaJob? = null
        var manager: MediaJobManager? = null
        var infrastructureFailure: Throwable? = null
        try {
            val (jobId, startedManager) = starter()
            manager = startedManager
            job = try {
                awaitTerminal(startedManager, jobId)
            } catch (failure: Throwable) {
                startedManager.cancel(jobId)
                infrastructureFailure = failure
                startedManager.jobs.value.firstOrNull { it.id == jobId }
            }
        } catch (failure: Throwable) {
            infrastructureFailure = failure
        } finally {
            timing.markTerminal()
        }

        val memory = memorySampler.stop()
        val environmentEnd = captureEnvironment(targetContext)
        val terminalJob = job
        val state = terminalJob?.state
        val status = when {
            infrastructureFailure != null -> BenchmarkStatus.FAIL
            state is MediaJobState.Completed -> BenchmarkStatus.PASS
            state is MediaJobState.Cancelled -> BenchmarkStatus.CANCELLED
            else -> BenchmarkStatus.FAIL
        }
        val failureCategory = when {
            infrastructureFailure != null -> MediaFailureCategory.UNKNOWN
            state is MediaJobState.Failed -> state.category
            state is MediaJobState.Cancelled -> MediaFailureCategory.CANCELLED
            else -> null
        }
        val failureReason = when {
            infrastructureFailure != null ->
                "${infrastructureFailure!!.javaClass.simpleName}: ${infrastructureFailure!!.message}"
            state is MediaJobState.Failed -> state.reason
            state is MediaJobState.Cancelled -> "Cancelled"
            else -> null
        }

        val outputUri = (state as? MediaJobState.Completed)?.outputUri?.let(Uri::parse)
        val outputBytes = outputUri?.let(::querySizeBytes)
        val codec = terminalJob?.let(codecResolver)
            ?: Triple<String?, String, MediaConversionClassification?>(null, "UNKNOWN", null)

        outputUri?.let { uri ->
            runCatching { targetContext.contentResolver.delete(uri, null, null) }
        }
        terminalJob?.let { manager?.dismiss(it.id) }

        return Phase0BenchmarkRecord(
            runId = runId,
            timestampUtc = utcTimestamp(),
            commit = commit,
            warmup = warmup,
            repetition = repetition,
            device = codecProfile.toDeviceEvidence(),
            fixture = fixture,
            operation = operation,
            parameters = parameters,
            result = BenchmarkResult(
                status = status,
                timing = timing.result(),
                inputBytes = fixture.inputBytes,
                outputBytes = outputBytes,
                memory = memory,
                processCpuTimeMs =
                    (environmentEnd.processCpuTimeMs - cpuStart).coerceAtLeast(0L),
                environmentStart = environmentStart,
                environmentEnd = environmentEnd,
                codec = codec.first,
                codecComponents = codecComponentNames(codec.first),
                codecPath = codec.second,
                conversionClassification = codec.third,
                failureCategory = failureCategory,
                failureReason = failureReason,
            ),
        )
    }

    private fun transformCodecEvidence(
        job: MediaJob,
        codecProfile: com.watermelon.mediatools.diagnostics.DeviceCapabilityProfile,
    ): Triple<String?, String, MediaConversionClassification?> {
        val completed = job.state as? MediaJobState.Completed
            ?: return Triple(null, "UNKNOWN", null)
        val evidence = completed.transformEvidence
            ?: return Triple(null, "UNKNOWN", null)
        val names = listOfNotNull(evidence.videoEncoderName, evidence.audioEncoderName)
        val codecText = buildList {
            evidence.videoEncoderName?.let { add("videoEncoder=$it") }
            evidence.audioEncoderName?.let { add("audioEncoder=$it") }
            evidence.videoMimeType?.let { add("videoMime=$it") }
            evidence.audioMimeType?.let { add("audioMime=$it") }
        }.joinToString(";").takeIf { it.isNotBlank() }

        return Triple(
            codecText,
            classifyCodecPath(
                codecProfile = codecProfile,
                encoderNames = names,
                conversionClassification = evidence.classification,
            ),
            evidence.classification,
        )
    }

    private fun awaitTerminal(manager: MediaJobManager, id: String): MediaJob = runBlocking {
        withTimeout(180_000L) {
            manager.jobs
                .map { jobs -> jobs.firstOrNull { it.id == id } }
                .filterNotNull()
                .first { candidate ->
                    candidate.state is MediaJobState.Completed ||
                        candidate.state is MediaJobState.Failed ||
                        candidate.state is MediaJobState.Cancelled
                }
        }
    }

    private fun publishEvidenceToDownloads(
        files: List<File>,
        relativePath: String,
    ) {
        // Hosted Phase 0 evidence runs on API 34. On pre-Q physical devices the raw files
        // remain in the test app's external-files directory and must be collected during
        // instrumentation; RELATIVE_PATH/Downloads publication is unavailable there.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return

        val resolver = targetContext.contentResolver
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        files.forEach { file ->
            resolver.delete(
                collection,
                "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND " +
                    "${MediaStore.MediaColumns.RELATIVE_PATH} = ?",
                arrayOf(file.name, relativePath),
            )
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = requireNotNull(resolver.insert(collection, values)) {
                "Could not create public Phase 0 evidence row for ${file.name}"
            }
            try {
                requireNotNull(resolver.openOutputStream(uri)).use { output ->
                    file.inputStream().use { input -> input.copyTo(output) }
                }
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                check(resolver.update(uri, values, null, null) > 0) {
                    "Could not finalize public Phase 0 evidence ${file.name}"
                }
            } catch (failure: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw failure
            }
        }
    }

    private fun querySizeBytes(uri: Uri): Long? =
        targetContext.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.SIZE),
            null,
            null,
            null,
        )?.use { cursor ->
            if (!cursor.moveToFirst()) null
            else cursor.getLong(0).takeIf { it >= 0L }
        }

    private fun prepareSource(file: File): BenchmarkSource {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return BenchmarkSource(
                uri = Uri.fromFile(file),
                inputPath = file.absolutePath,
                cleanup = {},
            )
        }

        val resolver = targetContext.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "phase0-benchmark-${UUID.randomUUID()}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Watermelon/phase0-benchmark-source")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = requireNotNull(
            resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values),
        ) { "Could not create Phase 0 benchmark source MediaStore row" }

        try {
            requireNotNull(resolver.openOutputStream(uri)).use { output ->
                file.inputStream().use { input -> input.copyTo(output) }
            }
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            check(resolver.update(uri, values, null, null) > 0) {
                "Could not finalize Phase 0 benchmark source $uri"
            }
        } catch (failure: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw failure
        }

        return BenchmarkSource(
            uri = uri,
            inputPath = uri.toString(),
            cleanup = { runCatching { resolver.delete(uri, null, null) } },
        )
    }

    private fun recordForSupportTest(
        device: DeviceEvidence,
        fixture: FixtureEvidence,
        timing: BenchmarkTiming,
        env: EnvironmentSnapshot,
        memory: MemoryObservation,
        status: BenchmarkStatus,
        repetition: Int,
    ) = Phase0BenchmarkRecord(
        runId = "support-test",
        timestampUtc = "1970-01-01T00:00:00.000Z",
        commit = null,
        warmup = false,
        repetition = repetition,
        device = device,
        fixture = fixture,
        operation = BenchmarkOperation.MP3,
        parameters = emptyMap(),
        result = BenchmarkResult(
            status = status,
            timing = timing,
            inputBytes = fixture.inputBytes,
            outputBytes = null,
            memory = memory,
            processCpuTimeMs = 1L,
            environmentStart = env,
            environmentEnd = env,
            codec = null,
            codecComponents = emptyList(),
            codecPath = "UNKNOWN",
            conversionClassification = null,
            failureCategory =
                if (status == BenchmarkStatus.PASS) null else MediaFailureCategory.UNKNOWN,
            failureReason = null,
        ),
    )

    private data class BenchmarkSource(
        val uri: Uri,
        val inputPath: String,
        val cleanup: () -> Unit,
    )
}
