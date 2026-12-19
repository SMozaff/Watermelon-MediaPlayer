package com.watermelon.app

import androidx.annotation.OptIn
import android.app.Application
import androidx.media3.common.util.UnstableApi
import com.watermelon.mediatools.diagnostics.DeviceCapabilityService
import com.watermelon.mediatools.engine.AndroidMediaEngine
import com.watermelon.mediatools.engine.EngineAvailabilityInfo
import com.watermelon.mediatools.engine.EngineAvailabilityProvider
import com.watermelon.mediatools.engine.EngineHealthStore
import com.watermelon.mediatools.engine.EngineRoutingPolicy
import com.watermelon.mediatools.engine.JsonEngineHealthStore
import com.watermelon.mediatools.engine.MediaEngineAvailability
import com.watermelon.mediatools.engine.MediaEngineId
import com.watermelon.mediatools.engine.MediaEnginePreference
import com.watermelon.mediatools.engine.EnginePreferenceOverride
import com.watermelon.mediatools.engine.MediaEngineRegistry
import com.watermelon.mediatools.engine.MediaEngineSelector
import com.watermelon.mediatools.engine.RustMediaEngine
import com.watermelon.mediatools.job.JsonMediaJobHistoryStore
import com.watermelon.mediatools.job.MediaJobHistory
import com.watermelon.mediatools.job.MediaJobManager
import com.watermelon.mediatools.output.OutputFileStore
import com.watermelon.mediatools.service.MediaJobService
import com.watermelon.storage.db.WatermelonDatabase
import com.watermelon.storage.prefs.FolderVisibilityStoreImpl
import java.io.File

/**
 * Composition root. This app has no DI framework (confirmed by audit during media-tools
 * development), so this is a plain singleton-holder, matching the app's existing style
 * (e.g. MainActivity constructing FolderVisibilityStoreImpl/repositories directly) rather
 * than introducing Hilt/Koin/etc. for one new module.
 *
 * MediaJobManager needs to be reachable from both MainActivity (screens/dialogs) and
 * MediaJobService (notification/cancel) without either owning the other's lifecycle --
 * an Application-scoped singleton is the simplest correct answer.
 */
@OptIn(UnstableApi::class)
class WatermelonApplication : Application() {

    lateinit var diagnostics: com.watermelon.diagnostics.DiagnosticMonitor
        private set

    lateinit var settingsStore: FolderVisibilityStoreImpl
        private set

    lateinit var outputFileStore: OutputFileStore
        private set

    lateinit var mediaJobManager: MediaJobManager
        private set

    /**
     * Immutable Phase 1 engine registry. Production registers only the Android system engine;
     * the RUST_NATIVE identity stays reserved until Phase 2 ships a real implementation.
     */
    lateinit var mediaEngines: MediaEngineRegistry
        private set

    lateinit var engineAvailabilityProvider: EngineAvailabilityProvider
        private set

    lateinit var engineHealthStore: EngineHealthStore
        private set

    lateinit var deviceCapabilityService: DeviceCapabilityService
        private set

    /**
     * The process's single [WatermelonDatabase].
     *
     * This used to be constructed by `AppDependencies`, which is Activity-scoped: every
     * Activity recreation (rotation, theme change, process restore) opened another
     * SQLiteOpenHelper over the same file, each with its own connection and page cache, and
     * an Activity destroyed mid-write could close a connection another component was still
     * using. SQLiteOpenHelper is designed to be a process singleton; owning it here also
     * lets the service-side repositories share it later. Lazy so a cold start that never
     * touches the library doesn't open the database at all.
     */
    val database: WatermelonDatabase by lazy { WatermelonDatabase(applicationContext) }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (::diagnostics.isInitialized) diagnostics.event("trim_memory", level.toLong(), "WARN")
    }

    override fun onCreate() {
        super.onCreate()
        // Recovery must not initialize the player, job manager or main-process monitor.
        // On older Android versions use the current PID's process name from ActivityManager.
        val processName = if (android.os.Build.VERSION.SDK_INT >= 28) Application.getProcessName()
            else getSystemService(android.app.ActivityManager::class.java)?.runningAppProcesses
                ?.firstOrNull { it.pid == android.os.Process.myPid() }?.processName
                ?: runCatching { java.io.File("/proc/self/cmdline").readText().substringBefore('\u0000') }.getOrNull()
        if (processName == "$packageName:diagnostics") {
            diagnostics = com.watermelon.diagnostics.DiagnosticMonitor(this,
                "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) ${BuildConfig.BUILD_TYPE} ${BuildConfig.DIAGNOSTICS_REVISION}", recoveryOnly = true)
            return
        }
        diagnostics = com.watermelon.diagnostics.DiagnosticMonitor(this, "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) ${BuildConfig.BUILD_TYPE} ${BuildConfig.DIAGNOSTICS_REVISION}")
        diagnostics.install()

        settingsStore = FolderVisibilityStoreImpl(applicationContext)

        outputFileStore = OutputFileStore(
            context = applicationContext,
            // These match SettingsPersistence exactly, so an export uses the destination the
            // user just selected in Settings rather than a stale duplicate preference store.
            mp3RelativePath = {
                getSharedPreferences("watermelon_prefs", MODE_PRIVATE)
                    .getString("mt_mp3_output_path", "Music/Watermelon") ?: "Music/Watermelon"
            },
            compressedRelativePath = {
                getSharedPreferences("watermelon_prefs", MODE_PRIVATE)
                    .getString("mt_compressed_output_path", "Movies/Watermelon/compressed")
                    ?: "Movies/Watermelon/compressed"
            },
            trimmedRelativePath = {
                getSharedPreferences("watermelon_prefs", MODE_PRIVATE)
                    .getString("mt_trimmed_output_path", "Movies/Watermelon/trimmed")
                    ?: "Movies/Watermelon/trimmed"
            },
        )

        val rustGateEnabled = isRustNativeGateEnabled()
        val androidEngine = AndroidMediaEngine(applicationContext)
        val rustEngine = RustMediaEngine(applicationContext)
        val engines = listOf<com.watermelon.mediatools.engine.MediaEngine>(androidEngine, rustEngine)
        mediaEngines = MediaEngineRegistry(engines)

        engineAvailabilityProvider = object : EngineAvailabilityProvider {
            override fun availability(engineId: MediaEngineId): EngineAvailabilityInfo {
                return when (engineId) {
                    MediaEngineId.ANDROID_SYSTEM -> EngineAvailabilityInfo(
                        engineId = engineId,
                        availability = MediaEngineAvailability.AVAILABLE,
                        reason = "Android system engine is available.",
                        supportsMp3 = true,
                        supportsTrim = true,
                        supportsCompress = true,
                        experimental = false,
                        details = mapOf("default" to "true"),
                    )
                    MediaEngineId.RUST_NATIVE -> {
                        if (!rustGateEnabled) {
                            EngineAvailabilityInfo(
                                engineId = engineId,
                                availability = MediaEngineAvailability.DISABLED,
                                reason = "Rust Native is disabled by the experimental gate.",
                                supportsMp3 = true,
                                supportsTrim = true,
                                supportsCompress = true,
                                experimental = true,
                                details = mapOf("gate" to "disabled"),
                            )
                        } else {
                            val probe = rustEngine.probeNativeAvailability()
                            if (probe == null) {
                                EngineAvailabilityInfo(
                                    engineId = engineId,
                                    availability = MediaEngineAvailability.AVAILABLE,
                                    reason = "Rust Native is available behind the experimental gate.",
                                    supportsMp3 = true,
                                    supportsTrim = true,
                                    supportsCompress = true,
                                    experimental = true,
                                    details = mapOf("gate" to "enabled"),
                                )
                            } else {
                                val msg = probe.reasons.firstOrNull()?.detail ?: "Rust Native is unavailable."
                                val availability = when {
                                    msg.contains("ABI", ignoreCase = true) -> MediaEngineAvailability.ABI_INCOMPATIBLE
                                    msg.contains("unavailable", ignoreCase = true) || msg.contains("library", ignoreCase = true) -> MediaEngineAvailability.NATIVE_LIBRARY_UNAVAILABLE
                                    else -> MediaEngineAvailability.UNSUPPORTED
                                }
                                EngineAvailabilityInfo(
                                    engineId = engineId,
                                    availability = availability,
                                    reason = msg,
                                    supportsMp3 = true,
                                    supportsTrim = true,
                                    supportsCompress = true,
                                    experimental = true,
                                    details = mapOf("gate" to "enabled"),
                                )
                            }
                        }
                    }
                }
            }

            override fun all(): List<EngineAvailabilityInfo> = listOf(
                availability(MediaEngineId.ANDROID_SYSTEM),
                availability(MediaEngineId.RUST_NATIVE),
            )
        }

        engineHealthStore = JsonEngineHealthStore(
            file = File(filesDir, "engine-health.json"),
            nativeEngineVersion = BuildConfig.VERSION_NAME,
        )
        deviceCapabilityService = DeviceCapabilityService(applicationContext, engineAvailabilityProvider)

        mediaJobManager = MediaJobManager(
            outputFileStore = outputFileStore,
            appContext = applicationContext,
            jobHistory = MediaJobHistory(
                JsonMediaJobHistoryStore(File(filesDir, "media-job-history.json"))
            ),
            engineRegistry = mediaEngines,
            engineSelector = MediaEngineSelector(
                registry = mediaEngines,
                availabilityProvider = engineAvailabilityProvider,
                capabilityService = deviceCapabilityService,
                healthStore = engineHealthStore,
            ),
            engineAvailabilityProvider = engineAvailabilityProvider,
            engineHealthStore = engineHealthStore,
            routingPolicyProvider = { readRoutingPolicy() },
        )

        // MediaJobService reads this static provider on its own onStartCommand (see that
        // class's doc for why it's a stopgap, not a real DI solution).
        MediaJobService.jobManagerProvider = { mediaJobManager }
    }

    fun isRustNativeGateEnabled(): Boolean {
        return File(filesDir, "enable_rust_native_engine").exists() ||
            File(filesDir, "enable_rust_mp3_engine").exists() ||
            getSharedPreferences("watermelon_prefs", MODE_PRIVATE)
                .getBoolean("internal_rust_mp3_engine_enabled", false)
    }

    fun readRoutingPolicy(): EngineRoutingPolicy {
        val prefs = getSharedPreferences("watermelon_prefs", MODE_PRIVATE)
        val global = MediaEnginePreference.fromStorageId(prefs.getString("mt_engine_preference", "auto"))
        val mp3 = EnginePreferenceOverride.fromStorageId(prefs.getString("mt_engine_mp3_override", "inherit"))
        val trim = EnginePreferenceOverride.fromStorageId(prefs.getString("mt_engine_trim_override", "inherit"))
        val compress = EnginePreferenceOverride.fromStorageId(prefs.getString("mt_engine_compress_override", "inherit"))
        val fallback = prefs.getBoolean("mt_engine_auto_fallback", false)
        return EngineRoutingPolicy(
            globalPreference = global,
            mp3Override = mp3,
            trimOverride = trim,
            compressOverride = compress,
            autoFallbackEnabled = fallback,
            rustExperimentalEnabled = isRustNativeGateEnabled(),
        )
    }
}
