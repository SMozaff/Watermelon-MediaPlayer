package com.watermelon.playback.nativebackend

import com.watermelon.common.controller.PlaybackController
import com.watermelon.common.model.PlaybackState
import com.watermelon.common.model.RepeatMode
import com.watermelon.common.model.SleepTimerMode
import com.watermelon.common.repository.PlaybackPositionRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * PlaybackController adapter for the Phase 7 Rust native backend.
 * Keeps the existing PlaybackController API so UI/VMs remain unchanged.
 */
class RustPlaybackController(
    private val backend: RustNativePlaybackBackend,
    private val positionRepository: PlaybackPositionRepository? = null,
) : PlaybackController {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow<PlaybackState>(PlaybackState.IDLE)
    override val playbackState: StateFlow<PlaybackState> = _state.asStateFlow()
    private val _position = MutableStateFlow(0L)
    override val currentPositionMs: StateFlow<Long> = _position.asStateFlow()
    private val _repeat = MutableStateFlow(RepeatMode.NONE)
    override val repeatMode: StateFlow<RepeatMode> = _repeat.asStateFlow()
    private val _shuffle = MutableStateFlow(false)
    override val shuffleEnabled: StateFlow<Boolean> = _shuffle.asStateFlow()
    private val _sleepRemaining = MutableStateFlow(0L)
    override val sleepTimerRemainingMs: StateFlow<Long> = _sleepRemaining.asStateFlow()
    private val _sleepRunning = MutableStateFlow(false)
    override val sleepTimerRunning: StateFlow<Boolean> = _sleepRunning.asStateFlow()

    private var currentUri: String? = null
    private var currentFileSize: Long = 0L
    private var positionJob: Job? = null

    init {
        scope.launch { backend.playbackState.collect { _state.value = it } }
        scope.launch { backend.positionMs.collect { _position.value = it } }
    }

    override fun play(uri: String, startPositionMs: Long) {
        currentUri = uri
        backend.prepare(uri, startPositionMs)
        backend.play()
        startTicker()
    }

    override fun pause() { backend.pause() }
    override fun resume() { backend.play(); startTicker() }
    override fun seekTo(positionMs: Long) { backend.seekTo(positionMs) }
    override fun setSpeed(speed: Float) { backend.setSpeed(speed) }
    override fun setRepeat(mode: RepeatMode) { _repeat.value = mode /* queue repeat handled by UI queue */ }
    override fun setShuffle(enabled: Boolean) { _shuffle.value = enabled }

    override fun setSleepTimer(mode: SleepTimerMode) {
        cancelSleepTimer()
        if (mode is SleepTimerMode.Custom) {
            _sleepRunning.value = true
            _sleepRemaining.value = mode.minutes * 60_000L
            scope.launch {
                var remaining = _sleepRemaining.value
                while (isActive && remaining > 0) {
                    delay(1000)
                    remaining -= 1000
                    _sleepRemaining.value = remaining
                }
                if (isActive && remaining <= 0) {
                    _sleepRunning.value = false
                    pause()
                }
            }
        }
    }

    override fun cancelSleepTimer() { _sleepRunning.value = false; _sleepRemaining.value = 0L }
    override fun setQueueContext(isLastInQueue: Boolean) { /* no-op for native backend MVP */ }
    override fun takeScreenshot(): String? = null

    fun release() {
        savePosition()
        positionJob?.cancel()
        backend.release()
        scope.cancel()
    }

    private fun startTicker() {
        if (positionJob?.isActive == true) return
        positionJob = scope.launch {
            var ticks = 0
            while (isActive) {
                ticks++
                if (ticks % 20 == 0) savePosition()
                delay(500)
            }
        }
    }

    private fun savePosition() {
        val repo = positionRepository ?: return
        val uri = currentUri ?: return
        val pos = _position.value
        scope.launch(Dispatchers.IO) { runCatching { repo.savePosition(uri, currentFileSize, pos) } }
    }
}
