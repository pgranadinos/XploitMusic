package com.xploitmusic.app.presentation.downloads

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xploitmusic.app.data.local.entity.DownloadedTrackEntity
import com.xploitmusic.app.data.repository.OfflineManager
import com.xploitmusic.app.domain.repository.DownloadStorageSettings
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class DownloadsViewModel @Inject constructor(
    private val offlineManager: OfflineManager,
    private val downloadStorageSettings: DownloadStorageSettings
) : ViewModel() {

    /** All download records (any status) */
    val allDownloads: StateFlow<List<DownloadedTrackEntity>> =
        offlineManager.getAllDownloads()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Only COMPLETED tracks for the offline library tab */
    val completedDownloads: StateFlow<List<DownloadedTrackEntity>> =
        offlineManager.getCompletedDownloads()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** QUEUED + DOWNLOADING + PAUSED tracks for the active tab */
    val activeDownloads: StateFlow<List<DownloadedTrackEntity>> =
        offlineManager.getActiveDownloads()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** FAILED tracks — shown separately so user can retry */
    val failedDownloads: StateFlow<List<DownloadedTrackEntity>> =
        offlineManager.getAllDownloads()
            .map { tracks -> tracks.filter { it.status == "FAILED" } }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Total bytes used by completed downloads */
    val storageUsedBytes: StateFlow<Long> =
        offlineManager.getStorageUsed()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0L)

    /** User-configured storage limit in bytes, shared with Ajustes */
    val maxStorageBytes: StateFlow<Long> = downloadStorageSettings.maxStorageMb
        .map { megabytes -> megabytes.toLong() * 1024 * 1024 }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            downloadStorageSettings.maxStorageMb.value.toLong() * 1024 * 1024
        )

    // ── Actions ──

    fun retryFailed(songId: String) {
        offlineManager.retryFailed(songId)
    }

    fun cancelDownload(songId: String) {
        offlineManager.cancelDownload(songId)
    }

    fun deleteDownload(songId: String) {
        viewModelScope.launch {
            offlineManager.deleteDownload(songId)
        }
    }

    /** Format bytes as human-readable string (KB / MB) */
    fun formatBytes(bytes: Long): String = when {
        bytes >= 1_048_576 -> "%.1f MB".format(bytes / 1_048_576.0)
        bytes >= 1_024     -> "${bytes / 1_024} KB"
        else               -> "$bytes B"
    }
}
