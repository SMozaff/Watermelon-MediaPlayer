package com.watermelon.rustnativebridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RustNativeBridgeTest {
    private val fake = FakeRustNativeBridgePort()

    @Test
    fun version_mismatch_is_rejected() {
        fake.abiVersionValue = -1
        val bridge = RustNativeBridge(fake)
        try {
            bridge.abiVersion()
            throw AssertionError("expected IllegalStateException")
        } catch (error: IllegalStateException) {
            assertTrue(error.message!!.contains("version mismatch"))
        }
    }

    @Test
    fun version_is_exposed() {
        fake.abiVersionValue = 1
        val bridge = RustNativeBridge(fake)
        assertEquals(1, bridge.abiVersion())
    }

    @Test
    fun create_session_delegates() {
        val session = object : RustSession {}
        fake.session = session
        val bridge = RustNativeBridge(fake)
        assertEquals(session, bridge.createSession())
    }

    @Test
    fun create_session_returns_null_when_port_has_none() {
        val bridge = RustNativeBridge(fake)
        assertNull(bridge.createSession())
    }

    @Test
    fun operation_failure_is_mapped() {
        fake.runOutcome = BridgeOutcome.OperationFailed(-7, "bad chunk size")
        val bridge = RustNativeBridge(fake)
        val outcome = bridge.runStreamOperation(null, -1, null, 0, 1)
        assertEquals(BridgeOutcome.OperationFailed(-7, "bad chunk size"), outcome)
    }

    @Test
    fun cancel_and_close_delegate() {
        val session = object : RustSession {}
        val bridge = RustNativeBridge(fake)
        bridge.cancel(session)
        bridge.close(session)
        assertEquals(1, fake.cancelCount)
        assertEquals(1, fake.closeCount)
    }
}
