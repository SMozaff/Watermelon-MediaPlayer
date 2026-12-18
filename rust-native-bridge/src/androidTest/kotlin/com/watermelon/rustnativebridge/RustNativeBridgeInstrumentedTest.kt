package com.watermelon.rustnativebridge

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RustNativeBridgeInstrumentedTest {
    @Test
    fun contentUri_crosses_kotlin_jna_rust_and_returns_exact_digest() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bridge = RustNativeBridge(JnaRustNativeBridge())
        assertEquals(3, bridge.abiVersionChecked())
        val session = bridge.createSession()
        val staging = File(context.cacheDir, "phase2-native-staging.bin").also { it.delete() }
        try {
            val outcome = AndroidContentSourceBridge(context.contentResolver, bridge)
                .run(session, Phase2TestContentProvider.URI, staging, chunkSize = 7, progressEvery = 1)
            val done = outcome as BridgeOutcome.OperationDone
            val expected = Phase2TestContentProvider.PAYLOAD
            assertEquals(expected.size.toLong(), done.inputBytes)
            assertEquals(expected.size.toLong(), done.outputBytes)
            assertArrayEquals(expected, staging.readBytes())
            val digest = MessageDigest.getInstance("SHA-256").digest(expected)
            assertArrayEquals(digest, done.inputDigest)
            assertArrayEquals(digest, done.outputDigest)
            assertEquals(2, bridge.sessionState(session))
        } finally {
            bridge.close(session)
            staging.delete()
        }
        assertEquals(-1, bridge.sessionState(session))
        assertEquals(-1, bridge.cancel(session))
    }

    @Test
    fun repeated_sessions_do_not_modify_provider_source() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        repeat(10) { index ->
            val bridge = RustNativeBridge(JnaRustNativeBridge())
            val session = bridge.createSession()
            val staging = File(context.cacheDir, "phase2-repeat-$index.bin")
            try {
                val outcome = AndroidContentSourceBridge(context.contentResolver, bridge)
                    .run(session, Phase2TestContentProvider.URI, staging, chunkSize = 8, progressEvery = 2)
                assertTrue(outcome is BridgeOutcome.OperationDone)
                assertArrayEquals(Phase2TestContentProvider.PAYLOAD, staging.readBytes())
            } finally {
                bridge.close(session)
                staging.delete()
            }
        }
    }
}
