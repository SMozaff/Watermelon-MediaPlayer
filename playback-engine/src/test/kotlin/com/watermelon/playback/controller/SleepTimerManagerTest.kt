package com.watermelon.playback.controller

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The sleep timer auto-pauses playback on expiry, so both the countdown and every way it can
 * be stopped are covered here. Uses the coroutine test dispatcher's virtual clock: a
 * 60-minute timer is verified without waiting a minute.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SleepTimerManagerTest {

    /**
     * Advances virtual time by [deltaMs] and then runs anything due exactly at the new
     * instant. Since coroutines 1.7, `advanceTimeBy` deliberately stops *before* the
     * target, so the per-second tick scheduled exactly on the boundary would otherwise
     * stay unrun and shift every subsequent assertion by one tick.
     */
    private fun TestScope.advanceThrough(deltaMs: Long) {
        advanceTimeBy(deltaMs)
        runCurrent()
    }

    @Test
    fun `start counts down once per second and fires onExpire`() = runTest {
        var expirations = 0
        val timer = SleepTimerManager(backgroundScope) { expirations++ }

        timer.start(1)
        assertTrue(timer.isRunning.value)
        assertEquals(60_000L, timer.remainingMs.value)

        advanceThrough(30_000)
        assertEquals(30_000L, timer.remainingMs.value)
        assertEquals(0, expirations)

        advanceThrough(30_001)
        assertEquals(1, expirations)
        assertFalse(timer.isRunning.value)
        assertEquals(0L, timer.remainingMs.value)
    }

    @Test
    fun `cancel stops the countdown without expiring`() = runTest {
        var expirations = 0
        val timer = SleepTimerManager(backgroundScope) { expirations++ }

        timer.start(1)
        advanceThrough(10_000)
        timer.cancel()

        assertFalse(timer.isRunning.value)
        assertEquals(0L, timer.remainingMs.value)

        advanceThrough(120_000)
        assertEquals(0, expirations)
    }

    @Test
    fun `starting again replaces the previous countdown`() = runTest {
        var expirations = 0
        val timer = SleepTimerManager(backgroundScope) { expirations++ }

        timer.start(1)
        advanceThrough(50_000)
        timer.start(2)

        assertEquals(120_000L, timer.remainingMs.value)

        // The first timer would have expired at 60s; it must not fire.
        advanceThrough(11_000)
        assertEquals(0, expirations)
        assertEquals(109_000L, timer.remainingMs.value)

        advanceThrough(110_000)
        assertEquals(1, expirations)
    }

    @Test
    fun `a non-positive duration is rejected`() = runTest {
        assertThrows(IllegalArgumentException::class.java) {
            SleepTimerManager(backgroundScope) {}.start(0)
        }
    }
}
