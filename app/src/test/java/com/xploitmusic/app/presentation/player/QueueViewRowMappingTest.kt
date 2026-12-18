package com.xploitmusic.app.presentation.player

import com.google.common.truth.Truth.assertThat
import com.xploitmusic.app.domain.model.Song
import org.junit.Test

class QueueViewRowMappingTest {

    private fun song(id: String, title: String = id) = Song(
        id = id,
        title = title,
        artist = "Artista",
        thumbnailUrl = "",
        durationSeconds = 180
    )

    private fun queueWithDuplicate() = listOf(
        song("a"),
        song("x", "X primera"),
        song("b"),
        song("x", "X segunda")
    )

    @Test
    fun `click en la fila 3 mapea a la posicion 3 de la cola`() {
        val queue = queueWithDuplicate()
        assertThat(queueIndexForRow(queue, queue, 3)).isEqualTo(3)
    }

    @Test
    fun `eliminacion de la fila 3 mapea a la posicion 3 de la cola`() {
        val queue = queueWithDuplicate()
        assertThat(queueIndexForRow(queue, queue, 3)).isEqualTo(3)
    }

    @Test
    fun `movimiento de la segunda ocurrencia mapea a la posicion 3`() {
        val queue = queueWithDuplicate()
        val from = queueIndexForRow(queue, queue, 3)
        val to = queueIndexForRow(queue, queue, 0)
        assertThat(from).isEqualTo(3)
        assertThat(to).isEqualTo(0)
    }

    @Test
    fun `segunda ocurrencia visible tras ocultar la primera mapea a la posicion 3`() {
        val queue = queueWithDuplicate()
        val visible = queue.filterIndexed { index, _ -> index != 1 }
        assertThat(queueIndexForRow(queue, visible, 2)).isEqualTo(3)
    }

    @Test
    fun `la ocurrencia resuelve cada copia de la misma cancion`() {
        val queue = queueWithDuplicate()
        assertThat(queueIndexForOccurrence(queue, "x", 0)).isEqualTo(1)
        assertThat(queueIndexForOccurrence(queue, "x", 1)).isEqualTo(3)
        assertThat(queueIndexForOccurrence(queue, "x", 2)).isEqualTo(-1)
    }
}
