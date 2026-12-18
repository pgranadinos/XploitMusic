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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Info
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.xploitmusic.app.presentation.components.ScreenHeader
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

    var dropdownVisible by remember { mutableStateOf(false) }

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
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
            if (searchQuery.isEmpty()) {
                item {
                    SearchSectionHeader(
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
                        renderSearchResults(state.songs, state.channels, state.playlists, playingSongId) { song ->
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
                        renderSearchResults(state.songs, state.channels, state.playlists, playingSongId) { song ->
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
    }
}

private fun LazyListScope.renderSearchResults(
    songs: List<Song>,
    channels: List<SearchResultItem.ChannelResult>,
    playlists: List<SearchResultItem.PlaylistResult>,
    playingSongId: String?,
    onSongClick: (Song) -> Unit
) {
    if (songs.isNotEmpty()) {
        item {
            SearchSectionHeader(
                title = "Canciones",
                subtitle = "${songs.size} resultados"
            )
        }
        items(songs) { song ->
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
            SearchSectionHeader(
                title = "Artistas",
                subtitle = "Perfiles relacionados"
            )
        }
        items(channels) { channel ->
            ChannelResultItem(channel)
        }
    }

    if (playlists.isNotEmpty()) {
        item {
            SearchSectionHeader(
                title = "Playlists",
                subtitle = "Colecciones relacionadas"
            )
        }
        items(playlists) { playlist ->
            PlaylistResultItem(playlist)
        }
    }
}

@Composable
private fun ChannelResultItem(channel: SearchResultItem.ChannelResult) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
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
private fun PlaylistResultItem(playlist: SearchResultItem.PlaylistResult) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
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
        }
    }
}

@Composable
private fun SearchSectionHeader(
    title: String,
    subtitle: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 10.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (actionLabel != null && onAction != null) {
            TextButton(onClick = onAction) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
private fun ExploreGenres(onGenreClick: (String) -> Unit) {
    val genres = listOf("Pop latino", "Rock", "Reggaetón", "Salsa", "Indie", "Electrónica")
    Column(
        modifier = Modifier.padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        genres.chunked(2).forEachIndexed { rowIndex, rowGenres ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                rowGenres.forEachIndexed { columnIndex, genre ->
                    val accentAlpha = 0.16f + ((rowIndex + columnIndex) % 3) * 0.05f
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .height(72.dp)
                            .clip(MaterialTheme.shapes.medium)
                            .clickable { onGenreClick(genre) },
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = accentAlpha),
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.24f)
                        )
                    ) {
                        Box(
                            modifier = Modifier.padding(14.dp),
                            contentAlignment = Alignment.BottomStart
                        ) {
                            Text(
                                text = genre,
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
