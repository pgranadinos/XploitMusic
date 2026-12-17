package com.xploitmusic.app.data.service

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.xploitmusic.app.data.repository.QueueManagerImpl
import com.xploitmusic.app.domain.model.Song
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class QueueJumpSessionRestoreTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun song(id: String) = Song(
        id = id,
        title = "Song $id",
        artist = "Artist",
        thumbnailUrl = "",
        durationSeconds = 180
    )

    @Before
    fun clearSession() {
        context.getSharedPreferences("playback_session", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test
    fun `Q-A3 saving and restoring session after jump keeps upNext D E`() {
        val beforeReload = QueueManagerImpl()
        beforeReload.setQueue(
            listOf(song("A"), song("B"), song("C"), song("D"), song("E")),
            startIndex = 0
        )
        beforeReload.jumpAndReorder(2)

        PlaybackSessionStore(context).save(
            SavedPlaybackSession(
                songs = beforeReload.queue.value,
                index = beforeReload.currentIndex.value,
                positionMs = 42_000L
            )
        )
        val saved = PlaybackSessionStore(context).load()!!
        val afterReload = QueueManagerImpl()
        afterReload.setQueue(saved.songs, saved.index)

        assertThat(afterReload.currentTrack.value?.id).isEqualTo("C")
        assertThat(afterReload.upNext.value.map { it.id }).containsExactly("D", "E").inOrder()
        assertThat(afterReload.queue.value.map { it.id }).containsExactly("C", "D", "E").inOrder()
    }
}
