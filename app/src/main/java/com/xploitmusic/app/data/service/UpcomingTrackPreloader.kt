package com.xploitmusic.app.data.service

import com.xploitmusic.app.core.playback.TrackCacheWriter
import com.xploitmusic.app.core.playback.preloadWindow
import com.xploitmusic.app.core.util.PlaybackLogManager
import com.xploitmusic.app.core.util.Resource
import com.xploitmusic.app.data.repository.OfflineManager
import com.xploitmusic.app.domain.model.Song
import com.xploitmusic.app.domain.repository.QueueManager
import com.xploitmusic.app.domain.usecase.GetAudioStreamUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keeps the next [WINDOW_SIZE] queue tracks fully cached, so playback can keep
 * going when the network disappears.
 *
 * The window is anchored on whatever song actually started (selected in the
 * UI, searched and played, notification or headphones) and slides forward as
 * each track is consumed. A new selection re-anchors and cancels the previous
 * downloads.
 */
@Singleton
class UpcomingTrackPreloader @Inject constructor(
    private val queueManager: QueueManager,
    private val offlineManager: OfflineManager,
    private val getAudioStreamUseCase: GetAudioStreamUseCase,
    private val cacheWriter: TrackCacheWriter,
    private val playbackLogManager: PlaybackLogManager
) {
    companion object {
        const val WINDOW_SIZE = 5
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var windowJob: Job? = null
    private var windowSignature: String? = null
    private var lastSongId: String? = null

    /**
     * Called whenever the playing song or its upcoming queue may have changed.
     *
     * Returns the download job (or null when there is nothing to do) so tests
     * can join it deterministically; production callers ignore the result.
     */
    fun onPlaybackChanged(currentSongId: String?): Job? {
        if (currentSongId.isNullOrBlank()) return null
        lastSongId = currentSongId
        val upcoming = preloadWindow(queueManager.queue.value, currentSongId, WINDOW_SIZE)
        val signature = currentSongId + "|" + upcoming.joinToString(",") { it.id }
        if (signature == windowSignature) return windowJob
        windowSignature = signature
        windowJob?.cancel()
        if (upcoming.isEmpty()) {
            windowJob = null
            return null
        }
        windowJob = scope.launch { runWindow(upcoming) }
        return windowJob
    }

    /** Retries the current window once connectivity is back. */
    fun onNetworkRestored() {
        val current = lastSongId ?: return
        windowSignature = null
        onPlaybackChanged(current)
    }

    internal suspend fun runWindow(songs: List<Song>) {
        for (song in songs) {
            currentCoroutineContext().ensureActive()
            if (isAlreadyAvailable(song)) {
                playbackLogManager.log(
                    "PRECARGA",
                    "INFO",
                    "Ya disponible sin red: '${song.title}'"
                )
                continue
            }
            val url = resolveUrl(song)
            if (url == null) {
                playbackLogManager.log(
                    "PRECARGA",
                    "WARN",
                    "No se pudo resolver la siguiente canción '${song.title}'"
                )
                continue
            }
            val cached = cacheWriter.cache(song.id, url)
            playbackLogManager.log(
                "PRECARGA",
                if (cached) "INFO" else "WARN",
                if (cached) {
                    "Precargada '${song.title}'"
                } else {
                    "Fallo al precargar '${song.title}'"
                }
            )
        }
    }

    private suspend fun isAlreadyAvailable(song: Song): Boolean {
        if (song.id.startsWith("local_")) return true
        if (cacheWriter.isFullyCached(song.id)) return true
        return try {
            offlineManager.getOfflineFilePath(song.id) != null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun resolveUrl(song: Song): String? = try {
        val result = getAudioStreamUseCase(song.id)
        if (result is Resource.Success) result.data?.takeIf { it.isNotBlank() } else null
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
}
