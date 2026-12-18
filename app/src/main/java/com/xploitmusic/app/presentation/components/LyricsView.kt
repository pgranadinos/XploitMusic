package com.xploitmusic.app.presentation.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xploitmusic.app.domain.model.LyricLine
import kotlinx.coroutines.launch

@Composable
fun LyricsView(
    lyrics: List<LyricLine>,
    currentPosition: Long,
    onLineClick: (Long) -> Unit,
    modifier: Modifier = Modifier,
    contentColor: Color = MaterialTheme.colorScheme.onBackground
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var autoScrollPaused by remember { mutableStateOf(false) }

    // Find active line index
    val activeIndex = lyrics.indexOfLast { it.startTimeMs <= currentPosition }

    val isDragged by listState.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(isDragged) {
        if (isDragged) autoScrollPaused = true
    }

    suspend fun centerActiveLine() {
        if (activeIndex < 0) return
        listState.animateScrollToItem(activeIndex)
        val layoutInfo = listState.layoutInfo
        val activeItem = layoutInfo.visibleItemsInfo.firstOrNull { it.index == activeIndex }
        if (activeItem != null) {
            val viewportCenter =
                (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2f
            val itemCenter = activeItem.offset + activeItem.size / 2f
            listState.animateScrollBy(itemCenter - viewportCenter)
        }
    }

    // Auto-scroll to active line, centered in the viewport
    LaunchedEffect(activeIndex, autoScrollPaused) {
        if (!autoScrollPaused && activeIndex >= 0) {
            centerActiveLine()
        }
    }

    // Edge fade gradient
    val edgeFade = Modifier
        .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
        .drawWithContent {
            drawContent()
            val fadeHeight = 48.dp.toPx()
            // Top fade
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color.Transparent, Color.Black),
                    startY = 0f,
                    endY = fadeHeight
                ),
                blendMode = BlendMode.DstIn
            )
            // Bottom fade
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color.Black, Color.Transparent),
                    startY = size.height - fadeHeight,
                    endY = size.height
                ),
                blendMode = BlendMode.DstIn
            )
        }

    Box(modifier = modifier.then(edgeFade)) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 48.dp, bottom = 96.dp)
        ) {
            itemsIndexed(lyrics) { index, line ->
                val isActive = index == activeIndex

                val textColor by animateColorAsState(
                    targetValue = if (isActive) {
                        contentColor
                    } else {
                        contentColor.copy(alpha = 0.55f)
                    },
                    label = "textColor"
                )

                val animatedScale by animateFloatAsState(
                    targetValue = if (isActive) 1.1f else 1f,
                    animationSpec = tween(220),
                    label = "lyricScale"
                )

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onLineClick(line.startTimeMs) }
                        .padding(vertical = 8.dp, horizontal = 16.dp)
                ) {
                    Text(
                        text = line.text,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 18.sp,
                            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal
                        ),
                        color = textColor,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .graphicsLayer {
                                scaleX = animatedScale
                                scaleY = animatedScale
                            }
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = autoScrollPaused,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 16.dp),
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut() + slideOutVertically { it / 2 }
        ) {
            FilledTonalButton(
                onClick = {
                    autoScrollPaused = false
                    scope.launch { centerActiveLine() }
                }
            ) {
                Icon(
                    Icons.Default.MyLocation,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text("Volver a la línea actual")
            }
        }
    }
}
