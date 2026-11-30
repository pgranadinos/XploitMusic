package com.xploitmusic.app.data.local.backup

import android.content.Context
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ContentResolverBackupFileAccess @Inject constructor(
    @ApplicationContext private val context: Context
) : BackupFileAccess {

    override suspend fun readText(uri: String): String = withContext(Dispatchers.IO) {
        val parsed = Uri.parse(uri)
        context.contentResolver.openInputStream(parsed)?.use { stream ->
            stream.bufferedReader(Charsets.UTF_8).readText()
        } ?: throw IOException("No se pudo abrir el archivo seleccionado")
    }

    override suspend fun writeText(uri: String, content: String) = withContext(Dispatchers.IO) {
        val parsed = Uri.parse(uri)
        context.contentResolver.openOutputStream(parsed, "wt")?.use { stream ->
            stream.bufferedWriter(Charsets.UTF_8).use { it.write(content) }
        } ?: throw IOException("No se pudo escribir el archivo seleccionado")
    }
}
