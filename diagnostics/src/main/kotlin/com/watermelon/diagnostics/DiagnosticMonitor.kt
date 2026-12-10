package com.watermelon.diagnostics

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.AtomicFile
import androidx.annotation.RequiresApi
import com.watermelon.common.util.FileLogger
import java.io.File
import java.io.OutputStream
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class RuntimeHealth(
    val sampledAt: Long, val uptimeMs: Long, val javaUsedBytes: Long, val javaMaxBytes: Long,
    val nativeBytes: Long, val pssKiB: Long, val freeStorageBytes: Long,
    val cpuPercentOneCore: Int?, val lowMemory: Boolean, val mainDelayMs: Long
)
data class DiagnosticDashboard(
    val enabled: Boolean, val detailedCrashes: Boolean, val health: RuntimeHealth?,
    val crashCount: Int, val sessionCount: Int, val exits: List<String>,
    val events: List<String>, val lastCrash: String?, val storageBytes: Long
)

/** Process-owned local monitoring; normal writes on a worker; fatal capture is best effort. */
class DiagnosticMonitor(private val app: Application, private val version: String, private val recoveryOnly: Boolean = false) {
    private val prefs = app.getSharedPreferences("diagnostics_prefs", 0)
    private val directory = File(app.noBackupFilesDir, "diagnostics")
    private val startedAt = SystemClock.elapsedRealtime()
    private val session = "${System.currentTimeMillis()}-${Process.myPid()}"
    private val journal = DiagnosticJournal()
    private val enabled = AtomicBoolean(prefs.getBoolean("enabled", true))
    private val detailed = AtomicBoolean(prefs.getBoolean("detailed_crashes", false))
    private val installed = AtomicBoolean(false)
    private val fatal = AtomicBoolean(false)
    private val dirty = AtomicBoolean(false)
    private val foreground = AtomicInteger(0)
    private val pendingPing = AtomicLong(0)
    private val delayMs = AtomicLong(0)
    private val stallReported = AtomicBoolean(false)
    private val worker = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "watermelon-diagnostics").apply { isDaemon = true }
    }
    private val main = Handler(Looper.getMainLooper())
    private val diskLock = Any()
    @Volatile private var health: RuntimeHealth? = null
    private var lastSample = 0L
    private var lastCpu = 0L
    private var lastCpuTime = 0L

    fun install() {
        if (recoveryOnly || !installed.compareAndSet(false, true)) return
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                if (enabled.get() && fatal.compareAndSet(false, true)) captureManagedCrash(thread, error)
            } catch (_: Throwable) {
                // Never replace the original failure.
            } finally {
                if (previous != null) previous.uncaughtException(thread, error)
                else {
                    Process.killProcess(Process.myPid())
                    kotlin.system.exitProcess(10)
                }
            }
        }
        FileLogger.installDiagnosticObserver { level, tag, message, error ->
            if (enabled.get()) runCatching {
                append(DiagnosticLogPolicy.fromLog(System.currentTimeMillis(), level, tag, message, error))
            }
        }
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, state: Bundle?) = lifecycle(activity, "created")
            override fun onActivityStarted(activity: Activity) {
                foreground.incrementAndGet()
                lifecycle(activity, "started")
            }
            override fun onActivityResumed(activity: Activity) = lifecycle(activity, "resumed")
            override fun onActivityPaused(activity: Activity) = lifecycle(activity, "paused")
            override fun onActivityStopped(activity: Activity) {
                if (foreground.updateAndGet { (it - 1).coerceAtLeast(0) } == 0) {
                    pendingPing.set(0)
                    stallReported.set(false)
                }
                lifecycle(activity, "stopped")
            }
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = lifecycle(activity, "save_state")
            override fun onActivityDestroyed(activity: Activity) = lifecycle(activity, "destroyed")
        })
        event("process_start")
        worker.scheduleWithFixedDelay({ runCatching { tick() } }, 0, 2, TimeUnit.SECONDS)
    }
    private fun lifecycle(activity: Activity, stage: String) {
        event("activity_${stage}_${activity.javaClass.simpleName}")
    }
    fun event(code: String, value: Long? = null, level: String = "INFO") {
        if (enabled.get()) append(DiagnosticEvent(System.currentTimeMillis(), level, "Diagnostics", code, value))
    }
    private fun append(event: DiagnosticEvent) { journal.add(event); dirty.set(true) }
    fun setEnabled(value: Boolean) {
        enabled.set(value)
        prefs.edit().putBoolean("enabled", value).apply()
        if (value) event("monitor_enabled")
        else { pendingPing.set(0); stallReported.set(false); health = null }
    }
    fun setDetailedCrashes(value: Boolean) {
        detailed.set(value)
        prefs.edit().putBoolean("detailed_crashes", value).apply()
    }
    private fun tick() {
        if (!enabled.get()) return
        val now = SystemClock.elapsedRealtime()
        if (foreground.get() > 0) {
            val pending = pendingPing.get()
            if (pending == 0L && pendingPing.compareAndSet(0L, now)) {
                main.post {
                    if (pendingPing.compareAndSet(now, 0L)) {
                        val delay = SystemClock.elapsedRealtime() - now
                        delayMs.set(delay)
                        if (stallReported.getAndSet(false)) event("main_stall_recovered", delay)
                    }
                }
            } else if (pending > 0L && now - pending >= 5_000 && stallReported.compareAndSet(false, true)) {
                delayMs.set(now - pending)
                event("main_stall_suspected", now - pending, "WARN")
                Looper.getMainLooper().thread.stackTrace.take(16).forEach {
                    event("main_frame_${it.className}.${it.methodName}".take(150))
                }
            }
            if (now - lastSample >= 15_000 || health == null) sample(now)
        }
        if (dirty.getAndSet(false)) {
            synchronized(diskLock) {
                if (enabled.get()) {
                    directory.mkdirs()
                    writeAtomic(File(directory, "session-$session.txt"), sessionText())
                    prune("session-", 6)
                    prune("crash-", 8)
                    prune("raw-", 8)
                }
            }
        }
    }
    private fun sample(now: Long) {
        val runtime = Runtime.getRuntime()
        val cpu = Process.getElapsedCpuTime()
        val percent = if (lastCpuTime == 0L || now <= lastCpuTime) null
            else (((cpu - lastCpu).coerceAtLeast(0) * 100) / (now - lastCpuTime)).toInt()
        lastCpu = cpu; lastCpuTime = now
        val memory = ActivityManager.MemoryInfo()
        app.getSystemService(ActivityManager::class.java)?.getMemoryInfo(memory)
        val snapshot = RuntimeHealth(System.currentTimeMillis(), now - startedAt,
            runtime.totalMemory() - runtime.freeMemory(), runtime.maxMemory(), Debug.getNativeHeapAllocatedSize(),
            Debug.getPss(), app.noBackupFilesDir.usableSpace, percent, memory.lowMemory, delayMs.get())
        health = snapshot; lastSample = now
        event("heap_used_bytes", snapshot.javaUsedBytes)
        event("native_heap_bytes", snapshot.nativeBytes)
        event("pss_kib", snapshot.pssKiB)
        event("free_storage_bytes", snapshot.freeStorageBytes)
        percent?.let { event("cpu_percent_one_core", it.toLong()) }
        if (snapshot.lowMemory) event("system_low_memory", level = "WARN")
    }
    private fun sessionText() = buildString {
        appendLine("session=$session version=$version")
        journal.snapshot().forEach { appendLine(it.line()) }
    }.takeLast(96_000)
    internal fun captureManagedCrash(thread: Thread, error: Throwable) {
        // Separate file, never acquire worker diskLock from fatal handler.
        directory.mkdirs()
        val suffix = "${System.currentTimeMillis()}-${Process.myPid()}-${java.util.UUID.randomUUID()}"
        val body = buildString {
            appendLine("session=$session version=$version time_ms=${System.currentTimeMillis()}")
            appendLine("main_thread=${thread === Looper.getMainLooper().thread}")
            appendLine(safeStack(error))
            appendLine("Recent events:")
            appendLine(sessionText())
        }
        writeAtomic(File(directory, "crash-$suffix.txt"), body.take(144_000))
        if (detailed.get()) writeAtomic(File(directory, "raw-$suffix.txt"), error.stackTraceToString().take(128_000))
        prune("crash-", 8); prune("raw-", 8)
    }
    private fun writeAtomic(file: File, content: String) {
        val atomic = AtomicFile(file)
        val stream = atomic.startWrite()
        try {
            stream.write(content.toByteArray(Charsets.UTF_8))
            atomic.finishWrite(stream)
        } catch (error: Throwable) {
            atomic.failWrite(stream)
            throw error
        }
    }
    private fun reports(prefix: String) = directory.listFiles().orEmpty()
        .filter { it.isFile && it.name.startsWith(prefix) && it.extension == "txt" }
        .sortedByDescending { it.name }
    private fun prune(prefix: String, keep: Int) { reports(prefix).drop(keep).forEach { it.delete() } }

    fun dashboard(): DiagnosticDashboard = synchronized(diskLock) {
        val crashes = reports("crash-")
        DiagnosticDashboard(enabled.get(), detailed.get(), health, crashes.size, reports("session-").size,
            exitSummary(), if (recoveryOnly) reports("session-").firstOrNull()?.let { file ->
                runCatching { file.readLines().takeLast(60).asReversed() }.getOrDefault(emptyList())
            }.orEmpty() else journal.snapshot().takeLast(60).asReversed().map { it.line() },
            crashes.firstOrNull()?.let { runCatching { it.readText().take(24_000) }.getOrNull() },
            directory.listFiles().orEmpty().filter { it.isFile }.sumOf { it.length() })
    }
    fun clearHistory() = synchronized(diskLock) {
        journal.clear(); dirty.set(false)
        directory.listFiles().orEmpty().filter { it.isFile }.forEach { it.delete() }
        legacyFiles().forEach { it.delete() }
        prefs.edit().putLong("cleared_at", System.currentTimeMillis()).apply()
    }
    private fun legacyFiles(): List<File> = (app.getExternalFilesDir(null) ?: app.filesDir)
        .listFiles().orEmpty().filter { it.isFile && (it.name == "watermelon.log" ||
            (it.name.startsWith("watermelon_crash_") && it.extension == "txt")) }
        .sortedByDescending { it.lastModified() }

    private fun exitSummary(): List<String> {
        if (Build.VERSION.SDK_INT < 30) return listOf("Historical OS exits unavailable before API 30")
        return runCatching { exitRecords().map(::exitLine) }.getOrElse { listOf("OS exit history unavailable") }
    }
    @RequiresApi(30)
    private fun exitRecords(): List<ApplicationExitInfo> = app.getSystemService(ActivityManager::class.java)
        ?.getHistoricalProcessExitReasons(app.packageName, 0, 12).orEmpty()
        .filter { it.timestamp > prefs.getLong("cleared_at", 0L) }
    @RequiresApi(30)
    private fun exitLine(info: ApplicationExitInfo): String {
        val reason = when (info.reason) {
            ApplicationExitInfo.REASON_CRASH -> "JAVA_CRASH"
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "NATIVE_CRASH"
            ApplicationExitInfo.REASON_ANR -> "ANR"
            ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
            ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT_SELF"
            ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
            ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED"
            ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INITIALIZATION_FAILURE"
            else -> "REASON_${info.reason}"
        }
        return "${info.timestamp} $reason pid=${info.pid} status=${info.status} pssKiB=${info.pss} rssKiB=${info.rss} importance=${info.importance}"
    }
    /** Explicit document-picker export; sensitive messages/OS traces are excluded by default. */
    fun export(output: OutputStream, includeSensitive: Boolean) = synchronized(diskLock) {
        ZipOutputStream(output).use { zip ->
            fun textEntry(name: String, value: String) {
                zip.putNextEntry(ZipEntry(name)); zip.write(value.toByteArray(Charsets.UTF_8)); zip.closeEntry()
            }
            fun fileEntry(name: String, file: File, max: Int) {
                zip.putNextEntry(ZipEntry(name))
                file.inputStream().use { input ->
                    val buffer = ByteArray(8192)
                    var left = max
                    while (left > 0) {
                        val read = input.read(buffer, 0, minOf(buffer.size, left))
                        if (read <= 0) break
                        zip.write(buffer, 0, read); left -= read
                    }
                }
                zip.closeEntry()
            }
            textEntry("summary.txt", buildString {
                appendLine("Watermelon diagnostics schema=1 version=$version session=$session sdk=${Build.VERSION.SDK_INT}")
                appendLine("device=${Build.MANUFACTURER} ${Build.MODEL} android=${Build.VERSION.RELEASE} abi=${Build.SUPPORTED_ABIS.joinToString()}")
                appendLine("enabled=${enabled.get()} detailed_crashes=${detailed.get()} sensitive_export=$includeSensitive")
                appendLine("OS trace entries are capped at 512 KiB; legacy entries at 256 KiB; possible truncation.")
                appendLine("health=$health")
                appendLine("Previous OS exits (not all exits are crashes):")
                exitSummary().forEach { appendLine(it) }
            })
            textEntry("current-session.txt", sessionText())
            reports("session-").take(6).filterNot { it.name == "session-$session.txt" }
                .forEach { fileEntry("sessions/${it.name}", it, 96_000) }
            reports("crash-").take(8).forEach { fileEntry("crashes/${it.name}", it, 144_000) }
            if (includeSensitive) {
                reports("raw-").take(8).forEach { fileEntry("sensitive/${it.name}", it, 128_000) }
                legacyFiles().take(6).forEachIndexed { index, file ->
                    fileEntry("sensitive/legacy-$index.txt", file, 256_000)
                }
                if (Build.VERSION.SDK_INT >= 30) exportOsTraces(zip)
            }
        }
    }
    @RequiresApi(30)
    private fun exportOsTraces(zip: ZipOutputStream) {
        val records = runCatching { exitRecords() }.getOrDefault(emptyList()).take(6)
        for ((index, info) in records.withIndex()) {
            val bytes = runCatching {
                info.traceInputStream?.use { input ->
                    val buffer = java.io.ByteArrayOutputStream()
                    val block = ByteArray(8192)
                    var remaining = 512 * 1024
                    while (remaining > 0) {
                        val n = input.read(block, 0, minOf(block.size, remaining))
                        if (n <= 0) break
                        buffer.write(block, 0, n); remaining -= n
                    }
                    buffer.toByteArray()
                }
            }.getOrNull() ?: continue
            val extension = if (Build.VERSION.SDK_INT >= 31 && info.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) "pb" else "txt"
            zip.putNextEntry(ZipEntry("sensitive/os-exit-$index-${info.timestamp}.$extension"))
            zip.write(bytes); zip.closeEntry()
        }
    }
}
