package com.xploitmusic.app.presentation.player

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import com.google.common.truth.Truth.assertThat
import com.xploitmusic.app.domain.model.Song
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QueueViewPendingRemovalTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `T2 si la pendiente pasa a ser actual se cancela el borrado`() {
        val b = song("B")
        val c = song("C")
        var upNext by mutableStateOf(listOf(b, c))
        val removed = mutableListOf<Int>()

        compose.setContent {
            MaterialTheme {
                QueueView(
                    upNext = upNext,
                    onMove = { _, _ -> },
                    onRemove = { removed += it }
                )
            }
        }

        compose.onNodeWithText("B").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        compose.onNodeWithText("Deshacer").assertExists()

        // La cola avanza: B pasa a ser la canción actual y sale de upNext.
        upNext = listOf(c)
        compose.waitForIdle()

        compose.onNodeWithText("Deshacer").assertDoesNotExist()
        compose.onNodeWithText("C").assertExists()
        assertThat(removed).isEmpty()
    }

    private fun song(id: String) = Song(
        id = id,
        title = id,
        artist = "Artista",
        thumbnailUrl = "",
        durationSeconds = 100,
        streamUrl = "https://audio/$id"
    )
}
