package com.xploitmusic.app.data.repository

import com.google.common.truth.Truth.assertThat
import com.xploitmusic.app.domain.model.Song
import org.junit.Before
import org.junit.Test

/**
 * Contrato de QueueManager.
 *
 * `jumpAndReorder(index)` descarta por diseño todas las canciones anteriores
 * a la tocada: la tocada pasa a ser la actual y `upNext` queda formado solo por
 * las canciones posteriores.
 */
class QueueManagerContractTest {

    private lateinit var queueManager: QueueManagerImpl

    @Before
    fun setUp() {
        queueManager = QueueManagerImpl()
    }

    private fun song(id: String) = Song(
        id = id,
        title = id,
        artist = "Artist",
        thumbnailUrl = "",
        durationSeconds = 180
    )

    @Test
    fun `secuencia del telefono deja 41 en upNext y empieza en c12`() {
        val songs = (0..52).map { index -> song("c${index.toString().padStart(2, '0')}") }

        queueManager.setQueue(songs, startIndex = 8)
        println(
            "tras setQueue: current=${queueManager.currentTrack.value?.id} " +
                "upNext=${queueManager.upNext.value.size} " +
                "first=${queueManager.upNext.value.firstOrNull()?.id}"
        )

        queueManager.removeFromQueue(9)
        println(
            "tras removeFromQueue(9): current=${queueManager.currentTrack.value?.id} " +
                "upNext=${queueManager.upNext.value.size} " +
                "first=${queueManager.upNext.value.firstOrNull()?.id}"
        )

        queueManager.jumpAndReorder(10)
        println(
            "tras jumpAndReorder(10): current=${queueManager.currentTrack.value?.id} " +
                "upNext=${queueManager.upNext.value.size} " +
                "first=${queueManager.upNext.value.firstOrNull()?.id}"
        )

        val remainingIds = buildSet {
            queueManager.currentTrack.value?.let { add(it.id) }
            addAll(queueManager.upNext.value.map { it.id })
        }
        val lost = songs.filter { it.id !in remainingIds }
        println("perdidas (${lost.size}): ${lost.map { it.id }}")
        println("upNext (${queueManager.upNext.value.size}): ${queueManager.upNext.value.map { it.id }}")

        assertThat(queueManager.upNext.value).hasSize(41)
        assertThat(queueManager.upNext.value.first().id).isEqualTo("c12")
    }
}
