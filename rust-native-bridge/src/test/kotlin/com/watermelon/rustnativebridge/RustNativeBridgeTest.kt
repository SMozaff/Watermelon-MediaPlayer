package com.watermelon.rustnativebridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RustNativeBridgeTest {
    @Test
    fun version_mismatch_is_rejected() {
        val fake = FakeRustNativeBridgePort().also { it.abiVersionValue = 99 }
        val bridge = RustNativeBridge(fake)
        try {
            bridge.abiVersionChecked()
            throw AssertionError("expected IllegalStateException")
        } catch (error: IllegalStateException) {
            assertTrue(error.message!!.contains("version mismatch"))
        }
    }

    @Test
    fun version_is_exposed() {
        val fake = FakeRustNativeBridgePort().also { it.abiVersionValue = 1 }
        val bridge = RustNativeBridge(fake)
        assertEquals(1, bridge.abiVersionChecked())
    }

    @Test
    fun create_session_requires_version() {
        val fake = FakeRustNativeBridgePort().also { it.abiVersionValue = 1 }
        val bridge = RustNativeBridge(fake)
        val session = bridge.createSession()
        assertTrue(session > 0)
    }

    @Test
    fun operation_failure_is_mapped() {
        val fake = FakeRustNativeBridgePort().also {
            it.runStatus = 7
            it.runResult = null
            it.runError = "bad chunk size"
        }
        val bridge = RustNativeBridge(fake)
        val outcome = bridge.runStreamOperation(1L, null, -1, null, 0, 1)
        val failed = outcome as BridgeOutcome.OperationFailed
        assertEquals(7, failed.errorCode)
        assertEquals("bad chunk size", failed.message)
    }

    @Test
    fun cancellation_is_not_reported_as_failure() {
        val fake = FakeRustNativeBridgePort().also {
            it.runStatus = 13
            it.runResult = BridgeOutcome.OperationDone(0, 0, cancelled = true)
            it.runError = "cancelled"
        }
        val bridge = RustNativeBridge(fake)
        val outcome = bridge.runStreamOperation(1L, null, -1, null, 64, 1)
        val done = outcome as BridgeOutcome.OperationDone
        assertTrue(done.cancelled)
    }

    @Test
    fun cancel_and_close_delegate() {
        val fake = FakeRustNativeBridgePort()
        val bridge = RustNativeBridge(fake)
        bridge.cancel(1L)
        bridge.close(1L)
        assertEquals(1, fake.cancelCount)
        assertEquals(1, fake.closeCount)
    }
}
