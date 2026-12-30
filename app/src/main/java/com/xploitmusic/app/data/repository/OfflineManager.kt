package com.xploitmusic.app.data.repository

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.xploitmusic.app.data.local.dao.DownloadDao
import com.xploitmusic.app.data.local.entity.DownloadedTrackEntity
import com.xploitmusic.app.data.service.DownloadWorker
import com.xploitmusic.app.data.service.StorageCleanupWorker
import com.xploitmusic.app.domain.model.DownloadNetworkPreference
import com.xploitmusic.app.domain.model.DownloadQuality
import com.xploitmusic.app.domain.model.Song
import com.xploitmusic.app.domain.repository.DownloadNetworkSettings
import com.xploitmusic.app.domain.repository.DownloadStorageSettings
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Orchestrates downloads, storage management, and offline availability checks.
 * Single point of entry for all download operations.
 */
@Singleton
class OfflineManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val downloadDao: DownloadDao,
    private val downloadNetworkSettings: DownloadNetworkSettings,
    private val downloadStorageSettings: DownloadStorageSettings,
    private val tasteSignalRecorder: TasteSignalRecorder
) {
    companion object {
        private const val TAG = "XploitDebug"

        private val AUDIO_EXTENSIONS = listOf("m4a", "webm", "mp3", "ogg", "aac")

        /** Red exigida a WorkManager según la preferencia del usuario. */
        internal fun networkTypeFor(preference: DownloadNetworkPreference): NetworkType =
            when (preference) {
                DownloadNetworkPreference.WIFI_ONLY -> NetworkType.UNMETERED
                DownloadNetworkPreference.MOBILE_ALLOWED -> NetworkType.CONNECTED
            }

        /** Constraint de descarga según la preferencia del usuario. */
        internal fun constraintsFor(preference: DownloadNetworkPreference): Constraints =
            Constraints.Builder()
                .setRequiredNetworkType(networkTypeFor(preference))
                .setRequiresStorageNotLow(true)
                .build()
    }

    // Hilt injects XploitApp fields before Application.onCreate. Resolving WorkManager here
    // would ask XploitApp for its configuration before workerFactory has been injected.
    private val workManager by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        WorkManager.getInstance(context)
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // ── Download Operations ──

    /**
     * Queue a single track for download.
     * Uses ExistingWorkPolicy.KEEP to avoid duplicate downloads.
     */
    fun downloadTrack(
        song: Song,
        quality: DownloadQuality = DownloadQuality.NORMAL,
        fromPlaylist: String? = null
    ) {
        val entity = DownloadedTrackEntity(
            songId = song.id,
            title = song.title,
            artist = song.artist,
            thumbnailUrl = song.thumbnailUrl,
            durationSeconds = song.durationSeconds.toLong(),
            status = "QUEUED",
            quality = quality.name,
            addedFromPlaylist = fromPlaylist
        )

        scope.launch {
            val wasEnqueued = enqueueAndRecord(entity, genre = song.genre)
            if (wasEnqueued) {
                val constraints = constraintsFor(downloadNetworkSettings.preference.value)

                val request = OneTimeWorkRequestBuilder<DownloadWorker>()
                    .setInputData(workDataOf(
                        DownloadWorker.KEY_SONG_ID to song.id,
                        DownloadWorker.KEY_QUALITY to quality.name
                    ))
                    .setConstraints(constraints)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                    .addTag("download_${song.id}")
                    .build()

                workManager.enqueueUniqueWork(
                    "download_${song.id}",
                    ExistingWorkPolicy.KEEP,
                    request
                )

                Log.d(TAG, "OfflineManager: Queued download for '${song.title}' (${quality.name})")
            } else {
                Log.d(TAG, "OfflineManager: Skipped enqueuing '${song.title}', already downloading or completed.")
            }
        }
    }

    /**
     * Encola la descarga y, solo si realmente se encoló (true), registra la señal
     * de gusto. Testable sin depender del scope interno de [downloadTrack].
     */
    internal suspend fun enqueueAndRecord(entity: DownloadedTrackEntity, genre: String?): Boolean {
        val wasEnqueued = downloadDao.enqueueDownload(entity)
        if (wasEnqueued) {
            tasteSignalRecorder.recordDownload(
                Song(
                    id = entity.songId,
                    title = entity.title,
                    artist = entity.artist,
                    thumbnailUrl = entity.thumbnailUrl,
                    durationSeconds = entity.durationSeconds,
                    genre = genre
                )
            )
        }
        return wasEnqueued
    }

    /** Download all tracks in a playlist */
    fun downloadPlaylist(
        playlistName: String,
        songs: List<Song>,
        quality: DownloadQuality = DownloadQuality.NORMAL
    ) {
        songs.forEach { song ->
            downloadTrack(song, quality, fromPlaylist = playlistName)
        }
        Log.d(TAG, "OfflineManager: Queued ${songs.size} tracks from playlist '$playlistName'")
    }

    /** Cancel a pending/active download */
    fun cancelDownload(songId: String) {
        workManager.cancelUniqueWork("download_$songId")
        scope.launch {
            val entity = downloadDao.getBySongId(songId)
            if (entity != null && entity.status != "COMPLETED") {
                entity.filePath?.let { File(it).delete() }
                downloadDao.delete(songId)
            }
        }
        Log.d(TAG, "OfflineManager: Cancelled download for $songId")
    }

    /** Delete a completed download (file + DB record) */
    suspend fun deleteDownload(songId: String) {
        val entity = downloadDao.getBySongId(songId) ?: return
        entity.filePath?.let { path -> File(path).delete() }
        downloadDao.delete(songId)
        Log.d(TAG, "OfflineManager: Deleted download for '${entity.title}'")
    }

    /** Cancel all active/queued downloads and delete all downloaded files + DB records. */
    suspend fun clearAllDownloads() {
        val all = downloadDao.getAll().first()
        val downloadDir = File(context.filesDir, "downloads")

        all.forEach { entity ->
            if (entity.status == "QUEUED" || entity.status == "DOWNLOADING") {
                workManager.cancelUniqueWork("download_${entity.songId}")
            }
            entity.filePath?.let { File(it).delete() }
            val partial = File(downloadDir, "${entity.songId}.part")
            if (partial.exists()) partial.delete()
            downloadDao.delete(entity.songId)
        }

        // Clean up any orphan .part files in the downloads directory
        if (downloadDir.exists()) {
            downloadDir.listFiles()?.forEach { file ->
                if (file.name.endsWith(".part")) {
                    file.delete()
                }
            }
        }
        Log.d(TAG, "OfflineManager: Cleared all downloads and cancelled active workers")
    }

    /** Check if a song is available offline */
    suspend fun isAvailableOffline(songId: String): Boolean {
        val entity = downloadDao.getCompletedBySongId(songId) ?: return false
        return entity.filePath?.let { File(it).exists() } == true
    }

    /** Returns the physical absolute path if the song is downloaded and intact, or null otherwise */
    suspend fun getOfflineFilePath(songId: String): String? {
        val entity = downloadDao.getCompletedBySongId(songId) ?: return null
        val path = entity.filePath ?: return null
        return if (File(path).exists()) path else null
    }

    /** Bumps the Last Accessed timestamp so the LRU eviction defers this track */
    suspend fun touchAccess(songId: String) {
        val timestamp = System.currentTimeMillis()
        downloadDao.touchAccess(songId, timestamp)
        Log.d(TAG, "OfflineManager: Touched LRU cache for $songId")
    }

    /** Run LRU eviction to stay under storage limit */
    suspend fun evictIfNeeded(maxBytes: Long? = null) {
        val limit = maxBytes ?: (downloadStorageSettings.readMaxStorageMb().toLong() * 1024L * 1024L)
        var used = downloadDao.getTotalStorageUsed() ?: 0L
        while (used > limit) {
            val lru = downloadDao.getLeastRecentlyUsed(1).firstOrNull() ?: break
            lru.filePath?.let { File(it).delete() }
            downloadDao.delete(lru.songId)
            used -= lru.fileSizeBytes
            Log.d(TAG, "OfflineManager: Evicted '${lru.title}' (${lru.fileSizeBytes / 1024}KB)")
        }
    }

    /** Re-executes LRU eviction whenever the configured storage limit changes. */
    suspend fun observeStorageLimit() {
        downloadStorageSettings.maxStorageMb.drop(1).collect { limitMb ->
            evictIfNeeded(limitMb.toLong() * 1024L * 1024L)
        }
    }

    // ── Observable State ──

    /** Re-enqueue a previously FAILED download */
    fun retryFailed(songId: String) {
        scope.launch {
            val entity = downloadDao.getBySongId(songId) ?: return@launch
            if (entity.status != "FAILED") return@launch

            // Delete any stale file remnants
            entity.filePath?.let { File(it).delete() }
            downloadDao.updateProgress(songId, "QUEUED", 0)

            val constraints = constraintsFor(downloadNetworkSettings.preference.value)

            val request = OneTimeWorkRequestBuilder<DownloadWorker>()
                .setInputData(workDataOf(
                    DownloadWorker.KEY_SONG_ID to songId,
                    DownloadWorker.KEY_QUALITY to entity.quality
                ))
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .addTag("download_$songId")
                .build()

            workManager.enqueueUniqueWork(
                "download_$songId",
                ExistingWorkPolicy.REPLACE, // Force re-run even if previous is done
                request
            )
            Log.d(TAG, "OfflineManager: Retrying FAILED download for '${entity.title}'")
        }
    }

    /**
     * Verify physical file integrity for all COMPLETED downloads.
     * If a file is missing or zero-bytes, marks the record as FAILED so user can retry.
     */
    suspend fun verifyIntegrity() {
        downloadDao.getLeastRecentlyUsed(Int.MAX_VALUE).forEach { entity ->
            if (entity.status != "COMPLETED") return@forEach
            val file = entity.filePath?.let { File(it) }
            val isCorrupt = file == null || !file.exists() || file.length() == 0L
            if (isCorrupt) {
                file?.delete()
                downloadDao.insertRaw(entity.copy(
                    status = "FAILED",
                    errorMessage = "Archivo no encontrado o corrupto — vuelve a descargar",
                    filePath = null,
                    fileSizeBytes = 0,
                    checksum = null
                ))
                Log.w(TAG, "OfflineManager: Integrity failure for '${entity.title}'")
            }
        }
    }

    /**
     * Reconcile completed downloads after a restore.
     * If the physical audio file is missing, the row becomes PENDING so it is
     * re-downloaded automatically with the current network preference.
     */
    suspend fun reconcileDownloads() {
        val completed = downloadDao.getCompleted().first()
        completed.forEach { entity ->
            val path = entity.filePath ?: getOfflineFilePath(entity.songId)
            val file = path?.let { File(it) }
            if (file == null || !file.exists() || file.length() == 0L) {
                downloadDao.insertRaw(
                    entity.copy(
                        status = "PENDING",
                        progress = 0,
                        filePath = null,
                        fileSizeBytes = 0,
                        checksum = null,
                        errorMessage = "Se descargará automáticamente"
                    )
                )
                Log.w(TAG, "OfflineManager: Reconciled missing download for '${entity.title}' -> PENDING")
            }
        }
    }

    /**
     * Queue every PENDING download (restored from a backup or reconciled after
     * an Auto Backup restore) with the current network preference.
     */
    suspend fun enqueuePendingDownloads() {
        val pending = downloadDao.getPending()
        if (pending.isEmpty()) return
        val networkType = networkTypeFor(downloadNetworkSettings.preference.value)
        pending.forEach { entity ->
            downloadDao.updateProgress(entity.songId, "QUEUED", 0)
            enqueueWorker(entity, networkType)
        }
        Log.d(TAG, "OfflineManager: Re-queued ${pending.size} pending downloads")
    }

    /**
     * Re-apply the network constraint to downloads that are still waiting.
     * RUNNING/PAUSED downloads are left untouched so progress is not lost.
     */
    suspend fun rescheduleWaitingDownloads(preference: DownloadNetworkPreference) {
        val waiting = downloadDao.getWaiting()
        if (waiting.isEmpty()) return
        val networkType = networkTypeFor(preference)
        waiting.forEach { entity ->
            if (entity.status == "PENDING") {
                downloadDao.updateProgress(entity.songId, "QUEUED", 0)
            }
            enqueueWorker(entity, networkType)
        }
        Log.d(TAG, "OfflineManager: Rescheduled ${waiting.size} downloads for $preference")
    }

    /**
     * Looks for an already downloaded audio file for [songId] in the downloads
     * directory, following the same naming used by DownloadWorker.
     */
    fun findExistingAudioFile(songId: String): File? {
        val downloadDir = File(context.filesDir, "downloads")
        if (!downloadDir.isDirectory) return null
        return AUDIO_EXTENSIONS.asSequence()
            .map { extension -> File(downloadDir, "$songId.$extension") }
            .firstOrNull { it.exists() && it.length() > 0L }
    }

    private fun enqueueWorker(
        entity: DownloadedTrackEntity,
        networkType: NetworkType
    ) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(networkType)
            .setRequiresStorageNotLow(true)
            .build()

        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(workDataOf(
                DownloadWorker.KEY_SONG_ID to entity.songId,
                DownloadWorker.KEY_QUALITY to entity.quality
            ))
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .addTag("download_${entity.songId}")
            .build()

        workManager.enqueueUniqueWork(
            "download_${entity.songId}",
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    /**
     * Schedule a daily periodic cleanup job using WorkManager.
     * Keeps storage usage under the configured limit by evicting least-recently-used tracks.
     * Safe to call multiple times — uses KEEP policy.
     */
    fun schedulePeriodicCleanup() {
        val request = PeriodicWorkRequestBuilder<StorageCleanupWorker>(24, TimeUnit.HOURS)
            .setConstraints(
                Constraints.Builder().setRequiresBatteryNotLow(true).build()
            )
            .build()

        workManager.enqueueUniquePeriodicWork(
            "offline_storage_cleanup",
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
        val limitMb = downloadStorageSettings.maxStorageMb.value
        Log.d(TAG, "OfflineManager: Scheduled periodic storage cleanup (max ${limitMb}MB)")
    }

    // ── Observable State ──

    fun getStorageUsed(): Flow<Long> = downloadDao.getAll().map { tracks ->
        tracks.filter { it.status == "COMPLETED" }.sumOf { it.fileSizeBytes }
    }

    fun getDownloadCount(): Flow<Int> = downloadDao.getDownloadCount()
    fun getAllDownloads(): Flow<List<DownloadedTrackEntity>> = downloadDao.getAll()
    fun getCompletedDownloads(): Flow<List<DownloadedTrackEntity>> = downloadDao.getCompleted()
    fun getActiveDownloads(): Flow<List<DownloadedTrackEntity>> = downloadDao.getActive()
}
