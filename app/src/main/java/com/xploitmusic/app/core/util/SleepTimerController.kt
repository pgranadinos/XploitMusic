package com.xploitmusic.app.core.util

import com.xploitmusic.app.domain.repository.PlayerRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SleepTimerController internal constructor(
    private val playerRepository: PlayerRepository,
    private val scope: CoroutineScope,
    private val nowMs: () -> Long
) {
    @Inject
    constructor(playerRepository: PlayerRepository) : this(
        playerRepository = playerRepository,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        nowMs = { android.os.SystemClock.elapsedRealtime() }
    )

    private val _remainingMs = MutableStateFlow(0L)
    val remainingMs: StateFlow<Long> = _remainingMs.asStateFlow()

    private val _isActive = MutableStateFlow(false)
    val isActive: StateFlow<Boolean> = _isActive.asStateFlow()

    private var timerJob: Job? = null
    private var deadlineMs: Long = 0L

    fun arm(minutes: Int) {
        timerJob?.cancel()
        val durationMs = minutes * 60_000L
        deadlineMs = nowMs() + durationMs
        _remainingMs.value = durationMs
        _isActive.value = true
        timerJob = scope.launch {
            while (true) {
                val remaining = deadlineMs - nowMs()
                if (remaining <= 0L) break
                _remainingMs.value = remaining
                delay(minOf(1_000L, remaining))
            }
            try {
                if (playerRepository.isPlaying.first()) {
                    playerRepository.pause()
                }
            } finally {
                _remainingMs.value = 0L
                _isActive.value = false
            }
        }
    }

    fun cancel() {
        timerJob?.cancel()
        timerJob = null
        _remainingMs.value = 0L
        _isActive.value = false
    }
}
