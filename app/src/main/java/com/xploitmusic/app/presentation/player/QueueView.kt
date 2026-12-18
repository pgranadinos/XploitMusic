package com.xploitmusic.app.presentation.player

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.xploitmusic.app.domain.model.Song
import com.xploitmusic.app.domain.model.SongOrigin
import kotlinx.coroutines.launch
import org.burnoutcrew.reorderable.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueView(
    upNext: List<Song>,
    onMove: (from: Int, to: Int) -> Unit,
    onRemove: (index: Int) -> Unit,
    onItemClick: (index: Int) -> Unit = {},
    originTags: Map<String, SongOrigin> = emptyMap(),
    onClearQueue: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    if (upNext.isEmpty()) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                "Tu cola está vacía",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }

    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var removedIds by remember { mutableStateOf(emptySet<String>()) }
    var pendingRemoval by remember { mutableStateOf<Song?>(null) }

    val visibleSongs = upNext.filterNot { it.id in removedIds }
    val latestUpNext by rememberUpdatedState(upNext)
    val latestVisibleSongs by rememberUpdatedState(visibleSongs)
    val latestOnRemove by rememberUpdatedState(onRemove)
    val latestOnMove by rememberUpdatedState(onMove)
    val latestOnItemClick by rememberUpdatedState(onItemClick)

    fun finalizePending() {
        val pending = pendingRemoval ?: return
        pendingRemoval = null
        val index = latestUpNext.indexOfFirst { it.id == pending.id }
        if (index >= 0) latestOnRemove(index)
        removedIds = removedIds - pending.id
    }

    fun requestRemoval(song: Song) {
        if (pendingRemoval != null) {
            snackbarHostState.currentSnackbarData?.dismiss()
            finalizePending()
        }
        removedIds = removedIds + song.id
        pendingRemoval = song
        scope.launch {
            val result = snackbarHostState.showSnackbar(
                message = "Canción eliminada de la cola",
                actionLabel = "Deshacer",
                duration = SnackbarDuration.Short
            )
            if (pendingRemoval?.id == song.id) {
                if (result == SnackbarResult.ActionPerformed) {
                    removedIds = removedIds - song.id
                    pendingRemoval = null
                } else {
                    finalizePending()
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            pendingRemoval?.let { pending ->
                val index = latestUpNext.indexOfFirst { it.id == pending.id }
                if (index >= 0) latestOnRemove(index)
            }
        }
    }

    val state = rememberReorderableLazyListState(onMove = { from, to ->
        val visible = latestVisibleSongs
        val fromSong = visible.getOrNull(from.index)
        val toSong = visible.getOrNull(to.index)
        if (fromSong != null && toSong != null) {
            val fromOriginal = latestUpNext.indexOf(fromSong)
            val toOriginal = latestUpNext.indexOf(toSong)
            if (fromOriginal >= 0 && toOriginal >= 0) {
                latestOnMove(fromOriginal, toOriginal)
            }
        }
    })

    Box(modifier = modifier) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "A continuación · ${upNext.size} canciones",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.weight(1f)
                )
                if (onClearQueue != null) {
                    TextButton(onClick = onClearQueue) {
                        Text("Limpiar cola")
                    }
                }
            }

            LazyColumn(
                state = state.listState,
                modifier = Modifier
                    .fillMaxSize()
                    .reorderable(state),
                contentPadding = PaddingValues(bottom = 80.dp)
            ) {
                itemsIndexed(items = visibleSongs, key = { _, item -> item.id }) { _, song ->
                    ReorderableItem(state, key = song.id) { isDragging ->
                        val elevation by animateDpAsState(
                            if (isDragging) 8.dp else 0.dp,
                            label = "elevation"
                        )
                        val alpha = if (isDragging) 0.8f else 1f
                        val originalIndex = upNext.indexOf(song)

                        SwipeToDismissBox(
                            state = rememberSwipeToDismissBoxState(
                                confirmValueChange = { dismissValue ->
                                    if (dismissValue == SwipeToDismissBoxValue.EndToStart) {
                                        requestRemoval(song)
                                        true
                                    } else {
                                        false
                                    }
                                }
                            ),
                            enableDismissFromStartToEnd = false,
                            backgroundContent = {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(vertical = 4.dp)
                                        .clip(MaterialTheme.shapes.extraSmall)
                                        .background(MaterialTheme.colorScheme.error.copy(alpha = 0.88f)),
                                    contentAlignment = Alignment.CenterEnd
                                ) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = "Eliminar de la cola",
                                        tint = MaterialTheme.colorScheme.onError,
                                        modifier = Modifier.padding(end = 16.dp)
                                    )
                                }
                            },
                            content = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp)
                                        .clickable {
                                            if (originalIndex >= 0) latestOnItemClick(originalIndex)
                                        }
                                        .shadow(elevation, MaterialTheme.shapes.extraSmall)
                                        .background(
                                            MaterialTheme.colorScheme.surfaceVariant,
                                            MaterialTheme.shapes.extraSmall
                                        )
                                        .clip(MaterialTheme.shapes.extraSmall)
                                        .padding(8.dp)
                                ) {
                                    AsyncImage(
                                        model = song.thumbnailUrl,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(MaterialTheme.shapes.extraSmall)
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = song.title,
                                            style = MaterialTheme.typography.bodyLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = song.artist,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            originTags[song.id]?.let { origin ->
                                                Text(
                                                    text = origin.label,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                                                )
                                            }
                                        }
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(48.dp)
                                            .detectReorderAfterLongPress(state),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Default.DragHandle,
                                            contentDescription = "Reordenar",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(24.dp)
                                        )
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 8.dp)
        )
    }
}
