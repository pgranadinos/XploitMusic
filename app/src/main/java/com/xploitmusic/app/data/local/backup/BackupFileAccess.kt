package com.xploitmusic.app.data.local.backup

/** Acceso de lectura/escritura a un archivo elegido con el selector de Android (SAF). */
interface BackupFileAccess {
    suspend fun readText(uri: String): String
    suspend fun writeText(uri: String, content: String)
}
