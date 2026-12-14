package com.xploitmusic.app.data.repository

import android.util.Log
import com.xploitmusic.app.data.local.dao.TasteSignalDao
import com.xploitmusic.app.data.local.entity.TasteSignalEntity
import com.xploitmusic.app.domain.model.Song
import com.xploitmusic.app.domain.recommendation.TasteGenreNormalizer
import com.xploitmusic.app.domain.recommendation.TasteSignalType
import kotlinx.coroutines.CancellationException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Punto único de registro de señales de gusto desde la app.
 * Las señales se graban sin depender del estado de red.
 */
@Singleton
class TasteSignalRecorder @Inject constructor(
    private val tasteSignalDao: TasteSignalDao
) {

    private companion object {
        const val TAG = "XploitDebug"
    }

    suspend fun recordSearchClick(song: Song) = record(TasteSignalType.SEARCH_CLICK, song)

    suspend fun recordFavorite(song: Song) = record(TasteSignalType.FAVORITE, song)

    suspend fun recordPlaylistAdd(song: Song) = record(TasteSignalType.PLAYLIST_ADD, song)

    suspend fun recordDownload(song: Song) = record(TasteSignalType.DOWNLOAD, song)

    private suspend fun record(type: TasteSignalType, song: Song) {
        try {
            tasteSignalDao.insert(
                TasteSignalEntity(
                    songId = song.id,
                    type = type.name,
                    occurredAt = System.currentTimeMillis(),
                    // Género canónico de 2b; el tag crudo se conserva aparte.
                    genre = TasteGenreNormalizer.normalize(song.genre).first?.label,
                    originalTag = song.genre
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Un fallo de Room no debe afectar a favorito, playlist ni descarga.
            Log.w(TAG, "TasteSignalRecorder: no se pudo registrar $type para '${song.id}': ${e.message}")
        }
    }
}
