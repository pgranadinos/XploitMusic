package com.xploitmusic.app.core.util

import com.google.common.truth.Truth.assertThat
import com.xploitmusic.app.domain.repository.PlayerRepository
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SleepTimerControllerTest {

    private val isPlayingFlow = MutableStateFlow(true)
    private val mediaItemTransitionFlow = MutableSharedFlow<String?>()
    private var pauseCalls = 0
    private lateinit var playerRepository: PlayerRepository

    @Before
    fun setUp() {
        pauseCalls = 0
        isPlayingFlow.value = true
        playerRepository = mockk(relaxed = true) {
            every { isPlaying } returns isPlayingFlow
            every { mediaItemTransition } returns mediaItemTransitionFlow
            coEvery { pause() } answers { pauseCalls += 1 }
        }
    }

    private fun TestScope.controller(): SleepTimerController =
        SleepTimerController(playerRepository, backgroundScope, { testScheduler.currentTime })

    @Test
    fun `C1 30 min exactos`() = runTest {
        val controller = controller()
        controller.arm(30)

        advanceTimeBy(1_799_999L)
        runCurrent()
        assertThat(pauseCalls).isEqualTo(0)

        advanceTimeBy(1L)
        runCurrent()
        assertThat(pauseCalls).isEqualTo(1)
        assertThat(controller.isActive.value).isFalse()
    }

    @Test
    fun `C2 reprogramar invalida el anterior`() = runTest {
        val controller = controller()
        controller.arm(30)

        advanceTimeBy(600_000L)
        runCurrent()
        controller.arm(45)

        advanceTimeBy(1_200_000L)
        runCurrent()
        assertThat(pauseCalls).isEqualTo(0)

        advanceTimeBy(1_500_000L)
        runCurrent()
        assertThat(pauseCalls).isEqualTo(1)
        assertThat(controller.isActive.value).isFalse()
    }

    @Test
    fun `C3 isPlaying false no cancela`() = runTest {
        val controller = controller()
        controller.arm(5)
        assertThat(controller.isActive.value).isTrue()

        isPlayingFlow.value = false
        advanceTimeBy(300_000L)
        runCurrent()

        assertThat(pauseCalls).isEqualTo(0)
        assertThat(controller.isActive.value).isFalse()
    }

    @Test
    fun `C3b vence mientras reproduce`() = runTest {
        val controller = controller()
        isPlayingFlow.value = true
        controller.arm(5)

        advanceTimeBy(300_000L)
        runCurrent()

        assertThat(pauseCalls).isEqualTo(1)
        assertThat(controller.isActive.value).isFalse()
    }

    @Test
    fun `C4 cambio de pista no cancela`() = runTest {
        val controller = controller()
        controller.arm(5)
        runCurrent()

        advanceTimeBy(120_000L)
        runCurrent()
        mediaItemTransitionFlow.emit("media_id_nuevo")
        runCurrent()

        advanceTimeBy(180_000L)
        runCurrent()
        assertThat(pauseCalls).isEqualTo(1)
        assertThat(controller.isActive.value).isFalse()
    }

    @Test
    fun `GUARDA desactivar cancela`() = runTest {
        val controller = controller()
        controller.arm(5)
        controller.cancel()

        advanceTimeBy(300_000L)
        runCurrent()

        assertThat(pauseCalls).isEqualTo(0)
        assertThat(controller.isActive.value).isFalse()
    }

    @Test
    fun `GUARDA cuenta atras`() = runTest {
        val controller = controller()
        controller.arm(5)

        assertThat(controller.remainingMs.value).isEqualTo(300_000L)
        advanceTimeBy(1_000L)
        runCurrent()
        assertThat(controller.remainingMs.value).isEqualTo(299_000L)

        advanceTimeBy(299_000L)
        runCurrent()
        assertThat(controller.remainingMs.value).isEqualTo(0L)
        assertThat(controller.isActive.value).isFalse()
    }

    @Test
    fun `C2b reprogramar a vencimiento más corto pausa en el nuevo y no en el antiguo`() = runTest {
        val controller = controller()
        controller.arm(30)

        advanceTimeBy(600_000L)
        runCurrent()
        controller.arm(15)

        advanceTimeBy(899_999L)
        runCurrent()
        assertThat(pauseCalls).isEqualTo(0)

        advanceTimeBy(1L)
        runCurrent()
        assertThat(pauseCalls).isEqualTo(1)

        advanceTimeBy(300_000L)
        runCurrent()
        assertThat(pauseCalls).isEqualTo(1)
        assertThat(controller.isActive.value).isFalse()
    }
}
