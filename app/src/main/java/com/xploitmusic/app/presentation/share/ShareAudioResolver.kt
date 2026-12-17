package com.xploitmusic.app.presentation.share

import android.content.Context
import android.media.MediaMetadataRetriever
import android.util.Log
import com.xploitmusic.app.data.provider.resolvePlayableStreamUrl
import com.xploitmusic.app.data.repository.OfflineManager
import com.xploitmusic.app.domain.model.Song
import com.xploitmusic.app.domain.repository.StreamRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

private const val CHUNK_SIZE = 1024L * 1024L
private const val MAX_PARALLEL_CHUNKS = 3

data class AudioSource(
    val file: File,
    val mime: String,
    val isTemporary: Boolean
)

@Singleton
class ShareAudioResolver @Inject constructor(
    @ApplicationContext private val context: Context,
    private val offlineManager: OfflineManager,
    private val streamRepository: StreamRepository,
    private val okHttpClient: OkHttpClient
) {

    suspend fun resolve(
        song: Song,
        requiredEndMs: Long = song.durationSeconds * 1000L,
        onProgress: (Int) -> Unit = {}
    ): Result<AudioSource> = withContext(Dispatchers.IO) {
        val requiredDurationMs = requiredEndMs
        try {
            // 1. Local file
            if (song.id.startsWith("local_")) {
                val url = song.streamUrl
                if (!url.isNullOrBlank()) {
                    if (url.startsWith("content://")) {
                        val uri = android.net.Uri.parse(url)
                        val mime = context.contentResolver.getType(uri) ?: "audio/mp4"
                        val cacheFile = File(
                            getShareCacheDir(context),
                            "local_${song.id}_${System.currentTimeMillis()}.${extensionForMime(mime)}"
                        )
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            FileOutputStream(cacheFile).use { output ->
                                input.copyTo(output)
                            }
                        }
                        if (cacheFile.exists() && cacheFile.length() > 0) {
                            return@withContext Result.success(AudioSource(cacheFile, mime, isTemporary = true))
                        }
                    } else {
                        val localFile = File(url)
                        if (localFile.exists() && localFile.length() > 0) {
                            // Copy into cache/share so FileProvider can always expose it as a fallback.
                            val mime = inferMimeType(localFile.name)
                            val cacheFile = File(
                                getShareCacheDir(context),
                                "local_${song.id}_${System.currentTimeMillis()}.${localFile.extension.ifBlank { "audio" }}"
                            )
                            localFile.copyTo(cacheFile, overwrite = true)
                            return@withContext Result.success(AudioSource(cacheFile, mime, isTemporary = true))
                        }
                    }
                }
            }

            // 2. Downloaded track
            val offlinePath = offlineManager.getOfflineFilePath(song.id)
            if (!offlinePath.isNullOrBlank()) {
                val downloadedFile = File(offlinePath)
                if (downloadedFile.exists() && downloadedFile.length() > 0) {
                    if (!isTooShort(downloadedFile, requiredDurationMs)) {
                        val mime = inferMimeType(downloadedFile.name)
                        return@withContext Result.success(AudioSource(downloadedFile, mime, isTemporary = false))
                    }
                    Log.w("ShareAudioResolver", "Audio descargado demasiado corto, se descarta: ${downloadedFile.name}")
                }
            }

            // 2b. Audio downloaded by a previous share of this song
            findCachedAudio(song.id, requiredDurationMs)?.let { cached ->
                return@withContext Result.success(cached)
            }

            // 3. Network stream info (fallback a versión alternativa si hay restricción de edad)
            val streamResult = streamRepository.getStreamInfo(song.id)
            val streamUrl = streamRepository.resolvePlayableStreamUrl(song, streamResult)
            if (!streamUrl.isNullOrBlank() && streamUrl.startsWith("https://")) {
                val downloadedAudio = downloadStream(context, streamUrl, song.id, onProgress)
                if (downloadedAudio != null) {
                    val durationMs = audioDurationMs(downloadedAudio.file)
                    if (isTooShort(downloadedAudio.file, requiredDurationMs)) {
                        downloadedAudio.file.delete()
                        return@withContext Result.failure(
                            IOException(
                                "El audio descargado es más corto que el esperado: " +
                                    "${durationMs}ms < ${requiredDurationMs}ms"
                            )
                        )
                    }
                    return@withContext Result.success(downloadedAudio)
                }
            }

            Result.failure(IOException("No se pudo resolver la fuente de audio para la canción: ${song.title}"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Returns the audio downloaded by a previous share of the same song, when it is still fresh.
     * The deterministic name ([buildAudioCacheName]) guarantees the file is complete: partial
     * downloads live in a `.part` file and only get renamed after the size is verified.
     */
    private fun findCachedAudio(songId: String, requiredDurationMs: Long): AudioSource? {
        val dir = getShareCacheDir(context)
        val prefix = audioCachePrefix(songId) + "."
        val maxAgeMs = 60L * 60L * 1000L
        val now = System.currentTimeMillis()
        val candidate = dir.listFiles()
            ?.asSequence()
            ?.filter { it.isFile && it.name.startsWith(prefix) && !it.name.endsWith(".part") }
            ?.filter { now - it.lastModified() <= maxAgeMs }
            ?.maxByOrNull { it.lastModified() }
            ?: return null
        if (candidate.length() <= 0L) return null
        if (isTooShort(candidate, requiredDurationMs)) {
            Log.w("ShareAudioResolver", "Caché de audio demasiado corta, se descarta: ${candidate.name}")
            candidate.delete()
            return null
        }
        return AudioSource(candidate, mimeForExtension(candidate.extension), isTemporary = true)
    }

    /**
     * Downloads the stream in ranged chunks. A single long GET is throttled by the CDN
     * (observed ~33 KB/s), while each ranged request starts with a fresh burst, so the first
     * chunk also reveals the total size and the rest are fetched concurrently.
     */
    private fun downloadStream(
        context: Context,
        streamUrl: String,
        songId: String,
        onProgress: (Int) -> Unit
    ): AudioSource? {
        val client = okHttpClient.newBuilder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()

        val dir = getShareCacheDir(context)
        val prefix = audioCachePrefix(songId)
        val partFile = File(dir, "$prefix.part")
        val maxBytes = 30L * 1024 * 1024

        return try {
            val probe = readRange(client, streamUrl, 0L, CHUNK_SIZE - 1L, maxBytes)
                ?: return null

            if (probe.code == 200) {
                // The server ignored the Range header and sent the whole body in one go.
                if (probe.body.size.toLong() >= maxBytes) {
                    partFile.delete()
                    return null
                }
                partFile.writeBytes(probe.body)
                onProgress(100)
                return finishDownload(dir, songId, probe.contentType, streamUrl, partFile)
            }
            if (probe.code == 416 || probe.body.isEmpty()) {
                partFile.delete()
                return null
            }

            val total = probe.totalSize
            if (total <= 0L || total > maxBytes) {
                // Unknown length (or larger than the cap): single plain request, bounded.
                return downloadWhole(client, streamUrl, dir, songId, partFile, onProgress)
            }

            FileOutputStream(partFile).use { output ->
                val channel = output.channel
                channel.write(ByteBuffer.wrap(probe.body), 0L)

                val written = AtomicLong(probe.body.size.toLong())
                onProgress(progressPercent(written.get(), total))

                val ranges = ArrayList<LongRange>()
                var start = probe.body.size.toLong()
                while (start < total) {
                    val end = minOf(start + CHUNK_SIZE - 1L, total - 1L)
                    ranges.add(start..end)
                    start = end + 1L
                }

                val pool = Executors.newFixedThreadPool(
                    minOf(MAX_PARALLEL_CHUNKS, ranges.size.coerceAtLeast(1))
                )
                try {
                    val futures = ranges.map { range ->
                        pool.submit {
                            val chunk = readRange(client, streamUrl, range.first, range.last, maxBytes)
                                ?: throw IOException("Fallo al descargar bytes ${range.first}-${range.last}")
                            val expected = range.last - range.first + 1L
                            if (chunk.body.size.toLong() != expected) {
                                throw IOException(
                                    "Trozo incompleto ${range.first}-${range.last}: " +
                                        "${chunk.body.size} de $expected bytes"
                                )
                            }
                            // Positional writes: thread safe and they do not share the channel position.
                            channel.write(ByteBuffer.wrap(chunk.body), range.first)
                            val done = written.addAndGet(chunk.body.size.toLong())
                            onProgress(progressPercent(done, total))
                        }
                    }
                    futures.forEach { it.get() }
                } finally {
                    pool.shutdownNow()
                }
            }

            if (partFile.length() != total) {
                partFile.delete()
                return null
            }
            onProgress(100)
            finishDownload(dir, songId, probe.contentType, streamUrl, partFile)
        } catch (e: Exception) {
            partFile.delete()
            null
        }
    }

    /** Single GET used when the server does not report a total size. */
    private fun downloadWhole(
        client: OkHttpClient,
        streamUrl: String,
        dir: File,
        songId: String,
        partFile: File,
        onProgress: (Int) -> Unit
    ): AudioSource? {
        val request = Request.Builder().url(streamUrl).build()
        val maxBytes = 30L * 1024 * 1024

        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    partFile.delete()
                    return null
                }
                val body = response.body ?: run {
                    partFile.delete()
                    return null
                }
                val contentType = response.header("Content-Type")
                var total = 0L
                FileOutputStream(partFile).use { output ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (total < maxBytes) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            total += read
                        }
                    }
                }
                if (total == 0L || total >= maxBytes) {
                    partFile.delete()
                    return null
                }
                onProgress(100)
                finishDownload(dir, songId, contentType, streamUrl, partFile)
            }
        } catch (e: Exception) {
            partFile.delete()
            null
        }
    }

    private class RangeResponse(
        val code: Int,
        val body: ByteArray,
        val totalSize: Long,
        val contentType: String?
    )

    private fun readRange(
        client: OkHttpClient,
        url: String,
        start: Long,
        end: Long,
        maxBytes: Long
    ): RangeResponse? {
        val request = Request.Builder()
            .url(url)
            .header("Range", "bytes=$start-$end")
            .build()

        return try {
            client.newCall(request).execute().use { response ->
                val body = response.body ?: return null
                val bytes = body.byteStream().use { input -> readAtMost(input, maxBytes) }
                val totalSize = response.header("Content-Range")
                    ?.substringAfterLast('/')
                    ?.trim()
                    ?.toLongOrNull()
                    ?: -1L
                RangeResponse(
                    code = response.code,
                    body = bytes,
                    totalSize = totalSize,
                    contentType = response.header("Content-Type")
                )
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun readAtMost(input: java.io.InputStream, limit: Long): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (total < limit) {
            val toRead = minOf(buffer.size.toLong(), limit - total).toInt()
            val read = input.read(buffer, 0, toRead)
            if (read == -1) break
            output.write(buffer, 0, read)
            total += read
        }
        return output.toByteArray()
    }

    private fun progressPercent(done: Long, total: Long): Int =
        ((done * 100L) / total).toInt().coerceIn(0, 99)

    private fun finishDownload(
        dir: File,
        songId: String,
        contentType: String?,
        url: String,
        partFile: File
    ): AudioSource? {
        val prefix = audioCachePrefix(songId)
        val extension = extensionForContentType(contentType ?: "audio/mp4", url)
        val finalFile = File(dir, buildAudioCacheName(songId, extension))
        if (finalFile.exists()) finalFile.delete()
        // Drop stale variants of the same song (other extension or leftover partial files).
        dir.listFiles { file ->
            file.isFile &&
                file.name.startsWith("$prefix.") &&
                file.name != finalFile.name &&
                file.name != partFile.name
        }?.forEach { it.delete() }

        if (!partFile.renameTo(finalFile) || finalFile.length() <= 0L) {
            partFile.delete()
            finalFile.delete()
            return null
        }
        return AudioSource(finalFile, mimeForExtension(extension), isTemporary = true)
    }

    private fun inferMimeType(filename: String): String {
        val lower = filename.lowercase()
        return when {
            lower.endsWith(".m4a") || lower.endsWith(".mp4") || lower.endsWith(".aac") -> "audio/mp4"
            lower.endsWith(".mp3") -> "audio/mpeg"
            lower.endsWith(".webm") -> "audio/webm"
            lower.endsWith(".ogg") -> "audio/ogg"
            else -> "audio/mp4"
        }
    }

    private fun extensionForContentType(contentType: String, url: String): String {
        val lower = contentType.lowercase()
        return when {
            lower.contains("mp4") || lower.contains("m4a") || lower.contains("aac") -> "m4a"
            lower.contains("mpeg") || lower.contains("mp3") -> "mp3"
            lower.contains("webm") -> "webm"
            lower.contains("ogg") -> "ogg"
            url.contains(".m4a") -> "m4a"
            url.contains(".webm") -> "webm"
            else -> "m4a"
        }
    }

    private fun extensionForMime(mime: String): String {
        val lower = mime.lowercase()
        return when {
            lower.contains("mpeg") || lower.contains("mp3") -> "mp3"
            lower.contains("webm") -> "webm"
            lower.contains("ogg") -> "ogg"
            lower.contains("aac") -> "aac"
            else -> "m4a"
        }
    }

    private fun mimeForExtension(ext: String): String {
        return when (ext) {
            "m4a", "aac" -> "audio/mp4"
            "mp3" -> "audio/mpeg"
            "webm" -> "audio/webm"
            "ogg" -> "audio/ogg"
            else -> "audio/mp4"
        }
    }

    private fun getShareCacheDir(context: Context): File {
        val dir = File(context.cacheDir, "share")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun audioDurationMs(file: File): Long = try {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } finally {
            retriever.release()
        }
    } catch (_: Exception) {
        0L
    }

    /** Tolerancia de 1 s: un audio más corto que el final de la ventana del clip no sirve. */
    private fun isTooShort(file: File, requiredDurationMs: Long): Boolean {
        if (requiredDurationMs <= 0L) return false
        val durationMs = audioDurationMs(file)
        return durationMs > 0L && durationMs < requiredDurationMs - 1_000L
    }
}
