package com.xploitmusic.app.domain.repository

import kotlinx.coroutines.flow.StateFlow

/**
 * Límite de almacenamiento para las descargas offline.
 * Compartido por Ajustes y la pantalla de Descargas para que ambos muestren el mismo valor.
 */
interface DownloadStorageSettings {
    val maxStorageMb: StateFlow<Int>
    fun setMaxStorageMb(megabytes: Int)
    suspend fun readMaxStorageMb(): Int = maxStorageMb.value
}
