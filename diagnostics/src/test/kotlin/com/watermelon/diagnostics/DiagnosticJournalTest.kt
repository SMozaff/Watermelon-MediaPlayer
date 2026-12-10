package com.watermelon.diagnostics
import org.junit.Assert.*
import org.junit.Test
class DiagnosticJournalTest {
    @Test fun ringRetainsNewestEvents() {
        val ring = DiagnosticJournal(2)
        (1L..3L).forEach { ring.add(DiagnosticEvent(it, "INFO", "App", "event", it)) }
        assertEquals(listOf(2L, 3L), ring.snapshot().map { it.value })
        ring.clear()
        assertTrue(ring.snapshot().isEmpty())
    }
    @Test fun privateMessageExcluded() {
        val secret = "content://private/video.mp4 apiKey=secret"
        val error = IllegalStateException(secret)
        val event = DiagnosticLogPolicy.fromLog(1, "ERROR", "App", secret, error)
        assertFalse(event.line().contains(secret))
        assertTrue(event.line().contains("IllegalStateException"))
        assertFalse(safeStack(error).contains(secret))
    }
    @Test fun structuredValue() {
        val event = DiagnosticLogPolicy.fromLog(1, "INFO", "Playback", "@diag:player_state 3", null)
        assertEquals("player_state", event.code)
        assertEquals(3L, event.value)
        assertEquals("log_event", DiagnosticLogPolicy.fromLog(1, "INFO", "App", "@diag:bad secret", null).code)
    }
    @Test fun legacyPrefixDropsIdentifiers() {
        val event = DiagnosticLogPolicy.fromLog(1, "INFO", "MediaJobManager", "job completed id=private uri=content://secret", null)
        assertEquals("job_completed", event.code)
        assertFalse(event.line().contains("private"))
    }
}
