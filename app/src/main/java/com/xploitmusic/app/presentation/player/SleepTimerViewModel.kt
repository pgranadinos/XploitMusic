package com.xploitmusic.app.presentation.player

import androidx.lifecycle.ViewModel
import com.xploitmusic.app.core.util.SleepTimerController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

@HiltViewModel
class SleepTimerViewModel @Inject constructor(
    private val controller: SleepTimerController
) : ViewModel() {

    val remainingMs: StateFlow<Long> = controller.remainingMs
    val isActive: StateFlow<Boolean> = controller.isActive

    fun arm(minutes: Int) {
        controller.arm(minutes)
    }

    fun cancel() {
        controller.cancel()
    }
}
