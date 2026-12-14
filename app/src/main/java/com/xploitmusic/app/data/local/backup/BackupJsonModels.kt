package com.xploitmusic.app.data.local.backup

import com.google.gson.annotations.SerializedName

data class BackupRoot(
    @SerializedName("schemaVersion")
    val schemaVersion: Int = 1,
    @SerializedName("exportedAt")
    val exportedAt: Long = System.currentTimeMillis(),
    @SerializedName("favorites")
    val favorites: List<BackupFavoriteItem> = emptyList(),
    @SerializedName("playlists")
    val playlists: List<BackupPlaylistItem> = emptyList(),
    @SerializedName("recents")
    val recents: List<BackupRecentItem> = emptyList(),
    @SerializedName("playHistory")
    val playHistory: List<BackupHistoryItem> = emptyList(),
    @SerializedName("downloads")
    val downloads: List<BackupDownloadItem> = emptyList(),
    @SerializedName("settings")
    val settings: BackupSettingsItem = BackupSettingsItem(),
    @SerializedName("tasteSignals")
    val tasteSignals: List<BackupTasteSignalItem> = emptyList()
)

data class BackupFavoriteItem(
    @SerializedName("songId") val songId: String,
    @SerializedName("title") val title: String,
    @SerializedName("artist") val artist: String,
    @SerializedName("thumbnailUrl") val thumbnailUrl: String,
    @SerializedName("durationSeconds") val durationSeconds: Long,
    @SerializedName("likedAt") val likedAt: Long?,
    @SerializedName("favoritePosition") val favoritePosition: Int = 0
)

data class BackupPlaylistItem(
    @SerializedName("playlistId") val playlistId: Long,
    @SerializedName("name") val name: String,
    @SerializedName("createdAt") val createdAt: Long,
    @SerializedName("source") val source: String? = null,
    @SerializedName("sourceId") val sourceId: String? = null,
    @SerializedName("songs") val songs: List<BackupPlaylistSongItem> = emptyList()
)

data class BackupPlaylistSongItem(
    @SerializedName("songId") val songId: String,
    @SerializedName("title") val title: String,
    @SerializedName("artist") val artist: String,
    @SerializedName("thumbnailUrl") val thumbnailUrl: String,
    @SerializedName("durationSeconds") val durationSeconds: Long,
    @SerializedName("position") val position: Int
)

data class BackupRecentItem(
    @SerializedName("songId") val songId: String,
    @SerializedName("title") val title: String,
    @SerializedName("artist") val artist: String,
    @SerializedName("thumbnailUrl") val thumbnailUrl: String,
    @SerializedName("durationSeconds") val durationSeconds: Long,
    @SerializedName("lastPlayedAt") val lastPlayedAt: Long
)

data class BackupHistoryItem(
    @SerializedName("contextId") val contextId: String,
    @SerializedName("title") val title: String,
    @SerializedName("description") val description: String,
    @SerializedName("type") val type: String,
    @SerializedName("imageUrl") val imageUrl: String,
    @SerializedName("playedAtTimestamp") val playedAtTimestamp: Long,
    @SerializedName("progressMs") val progressMs: Long = 0L
)

data class BackupDownloadItem(
    @SerializedName("songId") val songId: String,
    @SerializedName("title") val title: String,
    @SerializedName("artist") val artist: String,
    @SerializedName("thumbnailUrl") val thumbnailUrl: String,
    @SerializedName("durationSeconds") val durationSeconds: Long,
    @SerializedName("quality") val quality: String = "NORMAL",
    @SerializedName("downloadedAt") val downloadedAt: Long? = null
)

data class BackupSettingsItem(
    @SerializedName("isAutoplayEnabled") val isAutoplayEnabled: Boolean = true,
    @SerializedName("themeMode") val themeMode: String = "NOCHE"
)

data class BackupTasteSignalItem(
    @SerializedName("songId") val songId: String? = null,
    @SerializedName("type") val type: String,
    @SerializedName("occurredAt") val occurredAt: Long,
    @SerializedName("genre") val genre: String? = null,
    @SerializedName("originalTag") val originalTag: String? = null
)

data class BackupSummary(
    val favoriteCount: Int,
    val playlistCount: Int,
    val songCount: Int
)
