package com.xploitmusic.app.core.util

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Prepara una copia del log de sesión para compartirla sin exponer el archivo
 * original ni su ruta.
 */
object SessionLogExporter {

    private const val FILE_PREFIX = "playback_audit_"
    private const val FILE_EXTENSION = ".log"
    const val MAX_EXPORT_BYTES = 4L * 1024L * 1024L

    /** Nombre con fecha y hora, estable para una zona horaria dada. */
    fun exportFileName(
        timestampMs: Long,
        timeZone: TimeZone = TimeZone.getDefault()
    ): String {
        val format = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).apply {
            this.timeZone = timeZone
        }
        return "$FILE_PREFIX${format.format(Date(timestampMs))}$FILE_EXTENSION"
    }

    /** Un log ausente, inexistente o de 0 bytes no se puede compartir. */
    fun isEmptyLog(file: File?): Boolean =
        file == null || !file.exists() || file.length() == 0L

    /**
     * Concatena el log rotado (más antiguo) y el actual, recorta al final si
     * supera [maxBytes] y copia el resultado a la caché compartible por
     * FileProvider (`cache/share/`).
     *
     * Devuelve null si no hay contenido o la copia falla.
     */
    fun copyToShareCache(
        cacheDir: File,
        currentLog: File?,
        rotatedLog: File? = null,
        timestampMs: Long = System.currentTimeMillis(),
        maxBytes: Long = MAX_EXPORT_BYTES
    ): File? {
        if (isEmptyLog(currentLog) && isEmptyLog(rotatedLog)) return null

        return runCatching {
            val shareDir = File(cacheDir, "share").apply { mkdirs() }
            cleanupPreviousExports(shareDir)

            val combined = java.io.ByteArrayOutputStream().use { out ->
                if (!isEmptyLog(rotatedLog)) out.write(rotatedLog!!.readBytes())
                if (!isEmptyLog(currentLog)) out.write(currentLog!!.readBytes())
                out.toByteArray()
            }

            if (combined.isEmpty()) return@runCatching null

            val bytes = if (combined.size > maxBytes) {
                truncateKeepingEnd(combined, maxBytes)
            } else {
                combined
            }
            val target = File(shareDir, exportFileName(timestampMs))
            target.writeBytes(bytes)
            target
        }.getOrNull()
    }

    /** Borra solo las exportaciones previas de este helper. */
    private fun cleanupPreviousExports(shareDir: File) {
        shareDir.listFiles()?.forEach { file ->
            if (file.isFile &&
                file.name.startsWith(FILE_PREFIX) &&
                file.name.endsWith(FILE_EXTENSION)
            ) {
                file.delete()
            }
        }
    }

    private fun truncateKeepingEnd(content: ByteArray, maxBytes: Long): ByteArray {
        val total = content.size.toLong()
        var keep = maxBytes
        var header = ByteArray(0)
        repeat(5) {
            val omitted = total - keep
            val candidateHeader = "[omitidos $omitted bytes del inicio]\n".toByteArray()
            val candidateKeep = (maxBytes - candidateHeader.size).coerceAtLeast(0)
            if (candidateKeep == keep && candidateHeader.contentEquals(header)) {
                return@repeat
            }
            keep = candidateKeep
            header = candidateHeader
        }
        val kept = content.takeLast(keep.toInt())
        return header + kept
    }
}
