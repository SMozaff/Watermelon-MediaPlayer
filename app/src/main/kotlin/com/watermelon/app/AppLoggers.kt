package com.watermelon.app

import android.content.Context
import android.util.Log
import androidx.activity.ComponentActivity
import com.watermelon.common.util.FileLogger
import java.io.File
import java.io.FileWriter
import java.util.concurrent.atomic.AtomicBoolean

/**
 * File and crash loggers, extracted from MainActivity in Phase 2b.
 *
 * Both write to the app's own external files directory (app-private on every supported
 * Android version, no permission needed, removed on uninstall) instead of the public
 * Documents folder: the log carries media URIs, file names and error text, so it must not
 * be readable by other apps or by anyone plugging the device into a computer.
 *
 * The crash handler chains into the previous default handler so multiple
 * installers don't swallow each other's reports.
 */

private val crashLoggerInstalled = AtomicBoolean(false)

/** Guards the one-time install; re-installing used to truncate the log on every rotation. */
private val fileLoggerInstalled = AtomicBoolean(false)

/** Upper bound on the on-device log; once reached, further lines are dropped. */
private const val MAX_LOG_BYTES = 2L * 1024 * 1024

/** Drop new lines rather than grow the queue forever if the disk cannot keep up. */
private const val MAX_PENDING_LOG_LINES = 1024

/**
 * One daemon thread for all file logging. Appending a line means opening, writing and closing
 * a file, and FileLogger is called from the main thread (navigation, repository calls, list
 * emissions). Doing that inline made every log line a synchronous disk I/O on whatever thread
 * happened to log; queueing it here keeps logging off the UI thread entirely.
 */
private val logThreadFactory = object : java.util.concurrent.ThreadFactory {
    override fun newThread(runnable: Runnable): Thread =
        Thread(runnable, "watermelon-log").apply { isDaemon = true }
}

private val logExecutor = java.util.concurrent.ThreadPoolExecutor(
    1,
    1,
    0L,
    java.util.concurrent.TimeUnit.MILLISECONDS,
    java.util.concurrent.ArrayBlockingQueue<Runnable>(MAX_PENDING_LOG_LINES),
    logThreadFactory,
    java.util.concurrent.ThreadPoolExecutor.DiscardPolicy()
)

/** Only ever touched on [logExecutor]'s thread. */
private var logBytesWritten = 0L

internal fun ComponentActivity.installFileLogger() {
    if (!fileLoggerInstalled.compareAndSet(false, true)) return
    val logFile = File(getExternalFilesDir(null) ?: filesDir, "watermelon.log")
    runCatching { if (logFile.exists()) logFile.delete() }
    // Count what is already there in case the delete above failed, so the cap still holds.
    logBytesWritten = if (logFile.exists()) logFile.length() else 0L
    val lock = Any()
    FileLogger.install { line ->
        logExecutor.execute {
            if (logBytesWritten >= MAX_LOG_BYTES) return@execute
            synchronized(lock) {
                runCatching {
                    FileWriter(logFile, true).use { it.append(line).append('\n') }
                    logBytesWritten += line.length + 1L
                }
            }
        }
    }
    FileLogger.i("Log", "log file at: ${logFile.absolutePath}")
}

internal fun Context.installCrashLogger() {
    if (!crashLoggerInstalled.compareAndSet(false, true)) return
    val previous = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
        runCatching {
            // Same app-private location as the normal log: a crash dump contains file paths
            // and a stack trace, and public Documents is readable by every app.
            val dir = getExternalFilesDir(null) ?: filesDir
            val file = File(dir, "watermelon_crash_${System.currentTimeMillis()}.txt")
            file.writeText(
                "Thread: ${thread.name}\n\n" + Log.getStackTraceString(throwable)
            )
        }
        previous?.uncaughtException(thread, throwable)
    }
}
