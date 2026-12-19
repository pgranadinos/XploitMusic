package com.xploitmusic.app.core.audio

import android.media.AudioDeviceInfo

/**
 * Salida de audio activa relevante para decidir si una reanudación automática
 * sigue siendo privada (cable/Bluetooth/USB) o terminó en el altavoz.
 */
enum class AudioOutput(val isExternalDevice: Boolean) {
    SPEAKER(false),
    WIRED(true),
    BLUETOOTH(true),
    USB(true),
    UNKNOWN(false);

    companion object {
        fun fromDeviceType(type: Int): AudioOutput = when (type) {
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> SPEAKER
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> WIRED
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER -> BLUETOOTH
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_ACCESSORY -> USB
            else -> UNKNOWN
        }

        /**
         * Si hay cualquier salida externa presente, gana sobre el altavoz.
         * Prioridad: Bluetooth > USB > cable > altavoz.
         */
        fun fromDeviceTypes(types: List<Int>): AudioOutput {
            val outputs = types.map(::fromDeviceType).toSet()
            return when {
                BLUETOOTH in outputs -> BLUETOOTH
                USB in outputs -> USB
                WIRED in outputs -> WIRED
                SPEAKER in outputs -> SPEAKER
                else -> UNKNOWN
            }
        }

        /** Solo es deterioro pasar de una salida privada a altavoz/desconocida. */
        fun isRouteDeterioration(previous: AudioOutput?, current: AudioOutput?): Boolean =
            previous?.isExternalDevice == true && current?.isExternalDevice != true
    }
}
