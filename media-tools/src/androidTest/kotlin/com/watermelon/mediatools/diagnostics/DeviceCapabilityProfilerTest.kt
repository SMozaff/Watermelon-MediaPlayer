package com.watermelon.mediatools.diagnostics

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DeviceCapabilityProfilerTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun profile_containsDeviceAndRelevantCodecInventoryWithoutUniqueIdentifiers() {
        val profile = DeviceMediaCapabilityProfiler(context).profile()

        assertEquals(1, profile.schemaVersion)
        assertEquals(Build.VERSION.SDK_INT, profile.sdkInt)
        assertTrue(profile.supportedAbis.isNotEmpty())
        assertTrue(profile.availableProcessors > 0)
        assertTrue(profile.memoryClassMb > 0)
        assertTrue(profile.totalMemoryBytes > 0L)
        assertTrue(profile.codecs.isNotEmpty())
        assertTrue(profile.codecs.any { it.mimeType == "video/avc" && !it.encoder })
        assertTrue(profile.codecs.all { it.truth.advertised })

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            assertTrue(profile.codecs.all { it.classificationBasis == "PLATFORM_API_29_PLUS" })
        } else {
            assertTrue(profile.codecs.all { it.classificationBasis == "UNAVAILABLE_BELOW_API_29" })
            assertTrue(profile.codecs.all {
                it.hardwareAccelerated == null && it.softwareOnly == null && it.vendor == null
            })
        }
    }

    @Test
    fun jsonExport_isLocalStructuredAndContainsNoIdentifierFields() {
        val destination = File(context.cacheDir, "phase0-device-capabilities.json")
        try {
            DeviceMediaCapabilityProfiler(context).exportJson(destination)
            val root = JSONObject(destination.readText())

            assertEquals(1, root.getInt("schemaVersion"))
            assertTrue(root.getJSONArray("codecs").length() > 0)
            val device = root.getJSONObject("device")
            assertEquals(Build.VERSION.SDK_INT, device.getInt("sdkInt"))

            val serialized = root.toString().lowercase()
            assertFalse(serialized.contains("androidid"))
            assertFalse(serialized.contains("android_id"))
            assertFalse(serialized.contains("serialnumber"))
            assertFalse(serialized.contains("advertisingid"))
            assertFalse(serialized.contains("macaddress"))
            assertFalse(serialized.contains("imei"))
        } finally {
            destination.delete()
        }
    }

    @Test
    fun advertisedAndInitialized_areSeparateTruthLevels() {
        val codecs = DeviceMediaCapabilityProfiler(context).profile().codecs

        assertTrue(codecs.all { it.truth.highestLevel >= CapabilityTruthLevel.ADVERTISED })
        assertTrue(codecs.all { !it.truth.successfullyProcessed && !it.truth.benchmarked })
        // Initialization is attempted and recorded independently; a component that refuses
        // instantiation remains valid evidence rather than making the entire profile fail.
        assertTrue(codecs.all { codec ->
            codec.truth.initialized == (codec.initializationErrorType == null)
        })
    }
}
