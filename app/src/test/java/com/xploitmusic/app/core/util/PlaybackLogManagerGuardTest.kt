package com.xploitmusic.app.core.util

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.xploitmusic.app.core.audio.AudioOutput
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PlaybackLogManagerGuardTest {

    private lateinit var manager: PlaybackLogManager

    @Before
    fun setUp() {
        manager = PlaybackLogManager(ApplicationProvider.getApplicationContext<Context>())
        manager.onAppForegrounded()
    }

    @Test
    fun `block auto resume survives until an explicit user play`() {
        manager.onExternalPause("notificacion")

        assertThat(manager.isAutoResumeBlocked).isTrue()

        manager.onUserPlay("ui-play")

        assertThat(manager.isAutoResumeBlocked).isFalse()
    }

    @Test
    fun `network pause with bluetooth blocks resume when current output is speaker`() {
        manager.recordNetworkPauseOutput(AudioOutput.BLUETOOTH)

        // Robolectric reports the builtin speaker as the current output.
        assertThat(manager.isRouteChangedSinceNetworkPause()).isTrue()
    }

    @Test
    fun `network pause on speaker allows resume while output remains speaker`() {
        manager.recordNetworkPauseOutput(AudioOutput.SPEAKER)

        assertThat(manager.isRouteChangedSinceNetworkPause()).isFalse()
    }

    @Test
    fun `playback started clears the recorded network pause route`() {
        manager.recordNetworkPauseOutput(AudioOutput.BLUETOOTH)

        manager.onPlaybackStarted()

        assertThat(manager.isRouteChangedSinceNetworkPause()).isFalse()
    }

    @Test
    fun `app initiated pause marker is consumed only once`() {
        manager.expectAppPause()

        assertThat(manager.consumeAppPause()).isTrue()
        assertThat(manager.consumeAppPause()).isFalse()
    }

    @Test
    fun `app initiated play marker is consumed only once`() {
        manager.expectAppPlay()

        assertThat(manager.consumeAppPlay()).isTrue()
        assertThat(manager.consumeAppPlay()).isFalse()
    }

    @Test
    fun `user play also clears the network pause route`() {
        manager.recordNetworkPauseOutput(AudioOutput.BLUETOOTH)

        manager.onUserPlay("notificacion-play")

        assertThat(manager.isRouteChangedSinceNetworkPause()).isFalse()
    }

    @Test
    fun `background while waiting for network blocks auto resume until user play`() {
        manager.setKeepForegroundForPendingResume(true, "test")

        manager.onAppBackgrounded()

        assertThat(manager.isAutoResumeBlocked).isTrue()

        manager.onUserPlay("ui-play")

        assertThat(manager.isAutoResumeBlocked).isFalse()
    }

    @Test
    fun `background without a pending network wait does not block auto resume`() {
        manager.setKeepForegroundForPendingResume(false, "test")

        manager.onAppBackgrounded()

        assertThat(manager.isAutoResumeBlocked).isFalse()
    }

    @Test
    fun `wait in foreground allows auto resume`() {
        manager.setKeepForegroundForPendingResume(true, "test")

        assertThat(manager.isAutoResumeBlocked).isFalse()
    }

    @Test
    fun `wait started after backgrounding blocks auto resume`() {
        manager.onAppBackgrounded()

        manager.setKeepForegroundForPendingResume(true, "error tardio")

        assertThat(manager.isAutoResumeBlocked).isTrue()
    }

    @Test
    fun `network pause recorded in background blocks auto resume even on speaker`() {
        manager.onAppBackgrounded()

        manager.recordNetworkPauseOutput(AudioOutput.SPEAKER)

        assertThat(manager.isAutoResumeBlocked).isTrue()
    }

    @Test
    fun `waiting for network in background with headphones allows auto resume`() {
        manager.recordNetworkPauseOutput(AudioOutput.BLUETOOTH)
        manager.setKeepForegroundForPendingResume(true, "test")

        manager.onAppBackgrounded()

        assertThat(manager.isAutoResumeBlocked).isFalse()
    }

    @Test
    fun `wait started after backgrounding with headphones allows auto resume`() {
        manager.recordNetworkPauseOutput(AudioOutput.BLUETOOTH)
        manager.onAppBackgrounded()

        manager.setKeepForegroundForPendingResume(true, "error tardio")

        assertThat(manager.isAutoResumeBlocked).isFalse()
    }

    @Test
    fun `user play clears the pending network wait`() {
        manager.onAppBackgrounded()
        manager.setKeepForegroundForPendingResume(true, "test")

        manager.onUserPlay("ui-play")

        assertThat(manager.keepForegroundForPendingResume.value).isFalse()
        assertThat(manager.isAutoResumeBlocked).isFalse()
    }

    @Test
    fun `pending network resume is exposed while a wait or route is recorded`() {
        assertThat(manager.hasPendingNetworkResume).isFalse()

        manager.setKeepForegroundForPendingResume(true, "test")
        assertThat(manager.hasPendingNetworkResume).isTrue()

        manager.setKeepForegroundForPendingResume(false, "test")
        assertThat(manager.hasPendingNetworkResume).isFalse()

        manager.recordNetworkPauseOutput(AudioOutput.BLUETOOTH)
        assertThat(manager.hasPendingNetworkResume).isTrue()

        manager.onUserPlay("ui-play")
        assertThat(manager.hasPendingNetworkResume).isFalse()
    }

    @Test
    fun `app pause stays recent right after it is requested`() {
        assertThat(manager.isRecentAppPause()).isFalse()

        manager.expectAppPause()

        assertThat(manager.isRecentAppPause()).isTrue()
        assertThat(manager.consumeAppPause()).isTrue()
        // La segunda entrega de la misma pausa sigue siendo de la app.
        assertThat(manager.isRecentAppPause()).isTrue()
    }
}
