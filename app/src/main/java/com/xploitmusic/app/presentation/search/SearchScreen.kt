package com.xploitmusic.app.presentation.search

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.xploitmusic.app.core.theme.warning
import com.xploitmusic.app.presentation.components.ScreenHeader
import com.xploitmusic.app.presentation.components.SectionHeader
import coil.compose.AsyncImage
import com.xploitmusic.app.domain.model.SearchResultItem
import com.xploitmusic.app.domain.model.Song
import com.xploitmusic.app.presentation.home.*
import com.xploitmusic.app.presentation.components.SongListItem

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    onSongClick: (Song) -> Unit,
    onNavigateToSettings: () -> Unit = {},
    playingSongId: String? = null,
    viewModel: HomeViewModel = hiltViewModel()
) {
    val searchQuery by viewModel.searchQuery.collectAsState()
    val searchState by viewModel.searchUiState.collectAsState()
    val suggestions by viewModel.suggestions.collectAsState()
    val recentStrings by viewModel.recentSearchStrings.collectAsState()
    val keyboardController = LocalSoftwareKeyboardController.current
    val uriHandler = LocalUriHandler.current

    var dropdownVisible by remember { mutableStateOf(false) }

    val onArtistClick: (String) -> Unit = { artistName ->
        viewModel.onSuggestionSelected(artistName)
        keyboardController?.hide()
        dropdownVisible = false
    }

    val recentQueries = recentStrings
        .distinctBy { it.trim().lowercase() }
        .take(10)

    val submitSearch = {
        val normalizedQuery = searchQuery.trim()
        if (normalizedQuery.isNotEmpty()) {
            viewModel.onSuggestionSelected(normalizedQuery)
        }
        keyboardController?.hide()
        dropdownVisible = false
    }

    val backgroundBrush = Brush.verticalGradient(
        colors = listOf(
            MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
            MaterialTheme.colorScheme.background
        )
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(backgroundBrush)
    ) {
        ScreenHeader(
            title = "Buscar",
            subtitle = "Canciones, artistas y playlists",
            onSettingsClick = onNavigateToSettings
        )

        // Search field — fixed at top, 56 dp height
        Box(modifier = Modifier.padding(horizontal = 16.dp)) {
            TextField(
                value = searchQuery,
                onValueChange = { viewModel.onSearchQueryChange(it) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .onFocusChanged { focusState ->
                        dropdownVisible = focusState.isFocused
                    },
                placeholder = { Text("¿Qué quieres escuchar?") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = {
                            viewModel.onSearchQueryChange("")
                            dropdownVisible = true
                        }) {
                            Icon(Icons.Default.Close, contentDescription = "Limpiar búsqueda")
                        }
                    }
                },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.82f),
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    cursorColor = MaterialTheme.colorScheme.primary
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = { submitSearch() }
                )
            )

            // Dropdown overlaid below the TextField
            SearchDropdown(
                query = searchQuery,
                recents = recentQueries,
                suggestions = suggestions,
                onRecentClick = { query ->
                    viewModel.onRecentSearchClick(query)
                    keyboardController?.hide()
                    dropdownVisible = false
                },
                onDeleteRecent = { query ->
                    viewModel.processAction(SearchAction.DeleteHistory(query))
                },
                onClearAll = {
                    viewModel.processAction(SearchAction.ClearHistory)
                },
                onSuggestionClick = { text ->
                    viewModel.onSuggestionSelected(text)
                    keyboardController?.hide()
                    dropdownVisible = false
                },
                visible = dropdownVisible,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 60.dp) // below the 56 dp field + 4 dp gap
            )
        }

        // Body: results / explore (chips removed per P3)
        Box(modifier = Modifier.weight(1f)) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
            if (searchQuery.isEmpty()) {
                item {
                    SectionHeader(
                        title = "Explorar",
                        subtitle = "Empieza por un género"
                    )
                }
                item {
                    ExploreGenres(
                        onGenreClick = { genre ->
                            viewModel.onSuggestionSelected(genre)
                            keyboardController?.hide()
                        }
                    )
                }
            } else {
                when (val state = searchState) {
                    is SearchState.Loading -> {
                        item {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp)
                                    .clip(MaterialTheme.shapes.extraSmall)
                            )
                        }
                    }
                    is SearchState.Success -> {
                        renderSearchResults(
                            songs = state.songs,
                            channels = state.channels,
                            playlists = state.playlists,
                            playingSongId = playingSongId,
                            onArtistClick = onArtistClick,
                            onPlaylistClick = { playlist -> uriHandler.openUri(playlist.url) }
                        ) { song ->
                            viewModel.recordSearchClick(song)
                            onSongClick(song)
                        }
                    }
                    is SearchState.PartialSuccess -> {
                        item {
                            SearchMessageCard(
                                message = "Mostramos los resultados disponibles. Algunas categorías no pudieron cargarse.",
                                icon = Icons.Default.WarningAmber
                            )
                        }
                        renderSearchResults(
                            songs = state.songs,
                            channels = state.channels,
                            playlists = state.playlists,
                            playingSongId = playingSongId,
                            onArtistClick = onArtistClick,
                            onPlaylistClick = { playlist -> uriHandler.openUri(playlist.url) }
                        ) { song ->
                            viewModel.recordSearchClick(song)
                            onSongClick(song)
                        }
                    }
                    is SearchState.Error -> {
                        item {
                            SearchMessageCard(
                                message = state.message,
                                icon = Icons.Default.ErrorOutline,
                                isError = true,
                                actionLabel = "Reintentar",
                                onAction = { viewModel.processAction(SearchAction.Retry) }
                            )
                        }
                    }
                    is SearchState.Empty -> {
                        item {
                            SearchMessageCard(
                                message = "Sin resultados para \"$searchQuery\"",
                                icon = Icons.Default.SearchOff
                            )
                        }
                    }
                    else -> {}
                }
            }
        }
        if (dropdownVisible) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable { dropdownVisible = false }
            )
        }
    }
}
}

private fun LazyListScope.renderSearchResults(
    songs: List<Song>,
    channels: List<SearchResultItem.ChannelResult>,
    playlists: List<SearchResultItem.PlaylistResult>,
    playingSongId: String?,
    onArtistClick: (String) -> Unit,
    onPlaylistClick: (SearchResultItem.PlaylistResult) -> Unit,
    onSongClick: (Song) -> Unit
) {
    if (songs.isNotEmpty()) {
        item {
            SectionHeader(
                title = "Canciones",
                subtitle = "${songs.size} resultados"
            )
        }
        items(songs, key = { it.id }) { song ->
            SongListItem(
                song = song,
                onClick = { onSongClick(song) },
                isPlaying = song.id == playingSongId,
                modifier = Modifier.padding(horizontal = 8.dp)
            )
        }
    }

    if (channels.isNotEmpty()) {
        item {
            SectionHeader(
                title = "Artistas",
                subtitle = "Perfiles relacionados"
            )
        }
        items(channels, key = { it.url }) { channel ->
            ChannelResultItem(
                channel = channel,
                onClick = { onArtistClick(channel.name) }
            )
        }
    }

    if (playlists.isNotEmpty()) {
        item {
            SectionHeader(
                title = "Playlists",
                subtitle = "Colecciones relacionadas"
            )
        }
        items(playlists, key = { it.url }) { playlist ->
            PlaylistResultItem(
                playlist = playlist,
                onClick = { onPlaylistClick(playlist) }
            )
        }
    }
}

@Composable
private fun ChannelResultItem(
    channel: SearchResultItem.ChannelResult,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clickable(onClick = onClick),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.68f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.22f))
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AsyncImage(
                model = channel.thumbnail,
                contentDescription = channel.name,
                modifier = Modifier.size(50.dp).clip(CircleShape),
                contentScale = ContentScale.Crop
            )
            Text(
                text = channel.name,
                modifier = Modifier.padding(start = 14.dp),
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun PlaylistResultItem(
    playlist: SearchResultItem.PlaylistResult,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clickable(onClick = onClick),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.68f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.22f))
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AsyncImage(
                model = playlist.thumbnail,
                contentDescription = playlist.name,
                modifier = Modifier.size(54.dp).clip(MaterialTheme.shapes.small),
                contentScale = ContentScale.Crop
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 14.dp)
            ) {
                Text(
                    text = playlist.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${playlist.videoCount} canciones",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = "Abrir playlist",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 8.dp)
            )
        }
    }
}

private data class GenreStyle(
    val label: String,
    val icon: ImageVector,
    val accent: Color
)

@Composable
private fun ExploreGenres(onGenreClick: (String) -> Unit) {
    val styles = listOf(
        GenreStyle("Pop latino", Icons.Default.Favorite, MaterialTheme.colorScheme.primary),
        GenreStyle("Rock", Icons.Default.MusicNote, MaterialTheme.colorScheme.tertiary),
        GenreStyle("Reggaetón", Icons.Default.LocalFireDepartment, MaterialTheme.colorScheme.error),
        GenreStyle("Salsa", Icons.Default.Audiotrack, MaterialTheme.colorScheme.warning),
        GenreStyle("Indie", Icons.Default.AutoAwesome, MaterialTheme.colorScheme.secondary),
        GenreStyle("Electrónica", Icons.Default.Bolt, MaterialTheme.colorScheme.primaryContainer)
    )
    Column(
        modifier = Modifier.padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        styles.chunked(2).forEach { rowGenres ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                rowGenres.forEach { genre ->
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .height(84.dp)
                            .clip(MaterialTheme.shapes.medium)
                            .clickable { onGenreClick(genre.label) },
                        shape = MaterialTheme.shapes.medium,
                        color = genre.accent.copy(alpha = 0.18f),
                        border = BorderStroke(1.dp, genre.accent.copy(alpha = 0.4f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Icon(
                                imageVector = genre.icon,
                                contentDescription = null,
                                tint = genre.accent,
                                modifier = Modifier.size(22.dp)
                            )
                            Text(
                                text = genre.label,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchMessageCard(
    message: String,
    icon: ImageVector = Icons.Default.Info,
    isError: Boolean = false,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    val accentColor = if (isError) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.primary
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.78f)
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier
                    .padding(end = 12.dp)
                    .size(22.dp)
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            if (actionLabel != null && onAction != null) {
                TextButton(onClick = onAction) {
                    Text(actionLabel)
                }
            }
        }
    }
}
