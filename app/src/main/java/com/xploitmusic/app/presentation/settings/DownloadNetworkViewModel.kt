package com.xploitmusic.app.presentation.settings

import androidx.lifecycle.ViewModel
import com.xploitmusic.app.domain.model.DownloadNetworkPreference
import com.xploitmusic.app.domain.repository.DownloadNetworkSettings
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

/**
 * Expone la preferencia de red de descargas para la fila de Ajustes.
 * Aún no se usa en ninguna pantalla; se conectará en un commit posterior.
 */
@HiltViewModel
class DownloadNetworkViewModel @Inject constructor(
    private val settings: DownloadNetworkSettings
) : ViewModel() {

    val preference = settings.preference

    fun setWifiOnly(wifiOnly: Boolean) {
        settings.setPreference(
            if (wifiOnly) DownloadNetworkPreference.WIFI_ONLY
            else DownloadNetworkPreference.MOBILE_ALLOWED
        )
    }
}
