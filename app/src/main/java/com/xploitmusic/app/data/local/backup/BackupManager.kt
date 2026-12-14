package com.xploitmusic.app.data.local.backup

import androidx.room.withTransaction
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.xploitmusic.app.data.local.XploitDatabase
import com.xploitmusic.app.data.local.dao.PlayHistoryDao
import com.xploitmusic.app.data.local.dao.PlaylistDao
import com.xploitmusic.app.data.local.dao.SongDao
import com.xploitmusic.app.data.local.dao.TasteSignalDao
import com.xploitmusic.app.data.local.entity.DownloadedTrackEntity
import com.xploitmusic.app.data.local.entity.PlayHistoryEntity
import com.xploitmusic.app.data.local.entity.PlaylistEntity
import com.xploitmusic.app.data.local.entity.PlaylistSongCrossRef
import com.xploitmusic.app.data.local.entity.SongEntity
import com.xploitmusic.app.data.local.entity.TasteSignalEntity
import com.xploitmusic.app.data.repository.OfflineManager
import com.xploitmusic.app.domain.repository.AutoplaySettings
import com.xploitmusic.app.domain.repository.ThemeSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class BackupManager @Inject constructor(
    private val database: XploitDatabase,
    private val autoplaySettings: AutoplaySettings,
    private val themeSettings: ThemeSettings,
    private val sessionCleaner: SpotifySessionCleaner,
    private val offlineManager: OfflineManager
) {
    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()

    private data class SignalKey(
        val type: String,
        val songId: String?,
        val occurredAt: Long,
        val genre: String?
    )

    private companion object {
        val SUPPORTED_SCHEMA_VERSIONS = setOf(1, 2)
    }

    suspend fun exportJson(): String = withContext(Dispatchers.IO) {
        val songDao = database.songDao()
        val playlistDao = database.playlistDao()
        val downloadDao = database.downloadDao()
        val playHistoryDao = database.playHistoryDao()

        // 1. Favorites
        val favorites = songDao.getFavoritesList().map { s ->
            BackupFavoriteItem(
                songId = s.id,
                title = s.title,
                artist = s.artist,
                thumbnailUrl = s.thumbnailUrl,
                durationSeconds = s.durationSeconds,
                likedAt = s.likedAt,
                favoritePosition = s.favoritePosition
            )
        }

        // 2. Playlists with songs ordered by position
        val playlists = playlistDao.getAllPlaylists().first()
        val crossRefs = playlistDao.getAllCrossRefsOrdered().first()
        val allSongsMap = songDao.getAllSongs().first().associateBy { it.id }

        val backupPlaylists = playlists.map { p ->
            val pCrossRefs = crossRefs.filter { it.playlistId == p.playlistId }
            val pSongs = pCrossRefs.mapNotNull { ref ->
                val s = allSongsMap[ref.songId] ?: return@mapNotNull null
                BackupPlaylistSongItem(
                    songId = s.id,
                    title = s.title,
                    artist = s.artist,
                    thumbnailUrl = s.thumbnailUrl,
                    durationSeconds = s.durationSeconds,
                    position = ref.position
                )
            }
            BackupPlaylistItem(
                playlistId = p.playlistId,
                name = p.name,
                createdAt = p.createdAt,
                source = p.source,
                sourceId = p.sourceId,
                songs = pSongs
            )
        }

        // 3. Recents
        val recents = songDao.getRecents().first().map { s ->
            BackupRecentItem(
                songId = s.id,
                title = s.title,
                artist = s.artist,
                thumbnailUrl = s.thumbnailUrl,
                durationSeconds = s.durationSeconds,
                lastPlayedAt = s.lastPlayedAt ?: 0L
            )
        }

        // 4. Play History
        val history = playHistoryDao.getAllHistory().first().map { h ->
            BackupHistoryItem(
                contextId = h.contextId,
                title = h.title,
                description = h.description,
                type = h.type,
                imageUrl = h.imageUrl,
                playedAtTimestamp = h.playedAtTimestamp,
                progressMs = h.progressMs
            )
        }

        // 5. Downloads metadata (no binary audio)
        val downloads = downloadDao.getAll().first().map { d ->
            BackupDownloadItem(
                songId = d.songId,
                title = d.title,
                artist = d.artist,
                thumbnailUrl = d.thumbnailUrl,
                durationSeconds = d.durationSeconds,
                quality = d.quality,
                downloadedAt = d.downloadedAt
            )
        }

        // 6. Taste signals (eventos crudos; sin pesos)
        val tasteSignals = database.tasteSignalDao().getAll().map { s ->
            BackupTasteSignalItem(
                songId = s.songId,
                type = s.type,
                occurredAt = s.occurredAt,
                genre = s.genre,
                originalTag = s.originalTag
            )
        }

        // 7. Settings (sin tokens, sin sesión y sin preferencias de audio/clip)
        val settings = BackupSettingsItem(
            isAutoplayEnabled = autoplaySettings.enabled.value,
            themeMode = themeSettings.themeMode.value.name
        )

        val root = BackupRoot(
            schemaVersion = 2,
            exportedAt = System.currentTimeMillis(),
            favorites = favorites,
            playlists = backupPlaylists,
            recents = recents,
            playHistory = history,
            downloads = downloads,
            settings = settings,
            tasteSignals = tasteSignals
        )

        gson.toJson(root)
    }

    fun parseAndValidateJson(jsonString: String): Result<Pair<BackupRoot, BackupSummary>> {
        return try {
            if (jsonString.isBlank()) {
                return Result.failure(IllegalArgumentException("El archivo JSON está vacío"))
            }
            val root = gson.fromJson(jsonString, BackupRoot::class.java)
                ?: return Result.failure(IllegalArgumentException("El JSON no tiene una estructura válida"))

            if (root.schemaVersion !in SUPPORTED_SCHEMA_VERSIONS) {
                return Result.failure(IllegalArgumentException("Versión de esquema no soportada: ${root.schemaVersion}"))
            }

            val favCount = root.favorites.size
            val playlistCount = root.playlists.size
            val songCount = root.playlists.sumOf { it.songs.size }

            val summary = BackupSummary(
                favoriteCount = favCount,
                playlistCount = playlistCount,
                songCount = songCount
            )
            Result.success(Pair(root, summary))
        } catch (e: Exception) {
            Result.failure(IllegalArgumentException("Error al validar el archivo JSON: ${e.message}", e))
        }
    }

    /**
     * Fusiona la copia con los datos locales por id:
     * - canciones: inserta si no existen, actualiza si existen;
     * - favoritos: conserva los locales y añade los del archivo en su orden;
     * - playlists: upsert por playlistId (misma id reemplaza sus canciones);
     * - recientes e historial: fusionan por id sin duplicar;
     * - descargas: COMPLETED si el archivo ya existe en disco, PENDING si no.
     */
    suspend fun importJsonMerge(root: BackupRoot): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            if (root.schemaVersion !in SUPPORTED_SCHEMA_VERSIONS) {
                return@withContext Result.failure(IllegalArgumentException("Versión de esquema no soportada"))
            }

            // El sistema de archivos se consulta fuera de la transacción.
            val existingDownloads = database.downloadDao().getAll().first()
                .associateBy { it.songId }
            val filesBySongId: Map<String, File?> = root.downloads.associate { d ->
                d.songId to offlineManager.findExistingAudioFile(d.songId)
            }

            database.withTransaction {
                val songDao = database.songDao()
                val playlistDao = database.playlistDao()
                val downloadDao = database.downloadDao()
                val playHistoryDao = database.playHistoryDao()
                val tasteSignalDao = database.tasteSignalDao()

                mergeFavorites(root.favorites, songDao)
                mergeRecents(root.recents, songDao)
                mergePlaylists(root.playlists, songDao, playlistDao)
                mergeHistory(root.playHistory, playHistoryDao)
                mergeDownloads(root.downloads, existingDownloads, filesBySongId, downloadDao)
                mergeTasteSignals(root.tasteSignals, tasteSignalDao)
            }

            // Restore settings
            if (root.settings.isAutoplayEnabled != autoplaySettings.enabled.value) {
                autoplaySettings.toggle()
            }
            try {
                val theme = com.xploitmusic.app.core.theme.AppTheme.valueOf(root.settings.themeMode)
                themeSettings.setThemeMode(theme)
            } catch (_: Exception) {}

            // Una copia restaurada no debe conservar la sesión de Spotify de la app actual.
            sessionCleaner.clear()

            // Las descargas PENDING se reencolan con la preferencia de red vigente.
            offlineManager.enqueuePendingDownloads()

            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun mergeFavorites(
        favorites: List<BackupFavoriteItem>,
        songDao: SongDao
    ) {
        if (favorites.isEmpty()) return

        val result = songDao.getFavoritesList().toMutableList()
        val ordered = favorites.withIndex()
            .sortedWith(compareBy({ it.value.favoritePosition }, { it.index }))
            .map { it.value }

        ordered.forEach { fav ->
            val index = result.indexOfFirst { it.id == fav.songId }
            if (index >= 0) {
                val local = result[index]
                result[index] = local.copy(
                    title = fav.title,
                    artist = fav.artist,
                    thumbnailUrl = fav.thumbnailUrl,
                    durationSeconds = fav.durationSeconds,
                    isFavorite = true,
                    likedAt = local.likedAt ?: fav.likedAt
                )
            } else {
                val insertAt = fav.favoritePosition.coerceIn(0, result.size)
                result.add(
                    insertAt,
                    SongEntity(
                        id = fav.songId,
                        title = fav.title,
                        artist = fav.artist,
                        thumbnailUrl = fav.thumbnailUrl,
                        durationSeconds = fav.durationSeconds,
                        isFavorite = true,
                        likedAt = fav.likedAt,
                        favoritePosition = fav.favoritePosition
                    )
                )
            }
        }

        result.forEachIndexed { index, song ->
            val existing = songDao.getSongById(song.id)
            if (existing == null) {
                songDao.insertSong(song.copy(isFavorite = true, favoritePosition = index))
            } else {
                songDao.updateSong(
                    existing.copy(
                        title = song.title,
                        artist = song.artist,
                        thumbnailUrl = song.thumbnailUrl,
                        durationSeconds = song.durationSeconds,
                        isFavorite = true,
                        likedAt = song.likedAt,
                        favoritePosition = index
                    )
                )
            }
        }
    }

    private suspend fun mergeRecents(
        recents: List<BackupRecentItem>,
        songDao: SongDao
    ) {
        recents.forEach { rec ->
            val existing = songDao.getSongById(rec.songId)
            if (existing == null) {
                songDao.insertSong(
                    SongEntity(
                        id = rec.songId,
                        title = rec.title,
                        artist = rec.artist,
                        thumbnailUrl = rec.thumbnailUrl,
                        durationSeconds = rec.durationSeconds,
                        lastPlayedAt = rec.lastPlayedAt
                    )
                )
            } else {
                songDao.updateSong(
                    existing.copy(
                        title = rec.title,
                        artist = rec.artist,
                        thumbnailUrl = rec.thumbnailUrl,
                        durationSeconds = rec.durationSeconds,
                        lastPlayedAt = maxOf(existing.lastPlayedAt ?: 0L, rec.lastPlayedAt)
                    )
                )
            }
        }
    }

    private suspend fun mergePlaylists(
        playlists: List<BackupPlaylistItem>,
        songDao: SongDao,
        playlistDao: PlaylistDao
    ) {
        playlists.forEach { p ->
            // Las canciones deben existir antes de crear las referencias (FK).
            p.songs.forEach { songItem ->
                if (songDao.getSongById(songItem.songId) == null) {
                    songDao.insertSong(
                        SongEntity(
                            id = songItem.songId,
                            title = songItem.title,
                            artist = songItem.artist,
                            thumbnailUrl = songItem.thumbnailUrl,
                            durationSeconds = songItem.durationSeconds
                        )
                    )
                }
            }

            val targetId = resolvePlaylistId(p, playlistDao)
            val actualId = playlistDao.createPlaylist(
                PlaylistEntity(
                    playlistId = targetId,
                    name = p.name,
                    createdAt = p.createdAt,
                    source = p.source,
                    sourceId = p.sourceId
                )
            )

            // Misma playlist: sus canciones se reemplazan por las del archivo.
            playlistDao.clearPlaylistSongs(actualId)
            p.songs.forEach { songItem ->
                playlistDao.insertPlaylistSongCrossRef(
                    PlaylistSongCrossRef(
                        playlistId = actualId,
                        songId = songItem.songId,
                        position = songItem.position
                    )
                )
            }
        }
    }

    private suspend fun resolvePlaylistId(
        playlist: BackupPlaylistItem,
        playlistDao: PlaylistDao
    ): Long {
        if (playlistDao.getPlaylistByIdOnce(playlist.playlistId) != null) {
            return playlist.playlistId
        }
        val source = playlist.source
        val sourceId = playlist.sourceId
        if (!source.isNullOrBlank() && !sourceId.isNullOrBlank()) {
            playlistDao.findPlaylistIdBySource(source, sourceId)?.let { return it }
        }
        return playlist.playlistId
    }

    private suspend fun mergeHistory(
        history: List<BackupHistoryItem>,
        playHistoryDao: PlayHistoryDao
    ) {
        history.forEach { h ->
            val existing = playHistoryDao.getByContextId(h.contextId)
            if (existing == null || h.playedAtTimestamp >= existing.playedAtTimestamp) {
                playHistoryDao.insertOrUpdate(
                    PlayHistoryEntity(
                        contextId = h.contextId,
                        title = h.title,
                        description = h.description,
                        type = h.type,
                        imageUrl = h.imageUrl,
                        playedAtTimestamp = h.playedAtTimestamp,
                        progressMs = h.progressMs
                    )
                )
            }
        }
    }

    private suspend fun mergeTasteSignals(
        signals: List<BackupTasteSignalItem>,
        tasteSignalDao: TasteSignalDao
    ) {
        if (signals.isEmpty()) return

        // Reimportar la misma copia no debe duplicar eventos.
        val seen = tasteSignalDao.getAll()
            .map { SignalKey(it.type, it.songId, it.occurredAt, it.genre) }
            .toMutableSet()

        val toInsert = signals.mapNotNull { s ->
            val key = SignalKey(s.type, s.songId, s.occurredAt, s.genre)
            if (!seen.add(key)) return@mapNotNull null
            TasteSignalEntity(
                songId = s.songId,
                type = s.type,
                occurredAt = s.occurredAt,
                genre = s.genre,
                originalTag = s.originalTag
            )
        }

        if (toInsert.isNotEmpty()) {
            tasteSignalDao.insertAll(toInsert)
        }
    }

    private suspend fun mergeDownloads(
        downloads: List<BackupDownloadItem>,
        existingBySongId: Map<String, DownloadedTrackEntity>,
        filesBySongId: Map<String, File?>,
        downloadDao: com.xploitmusic.app.data.local.dao.DownloadDao
    ) {
        downloads.forEach { d ->
            val existing = existingBySongId[d.songId]
            val existingFile = existing?.filePath?.let { File(it) }
            val existingFileValid =
                existingFile != null && existingFile.exists() && existingFile.length() > 0L

            if (existing != null && existing.status == "COMPLETED" && existingFileValid) {
                return@forEach
            }
            if (existing != null && (existing.status == "QUEUED" || existing.status == "DOWNLOADING")) {
                return@forEach
            }

            val file = filesBySongId[d.songId]
            val completed = file != null && file.length() > 0L

            downloadDao.insertRaw(
                DownloadedTrackEntity(
                    id = existing?.id ?: 0,
                    songId = d.songId,
                    title = d.title,
                    artist = d.artist,
                    thumbnailUrl = d.thumbnailUrl,
                    durationSeconds = d.durationSeconds,
                    status = if (completed) "COMPLETED" else "PENDING",
                    progress = if (completed) 100 else 0,
                    filePath = if (completed) file?.absolutePath else null,
                    fileSizeBytes = if (completed) file?.length() ?: 0L else 0L,
                    quality = d.quality,
                    format = if (completed) file?.extension?.uppercase() ?: "M4A" else "M4A",
                    downloadedAt = if (completed) d.downloadedAt ?: file?.lastModified() else null,
                    errorMessage = if (completed) null else "Se descargará automáticamente"
                )
            )
        }
    }
}
