package com.xploitmusic.app.presentation.device

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import com.xploitmusic.app.domain.model.Song
import com.xploitmusic.app.presentation.components.ScreenHeader
import com.xploitmusic.app.presentation.downloads.DownloadsScreen
import com.xploitmusic.app.presentation.local.LocalMusicScreen

@Composable
fun DeviceScreen(
    onSongClick: (Song, List<Song>) -> Unit,
    onNavigateToSettings: () -> Unit = {},
    playingSongId: String? = null
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    val tabs = listOf("Descargas", "Música local")
    val stateHolder = rememberSaveableStateHolder()

    Column(modifier = Modifier.fillMaxSize()) {
        ScreenHeader(
            title = "En dispositivo",
            subtitle = "Descargas y música local",
            onSettingsClick = onNavigateToSettings
        )
        TabRow(
            selectedTabIndex = selectedTab,
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
            contentColor = MaterialTheme.colorScheme.primary
        ) {
            tabs.forEachIndexed { index, label ->
                Tab(
                    selected = selectedTab == index,
                    onClick = { selectedTab = index },
                    text = { Text(label, fontWeight = FontWeight.SemiBold) },
                    icon = {
                        Icon(
                            if (index == 0) Icons.Default.Download else Icons.Default.AudioFile,
                            contentDescription = null
                        )
                    }
                )
            }
        }
        stateHolder.SaveableStateProvider(selectedTab) {
            when (selectedTab) {
                0 -> DownloadsScreen(onSongClick = onSongClick)
                else -> LocalMusicScreen(
                    onSongClick = onSongClick,
                    playingSongId = playingSongId
                )
            }
        }
    }
}
