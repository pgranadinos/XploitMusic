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
    var pendingRemoval by remember { mutableStateOf<PendingRemoval?>(null) }
    var removalGeneration by remember { mutableIntStateOf(0) }

    val visibleSongs = upNext.filterIndexed { index, _ ->
        index != pendingRemoval?.queueIndex
    }
    val latestUpNext by rememberUpdatedState(upNext)
    val latestVisibleSongs by rememberUpdatedState(visibleSongs)
    val latestOnRemove by rememberUpdatedState(onRemove)
    val latestOnMove by rememberUpdatedState(onMove)
    val latestOnItemClick by rememberUpdatedState(onItemClick)

    fun finalizePending() {
        val pending = pendingRemoval ?: return
        pendingRemoval = null
        if (latestUpNext.getOrNull(pending.queueIndex)?.id == pending.song.id) {
            latestOnRemove(pending.queueIndex)
        }
    }

    fun requestRemoval(rowIndex: Int, song: Song) {
        val previous = pendingRemoval
        var queueIndex = queueIndexForRow(latestUpNext, latestVisibleSongs, rowIndex)
        if (queueIndex < 0) return
        var occurrence = latestUpNext.take(queueIndex).count { it.id == song.id }

        if (previous != null) {
            snackbarHostState.currentSnackbarData?.dismiss()
            finalizePending()
            if (previous.queueIndex < queueIndex) {
                queueIndex -= 1
                if (previous.song.id == song.id) occurrence -= 1
            }
        }

        val generation = ++removalGeneration
        pendingRemoval = PendingRemoval(
            queueIndex = queueIndex,
            song = song,
            occurrence = occurrence.coerceAtLeast(0),
            generation = generation
        )
        scope.launch {
            val result = snackbarHostState.showSnackbar(
                message = "Canción eliminada de la cola",
                actionLabel = "Deshacer",
                duration = SnackbarDuration.Short
            )
            if (pendingRemoval?.generation == generation) {
                if (result == SnackbarResult.ActionPerformed) {
                    pendingRemoval = null
                } else {
                    finalizePending()
                }
            }
        }
    }

    LaunchedEffect(upNext) {
        val pending = pendingRemoval ?: return@LaunchedEffect
        val resolved = queueIndexForOccurrence(upNext, pending.song.id, pending.occurrence)
        if (resolved < 0) {
            // La canción pendiente pasó a ser la actual (o salió de la cola): cancelar.
            snackbarHostState.currentSnackbarData?.dismiss()
            pendingRemoval = null
        } else if (resolved != pending.queueIndex) {
            pendingRemoval = pending.copy(queueIndex = resolved)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            pendingRemoval?.let { pending ->
                if (latestUpNext.getOrNull(pending.queueIndex)?.id == pending.song.id) {
                    latestOnRemove(pending.queueIndex)
                }
            }
        }
    }

    val state = rememberReorderableLazyListState(onMove = { from, to ->
        val fromOriginal = queueIndexForRow(latestUpNext, latestVisibleSongs, from.index)
        val toOriginal = queueIndexForRow(latestUpNext, latestVisibleSongs, to.index)
        if (fromOriginal >= 0 && toOriginal >= 0) {
            latestOnMove(fromOriginal, toOriginal)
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
                itemsIndexed(
                    items = visibleSongs,
                    key = { rowIndex, item ->
                        "${item.id}#${queueIndexForRow(upNext, visibleSongs, rowIndex)}"
                    }
                ) { index, song ->
                    val rowKey = "${song.id}#${queueIndexForRow(upNext, visibleSongs, index)}"
                    ReorderableItem(state, key = rowKey) { isDragging ->
                        val elevation by animateDpAsState(
                            if (isDragging) 8.dp else 0.dp,
                            label = "elevation"
                        )
                        val alpha = if (isDragging) 0.8f else 1f

                        SwipeToDismissBox(
                            state = rememberSwipeToDismissBoxState(
                                confirmValueChange = { dismissValue ->
                                    if (dismissValue == SwipeToDismissBoxValue.EndToStart) {
                                        requestRemoval(index, song)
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
                                            var originalIndex =
                                                queueIndexForRow(latestUpNext, latestVisibleSongs, index)
                                            val pending = pendingRemoval
                                            if (pending != null) {
                                                snackbarHostState.currentSnackbarData?.dismiss()
                                                finalizePending()
                                                if (pending.queueIndex < originalIndex) {
                                                    originalIndex -= 1
                                                }
                                            }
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

/**
 * Maps a row of [visibleSongs] to its position in the real queue.
 *
 * [visibleSongs] must be [upNext] with zero or more items removed while keeping
 * order. Walking both lists in order resolves duplicate song ids by position
 * instead of by the first id match.
 */
internal fun queueIndexForRow(
    upNext: List<Song>,
    visibleSongs: List<Song>,
    rowIndex: Int
): Int {
    if (rowIndex !in visibleSongs.indices) return -1
    var visibleIndex = 0
    for (queueIndex in upNext.indices) {
        if (visibleIndex >= visibleSongs.size) break
        if (upNext[queueIndex] == visibleSongs[visibleIndex]) {
            if (visibleIndex == rowIndex) return queueIndex
            visibleIndex++
        }
    }
    return -1
}

internal fun queueIndexForOccurrence(
    queue: List<Song>,
    songId: String,
    occurrence: Int
): Int {
    if (occurrence < 0) return -1
    var seen = -1
    for (index in queue.indices) {
        if (queue[index].id == songId) {
            seen++
            if (seen == occurrence) return index
        }
    }
    return -1
}

private data class PendingRemoval(
    val queueIndex: Int,
    val song: Song,
    val occurrence: Int,
    val generation: Int
)
