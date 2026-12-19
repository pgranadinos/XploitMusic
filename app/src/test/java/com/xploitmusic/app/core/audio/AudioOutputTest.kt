package com.xploitmusic.app.core.audio

import android.media.AudioDeviceInfo
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AudioOutputTest {

    @Test
    fun `builtin speaker is not an external device`() {
        val output = AudioOutput.fromDeviceType(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)

        assertThat(output).isEqualTo(AudioOutput.SPEAKER)
        assertThat(output.isExternalDevice).isFalse()
    }

    @Test
    fun `wired headset and bluetooth are external`() {
        assertThat(AudioOutput.fromDeviceType(AudioDeviceInfo.TYPE_WIRED_HEADPHONES).isExternalDevice).isTrue()
        assertThat(AudioOutput.fromDeviceType(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP).isExternalDevice).isTrue()
        assertThat(AudioOutput.fromDeviceType(AudioDeviceInfo.TYPE_USB_HEADSET).isExternalDevice).isTrue()
    }

    @Test
    fun `external output wins over builtin speaker when both are reported`() {
        val output = AudioOutput.fromDeviceTypes(
            listOf(
                AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
            )
        )

        assertThat(output).isEqualTo(AudioOutput.BLUETOOTH)
    }

    @Test
    fun `bluetooth has priority over wired and usb`() {
        val output = AudioOutput.fromDeviceTypes(
            listOf(
                AudioDeviceInfo.TYPE_USB_HEADSET,
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO
            )
        )

        assertThat(output).isEqualTo(AudioOutput.BLUETOOTH)
    }

    @Test
    fun `unknown types and empty list fall back to unknown`() {
        assertThat(AudioOutput.fromDeviceTypes(emptyList())).isEqualTo(AudioOutput.UNKNOWN)
        assertThat(AudioOutput.fromDeviceTypes(listOf(9999))).isEqualTo(AudioOutput.UNKNOWN)
    }

    @Test
    fun `route deterioration only when an external output becomes speaker or unknown`() {
        assertThat(AudioOutput.isRouteDeterioration(AudioOutput.BLUETOOTH, AudioOutput.SPEAKER)).isTrue()
        assertThat(AudioOutput.isRouteDeterioration(AudioOutput.WIRED, AudioOutput.UNKNOWN)).isTrue()
        assertThat(AudioOutput.isRouteDeterioration(AudioOutput.BLUETOOTH, AudioOutput.WIRED)).isFalse()
        assertThat(AudioOutput.isRouteDeterioration(AudioOutput.SPEAKER, AudioOutput.BLUETOOTH)).isFalse()
        assertThat(AudioOutput.isRouteDeterioration(null, AudioOutput.SPEAKER)).isFalse()
    }
}
