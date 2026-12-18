package com.xploitmusic.app.domain.repository

import com.xploitmusic.app.domain.model.PlayerError
import com.xploitmusic.app.domain.model.Song
import kotlinx.coroutines.flow.Flow

/**
 * Discontinuidad de posición notificada por el reproductor.
 *
 * [oldMediaId] y [oldPositionMs] describen la canción y posición que se
 * abandonan; [isAutoTransition] es true solo cuando el avance lo provocó el
 * fin natural de la canción (no un seek, borrado o cambio de cola).
 */
data class PositionDiscontinuity(
    val oldMediaId: String?,
    val oldPositionMs: Long,
    val isAutoTransition: Boolean
)

/**
 * Fin natural de la canción actual, notificado en STATE_ENDED.
 *
 * [mediaId] identifica el item que terminó y [durationMs] es su duración
 * conocida en el momento del callback (0 si no se conoce).
 */
data class NaturalEnd(
    val mediaId: String?,
    val durationMs: Long
)

interface PlayerRepository {
    /** Emits the currently loaded Song reconstructed from MediaItem metadata, or null if nothing is loaded */
    val currentSong: Flow<Song?>
    val isPlaying: Flow<Boolean>
    val currentPosition: Flow<Long>
    val duration: Flow<Long>
    val trackEnded: Flow<Unit>

    /** Emits the mediaId of the new track when ExoPlayer transitions between items */
    val mediaItemTransition: Flow<String?>

    /** Emits each position discontinuity with the outgoing item and position */
    val positionDiscontinuity: Flow<PositionDiscontinuity>

    /** Emits the finished item and its duration when the player reaches STATE_ENDED */
    val naturalEnd: Flow<NaturalEnd>

    suspend fun play()
    suspend fun awaitPlaybackStarted(songId: String)
    suspend fun pause()
    suspend fun seekTo(position: Long)
    suspend fun prepare(url: String, song: Song)
    suspend fun addNextMediaItem(url: String, song: Song)
    suspend fun clearUpcomingMediaItems()
    suspend fun removeUpcomingMediaItem(index: Int)
    suspend fun clearQueue()
    suspend fun hasNextMediaItem(): Boolean
    suspend fun skipToNext()
    fun release()

    // Shuffle & Repeat controls
    fun setRepeatMode(repeatMode: Int)
    fun setShuffleModeEnabled(shuffleModeEnabled: Boolean)

    /** Emits structured error information when ExoPlayer encounters a playback error */
    val playerError: Flow<PlayerError>

    /** Returns the mediaId of the currently loaded MediaItem in the player controller, or null if none */
    suspend fun currentMediaId(): String? = null
}
