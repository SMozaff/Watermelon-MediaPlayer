package com.watermelon.diagnostics

import android.app.Application
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

@RunWith(AndroidJUnit4::class)
class DiagnosticExportTest {
    @Test fun managedCrashExportIsPrivateByDefaultAndClearWorks() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val monitor = DiagnosticMonitor(app, "test")
        val secret = "private-video.mp4 token=secret"
        try {
            monitor.clearHistory()
            monitor.setEnabled(true)
            monitor.setDetailedCrashes(true)
            monitor.event("test_breadcrumb", 42)
            monitor.captureManagedCrash(Thread.currentThread(), IllegalStateException(secret))
            val safe = readZip(monitor, false)
            assertTrue(safe.keys.any { it.startsWith("crashes/") })
            assertTrue(safe.values.any { it.contains("test_breadcrumb") })
            assertFalse(safe.values.any { it.contains(secret) })
            assertFalse(safe.keys.any { it.startsWith("sensitive/") })
            val raw = readZip(monitor, true)
            assertTrue(raw.filterKeys { it.startsWith("sensitive/raw-") }.values.any { it.contains(secret) })
            monitor.clearHistory()
            assertEquals(0, monitor.dashboard().crashCount)
        } finally {
            monitor.setDetailedCrashes(false)
            monitor.clearHistory()
        }
    }

    private fun readZip(monitor: DiagnosticMonitor, sensitive: Boolean): Map<String, String> {
        val out = ByteArrayOutputStream()
        monitor.export(out, sensitive)
        val entries = mutableMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries[entry.name] = zip.readBytes().toString(Charsets.UTF_8)
                zip.closeEntry()
            }
        }
        return entries
    }
}
