package com.xploitmusic.app.domain.repository

import kotlinx.coroutines.flow.StateFlow

/**
 * Metadatos locales del respaldo que no forman parte del JSON exportado.
 */
interface BackupSettings {
    val lastExportAt: StateFlow<Long?>
    fun setLastExportAt(timestamp: Long)
}
