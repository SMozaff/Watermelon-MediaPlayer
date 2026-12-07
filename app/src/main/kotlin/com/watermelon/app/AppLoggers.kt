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

/** Upper bound on the on-device log; once reached, further lines are dropped. */
private const val MAX_LOG_BYTES = 2L * 1024 * 1024

internal fun ComponentActivity.installFileLogger() {
    val logFile = File(getExternalFilesDir(null) ?: filesDir, "watermelon.log")
    runCatching { if (logFile.exists()) logFile.delete() }
    // Count what is already there in case the delete above failed, so the cap still holds.
    var writtenBytes = if (logFile.exists()) logFile.length() else 0L
    val lock = Any()
    FileLogger.install { line ->
        synchronized(lock) {
            if (writtenBytes >= MAX_LOG_BYTES) return@install
            runCatching {
                FileWriter(logFile, true).use { it.append(line).append('\n') }
                writtenBytes += line.length + 1L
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
