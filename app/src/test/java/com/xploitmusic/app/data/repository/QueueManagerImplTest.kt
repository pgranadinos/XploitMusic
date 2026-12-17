package com.xploitmusic.app.data.repository

import com.xploitmusic.app.domain.model.RepeatMode
import com.xploitmusic.app.domain.model.Song
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Test

class QueueManagerImplTest {

    private lateinit var queueManager: QueueManagerImpl

    private fun song(id: String, title: String = "Song $id", artist: String = "Artist") =
        Song(id = id, title = title, artist = artist, thumbnailUrl = "", durationSeconds = 180)

    @Before
    fun setUp() {
        queueManager = QueueManagerImpl()
    }

    // ═══════════════════════════════════════════════════════════════════
    // setQueue
    // ═══════════════════════════════════════════════════════════════════

    @Test
    fun `setQueue initializes queue, currentTrack, currentIndex and upNext`() {
        val songs = listOf(song("1"), song("2"), song("3"))
        queueManager.setQueue(songs, startIndex = 1)

        assertThat(queueManager.queue.value).hasSize(3)
        assertThat(queueManager.currentIndex.value).isEqualTo(1)
        assertThat(queueManager.currentTrack.value).isEqualTo(song("2"))
        assertThat(queueManager.upNext.value).containsExactly(song("3"))
    }

    @Test
    fun `setQueue with empty list results in empty state`() {
        queueManager.setQueue(emptyList())

        assertThat(queueManager.queue.value).isEmpty()
        assertThat(queueManager.currentIndex.value).isEqualTo(-1)
        assertThat(queueManager.currentTrack.value).isNull()
        assertThat(queueManager.upNext.value).isEmpty()
    }

    @Test
    fun `setQueue coerces out-of-bounds startIndex`() {
        val songs = listOf(song("1"), song("2"))
        queueManager.setQueue(songs, startIndex = 99)

        assertThat(queueManager.currentIndex.value).isEqualTo(1) // coerced to last index
        assertThat(queueManager.currentTrack.value?.id).isEqualTo("2")
    }

    @Test
    fun `setQueue with shuffle keeps starting song at position 0`() {
        val songs = listOf(song("1"), song("2"), song("3"), song("4"), song("5"))
        // Enable shuffle first
        queueManager.setQueue(songs, startIndex = 0)
        queueManager.toggleShuffle() // ON

        // Now set a new queue with shuffle enabled
        val newSongs = listOf(song("A"), song("B"), song("C"), song("D"))
        queueManager.setQueue(newSongs, startIndex = 2)

        // Starting song should be first
        assertThat(queueManager.queue.value.first().id).isEqualTo("C")
        assertThat(queueManager.currentIndex.value).isEqualTo(0)
        assertThat(queueManager.currentTrack.value?.id).isEqualTo("C")
        // All songs present (just reordered)
        assertThat(queueManager.queue.value.map { it.id }).containsExactly("A", "B", "C", "D")
    }

    // ═══════════════════════════════════════════════════════════════════
    // addToUpNext / addToEndOfQueue
    // ═══════════════════════════════════════════════════════════════════

    @Test
    fun `addToUpNext inserts after current track`() {
        queueManager.setQueue(listOf(song("1"), song("2"), song("3")), startIndex = 0)
        queueManager.addToUpNext(song("X"))

        assertThat(queueManager.queue.value.map { it.id })
            .containsExactly("1", "X", "2", "3").inOrder()
    }

    @Test
    fun `addToEndOfQueue appends to the end`() {
        queueManager.setQueue(listOf(song("1"), song("2")), startIndex = 0)
        queueManager.addToEndOfQueue(song("Z"))

        assertThat(queueManager.queue.value.map { it.id })
            .containsExactly("1", "2", "Z").inOrder()
    }

    // ═══════════════════════════════════════════════════════════════════
    // removeFromQueue
    // ═══════════════════════════════════════════════════════════════════

    @Test
    fun `removeFromQueue before current adjusts index down`() {
        queueManager.setQueue(listOf(song("1"), song("2"), song("3")), startIndex = 2)
        assertThat(queueManager.currentIndex.value).isEqualTo(2)

        queueManager.removeFromQueue(0) // remove "1"

        assertThat(queueManager.currentIndex.value).isEqualTo(1)
        assertThat(queueManager.currentTrack.value?.id).isEqualTo("3")
    }

    @Test
    fun `removeFromQueue after current does not change index`() {
        queueManager.setQueue(listOf(song("1"), song("2"), song("3")), startIndex = 0)
        queueManager.removeFromQueue(2) // remove "3"

        assertThat(queueManager.currentIndex.value).isEqualTo(0)
        assertThat(queueManager.currentTrack.value?.id).isEqualTo("1")
        assertThat(queueManager.upNext.value).containsExactly(song("2"))
    }

    @Test
    fun `removing current last track selects previous track`() {
        queueManager.setQueue(listOf(song("1"), song("2")), startIndex = 1)

        queueManager.removeFromQueue(1)

        assertThat(queueManager.currentIndex.value).isEqualTo(0)
        assertThat(queueManager.currentTrack.value?.id).isEqualTo("1")
    }

    @Test
    fun `removeFromQueue with invalid index does nothing`() {
        queueManager.setQueue(listOf(song("1")), startIndex = 0)
        queueManager.removeFromQueue(-1)
        queueManager.removeFromQueue(5)

        assertThat(queueManager.queue.value).hasSize(1)
    }

    // ═══════════════════════════════════════════════════════════════════
    // moveInQueue
    // ═══════════════════════════════════════════════════════════════════

    @Test
    fun `moveInQueue reorders and updates currentIndex when current is moved`() {
        queueManager.setQueue(listOf(song("1"), song("2"), song("3")), startIndex = 0)
        queueManager.moveInQueue(0, 2) // move current to end

        assertThat(queueManager.queue.value.map { it.id })
            .containsExactly("2", "3", "1").inOrder()
        assertThat(queueManager.currentIndex.value).isEqualTo(2)
        assertThat(queueManager.currentTrack.value?.id).isEqualTo("1")
    }

    @Test
    fun `moveInQueue with invalid indices does nothing`() {
        queueManager.setQueue(listOf(song("1"), song("2")), startIndex = 0)
        queueManager.moveInQueue(-1, 0)
        queueManager.moveInQueue(0, 5)

        assertThat(queueManager.queue.value.map { it.id })
            .containsExactly("1", "2").inOrder()
    }

    // ═══════════════════════════════════════════════════════════════════
    // clearUpcoming
    // ═══════════════════════════════════════════════════════════════════

    @Test
    fun `clearUpcoming keeps current and removes the rest`() {
        queueManager.setQueue(listOf(song("1"), song("2"), song("3")), startIndex = 0)
        queueManager.clearUpcoming()

        assertThat(queueManager.queue.value).containsExactly(song("1"))
        assertThat(queueManager.upNext.value).isEmpty()
        assertThat(queueManager.currentTrack.value?.id).isEqualTo("1")
    }

    // ═══════════════════════════════════════════════════════════════════
    // skipToNext
    // ═══════════════════════════════════════════════════════════════════

    @Test
    fun `skipToNext advances and returns next song`() {
        queueManager.setQueue(listOf(song("1"), song("2"), song("3")), startIndex = 0)

        val next = queueManager.skipToNext()

        assertThat(next?.id).isEqualTo("2")
        assertThat(queueManager.currentIndex.value).isEqualTo(1)
    }

    @Test
    fun `skipToNext at end with repeat OFF returns null`() {
        queueManager.setQueue(listOf(song("1"), song("2")), startIndex = 1)
        queueManager.setRepeatMode(RepeatMode.OFF)

        val next = queueManager.skipToNext()

        assertThat(next).isNull()
    }

    @Test
    fun `skipToNext at end with repeat ALL wraps to index 0`() {
        queueManager.setQueue(listOf(song("1"), song("2")), startIndex = 1)
        queueManager.setRepeatMode(RepeatMode.ALL)

        val next = queueManager.skipToNext()

        assertThat(next?.id).isEqualTo("1")
        assertThat(queueManager.currentIndex.value).isEqualTo(0)
    }

    // ═══════════════════════════════════════════════════════════════════
    // skipToPrevious
    // ═══════════════════════════════════════════════════════════════════

    @Test
    fun `skipToPrevious goes back one`() {
        queueManager.setQueue(listOf(song("1"), song("2"), song("3")), startIndex = 2)

        val prev = queueManager.skipToPrevious()

        assertThat(prev?.id).isEqualTo("2")
        assertThat(queueManager.currentIndex.value).isEqualTo(1)
    }

    @Test
    fun `skipToPrevious at start with repeat OFF returns null`() {
        queueManager.setQueue(listOf(song("1"), song("2")), startIndex = 0)
        queueManager.setRepeatMode(RepeatMode.OFF)

        val prev = queueManager.skipToPrevious()

        assertThat(prev).isNull()
    }

    @Test
    fun `skipToPrevious at start with repeat ALL wraps to last`() {
        queueManager.setQueue(listOf(song("1"), song("2"), song("3")), startIndex = 0)
        queueManager.setRepeatMode(RepeatMode.ALL)

        val prev = queueManager.skipToPrevious()

        assertThat(prev?.id).isEqualTo("3")
        assertThat(queueManager.currentIndex.value).isEqualTo(2)
    }

    // ═══════════════════════════════════════════════════════════════════
    // skipToIndex
    // ═══════════════════════════════════════════════════════════════════

    @Test
    fun `skipToIndex jumps to correct position`() {
        queueManager.setQueue(listOf(song("1"), song("2"), song("3")), startIndex = 0)

        val result = queueManager.skipToIndex(2)

        assertThat(result?.id).isEqualTo("3")
        assertThat(queueManager.currentIndex.value).isEqualTo(2)
    }

    @Test
    fun `skipToIndex with invalid index returns null`() {
        queueManager.setQueue(listOf(song("1")), startIndex = 0)

        assertThat(queueManager.skipToIndex(-1)).isNull()
        assertThat(queueManager.skipToIndex(5)).isNull()
    }

    @Test
    fun `jumpAndReorder starts the queue at tapped song and drops earlier songs`() {
        val songs = listOf(song("1"), song("2"), song("3"), song("4"))
        queueManager.setQueue(songs, startIndex = 0)

        val result = queueManager.jumpAndReorder(2)

        assertThat(result?.id).isEqualTo("3")
        assertThat(queueManager.currentIndex.value).isEqualTo(0)
        assertThat(queueManager.queue.value.map { it.id }).isEqualTo(listOf("3", "4"))
        assertThat(queueManager.upNext.value.map { it.id }).isEqualTo(listOf("4"))
    }

    // ═══════════════════════════════════════════════════════════════════
    // toggleShuffle
    // ═══════════════════════════════════════════════════════════════════

    @Test
    fun `toggleShuffle ON shuffles upcoming songs`() {
        val songs = listOf(song("1"), song("2"), song("3"), song("4"), song("5"))
        queueManager.setQueue(songs, startIndex = 0)

        queueManager.toggleShuffle()

        assertThat(queueManager.isShuffleEnabled.value).isTrue()
        // Current song should still be "1" at index 0
        assertThat(queueManager.currentTrack.value?.id).isEqualTo("1")
        assertThat(queueManager.currentIndex.value).isEqualTo(0)
        // All songs should still be present
        assertThat(queueManager.queue.value.map { it.id }).containsExactly("1", "2", "3", "4", "5")
        // First song stays the same (before = q.take(ci + 1))
        assertThat(queueManager.queue.value.first().id).isEqualTo("1")
    }

    @Test
    fun `toggleShuffle OFF restores original order`() {
        val songs = listOf(song("1"), song("2"), song("3"), song("4"), song("5"))
        queueManager.setQueue(songs, startIndex = 0)

        queueManager.toggleShuffle()  // ON
        queueManager.toggleShuffle()  // OFF

        assertThat(queueManager.isShuffleEnabled.value).isFalse()
        assertThat(queueManager.queue.value.map { it.id })
            .containsExactly("1", "2", "3", "4", "5").inOrder()
    }

    @Test
    fun `queue edits survive shuffle round trip`() {
        queueManager.setQueue(listOf(song("1"), song("2"), song("3")), startIndex = 0)
        queueManager.addToEndOfQueue(song("4"))
        queueManager.removeFromQueue(1)

        queueManager.toggleShuffle()
        queueManager.toggleShuffle()

        assertThat(queueManager.queue.value.map { it.id })
            .containsExactly("1", "3", "4").inOrder()
    }

    @Test
    fun `edits made while shuffled survive unshuffle`() {
        queueManager.setQueue(listOf(song("1"), song("2"), song("3")), startIndex = 0)
        queueManager.toggleShuffle()
        queueManager.addToEndOfQueue(song("4"))
        val indexOfThree = queueManager.queue.value.indexOfFirst { it.id == "3" }
        queueManager.removeFromQueue(indexOfThree)

        queueManager.toggleShuffle()

        assertThat(queueManager.queue.value.map { it.id })
            .containsExactly("1", "2", "4").inOrder()
    }

    // ═══════════════════════════════════════════════════════════════════
    // appendAutoplayTracks
    // ═══════════════════════════════════════════════════════════════════

    @Test
    fun `appendAutoplayTracks deduplicates against playedIds and existing queue`() {
        queueManager.setQueue(listOf(song("1"), song("2")), startIndex = 0)
        queueManager.markAsPlayed("3")

        queueManager.appendAutoplayTracks(listOf(song("1"), song("2"), song("3"), song("4"), song("5")))

        // "1" and "2" in queue, "3" in played, so only "4" and "5" are added
        val ids = queueManager.queue.value.map { it.id }
        assertThat(ids).containsExactly("1", "2", "4", "5").inOrder()
    }

    @Test
    fun `appendAutoplayTracks with all duplicates does nothing`() {
        queueManager.setQueue(listOf(song("1")), startIndex = 0)

        queueManager.appendAutoplayTracks(listOf(song("1")))

        assertThat(queueManager.queue.value).hasSize(1)
    }

    @Test
    fun `appendAutoplayTracks deduplicates repeated ids in same batch`() {
        queueManager.setQueue(listOf(song("1")), startIndex = 0)

        queueManager.appendAutoplayTracks(listOf(song("2"), song("2"), song("3")))

        assertThat(queueManager.queue.value.map { it.id })
            .containsExactly("1", "2", "3").inOrder()
    }

    @Test
    fun `appendAutoplayTracks caps upcoming queue`() {
        queueManager.setQueue(listOf(song("current")), startIndex = 0)

        queueManager.appendAutoplayTracks((1..75).map { song("auto-$it") }, limit = 50)

        assertThat(queueManager.upNext.value)
            .hasSize(QueueManagerImpl.MAX_UPCOMING_TRACKS)
    }

    // ═══════════════════════════════════════════════════════════════════
    // hasNext / peekNext
    // ═══════════════════════════════════════════════════════════════════

    @Test
    fun `hasNext returns true when songs remain`() {
        queueManager.setQueue(listOf(song("1"), song("2")), startIndex = 0)

        assertThat(queueManager.hasNext()).isTrue()
    }

    @Test
    fun `hasNext returns false at end with repeat OFF`() {
        queueManager.setQueue(listOf(song("1")), startIndex = 0)
        queueManager.setRepeatMode(RepeatMode.OFF)

        assertThat(queueManager.hasNext()).isFalse()
    }

    @Test
    fun `hasNext returns true at end with repeat ALL`() {
        queueManager.setQueue(listOf(song("1")), startIndex = 0)
        queueManager.setRepeatMode(RepeatMode.ALL)

        assertThat(queueManager.hasNext()).isTrue()
    }

    @Test
    fun `peekNext returns next song without advancing`() {
        queueManager.setQueue(listOf(song("1"), song("2"), song("3")), startIndex = 0)

        val peeked = queueManager.peekNext()

        assertThat(peeked?.id).isEqualTo("2")
        assertThat(queueManager.currentIndex.value).isEqualTo(0) // didn't advance
    }

    @Test
    fun `peekNext at end with repeat ALL returns first song`() {
        queueManager.setQueue(listOf(song("1"), song("2")), startIndex = 1)
        queueManager.setRepeatMode(RepeatMode.ALL)

        assertThat(queueManager.peekNext()?.id).isEqualTo("1")
    }

    // ═══════════════════════════════════════════════════════════════════
    // markAsPlayed
    // ═══════════════════════════════════════════════════════════════════

    @Test
    fun `markAsPlayed registers song ID`() {
        queueManager.markAsPlayed("abc")

        assertThat(queueManager.playedIds).contains("abc")
    }

    @Test
    fun `setQueue auto-marks current track as played`() {
        queueManager.setQueue(listOf(song("1")), startIndex = 0)

        assertThat(queueManager.playedIds).contains("1")
    }

    @Test
    fun `resetPlayedHistory clears previous session ids`() {
        queueManager.markAsPlayed("old")

        queueManager.resetPlayedHistory()

        assertThat(queueManager.playedIds).isEmpty()
    }

    @Test
    fun `toggleAutoplay changes lifecycle independent setting`() {
        assertThat(queueManager.isAutoplayEnabled.value).isTrue()

        queueManager.toggleAutoplay()

        assertThat(queueManager.isAutoplayEnabled.value).isFalse()
    }

    @Test
    fun `a) tryBeginAutoplayReload returns true first time and false second time`() {
        assertThat(queueManager.tryBeginAutoplayReload()).isTrue()
        assertThat(queueManager.tryBeginAutoplayReload()).isFalse()
    }

    @Test
    fun `b) after endAutoplayReload tryBeginAutoplayReload returns true again`() {
        assertThat(queueManager.tryBeginAutoplayReload()).isTrue()
        queueManager.endAutoplayReload()
        assertThat(queueManager.tryBeginAutoplayReload()).isTrue()
    }

    @Test
    fun `toggleAutoplay delegates to injected AutoplaySettings`() {
        val fakeSettings = com.xploitmusic.app.data.local.InMemoryAutoplaySettings(initialValue = true)
        val qm = QueueManagerImpl(autoplaySettings = fakeSettings)

        assertThat(qm.isAutoplayEnabled.value).isTrue()
        qm.toggleAutoplay()
        assertThat(qm.isAutoplayEnabled.value).isFalse()
        assertThat(fakeSettings.enabled.value).isFalse()
    }

    @Test
    fun `appendAutoplayTracks registers ids in recommendedIds`() {
        queueManager.setQueue(listOf(song("curr")), startIndex = 0)
        queueManager.appendAutoplayTracks(listOf(song("rec1"), song("rec2")), limit = 10)
        assertThat(queueManager.recommendedIds.value).containsExactly("rec1", "rec2")
    }

    @Test
    fun `setQueue clears recommendedIds`() {
        queueManager.setQueue(listOf(song("curr")), startIndex = 0)
        queueManager.appendAutoplayTracks(listOf(song("rec1")), limit = 10)
        assertThat(queueManager.recommendedIds.value).contains("rec1")

        queueManager.setQueue(listOf(song("new1")), startIndex = 0)
        assertThat(queueManager.recommendedIds.value).isEmpty()
    }

    @Test
    fun `removeFromQueue removes recommended id`() {
        queueManager.setQueue(listOf(song("curr")), startIndex = 0)
        queueManager.appendAutoplayTracks(listOf(song("rec1"), song("rec2")), limit = 10)

        val rec1Index = queueManager.queue.value.indexOfFirst { it.id == "rec1" }
        queueManager.removeFromQueue(rec1Index)

        assertThat(queueManager.recommendedIds.value).containsExactly("rec2")
    }

    @Test
    fun `addToEndOfQueue removes id from recommendedIds`() {
        queueManager.setQueue(listOf(song("curr")), startIndex = 0)
        queueManager.appendAutoplayTracks(listOf(song("rec1")), limit = 10)

        queueManager.addToEndOfQueue(song("rec1"))

        assertThat(queueManager.recommendedIds.value).doesNotContain("rec1")
    }

    @Test
    fun `clearUpcoming retains only current track id in recommendedIds if present`() {
        queueManager.setQueue(listOf(song("curr")), startIndex = 0)
        queueManager.appendAutoplayTracks(listOf(song("rec1"), song("rec2")), limit = 10)

        queueManager.skipToNext()
        assertThat(queueManager.currentTrack.value?.id).isEqualTo("rec1")

        queueManager.clearUpcoming()

        assertThat(queueManager.recommendedIds.value).containsExactly("rec1")
    }

    // Q-A1 .. Q-A6: jump removes the previous songs from the queue

    @Test
    fun `Q-A1 jumping to index 2 plays C and upNext is only D E`() {
        queueManager.setQueue(
            listOf(song("A"), song("B"), song("C"), song("D"), song("E")),
            startIndex = 0
        )

        val result = queueManager.jumpAndReorder(2)

        assertThat(result?.id).isEqualTo("C")
        assertThat(queueManager.currentTrack.value?.id).isEqualTo("C")
        assertThat(queueManager.currentIndex.value).isEqualTo(0)
        assertThat(queueManager.upNext.value.map { it.id }).containsExactly("D", "E").inOrder()
        assertThat(queueManager.queue.value.map { it.id }).containsExactly("C", "D", "E").inOrder()
    }

    @Test
    fun `Q-A2 natural end of C plays D and A B never reappear`() {
        queueManager.setQueue(
            listOf(song("A"), song("B"), song("C"), song("D"), song("E")),
            startIndex = 0
        )
        queueManager.jumpAndReorder(2)

        val next = queueManager.skipToNext()

        assertThat(next?.id).isEqualTo("D")
        assertThat(queueManager.currentTrack.value?.id).isEqualTo("D")
        assertThat(queueManager.upNext.value.map { it.id }).containsExactly("E").inOrder()
        assertThat(queueManager.queue.value.map { it.id }).containsExactly("C", "D", "E").inOrder()
    }

    @Test
    fun `Q-A4 jumping to index 0 leaves the queue unchanged`() {
        val songs = listOf(song("A"), song("B"), song("C"), song("D"), song("E"))
        queueManager.setQueue(songs, startIndex = 0)

        val result = queueManager.jumpAndReorder(0)

        assertThat(result?.id).isEqualTo("A")
        assertThat(queueManager.currentIndex.value).isEqualTo(0)
        assertThat(queueManager.queue.value.map { it.id })
            .containsExactly("A", "B", "C", "D", "E").inOrder()
        assertThat(queueManager.upNext.value.map { it.id })
            .containsExactly("B", "C", "D", "E").inOrder()
    }

    @Test
    fun `Q-A5 songs that left the queue stay in played history`() {
        queueManager.setQueue(
            listOf(song("A"), song("B"), song("C"), song("D"), song("E")),
            startIndex = 0
        )

        queueManager.jumpAndReorder(2)
        queueManager.skipToNext()

        assertThat(queueManager.playedIds).contains("A")
        assertThat(queueManager.playedIds).contains("B")
        assertThat(queueManager.playedIds).contains("C")
    }

    @Test
    fun `Q-A6 autoplay replenishment does not re-add songs played in the session`() {
        queueManager.setQueue(
            listOf(song("A"), song("B"), song("C"), song("D"), song("E")),
            startIndex = 0
        )
        queueManager.jumpAndReorder(2)

        val added = queueManager.appendAutoplayTracks(
            listOf(song("A"), song("B"), song("C"), song("D"), song("E"), song("F"), song("G")),
            limit = 10
        )

        assertThat(added).isEqualTo(2)
        assertThat(queueManager.queue.value.map { it.id })
            .containsExactly("C", "D", "E", "F", "G").inOrder()
        assertThat(queueManager.upNext.value.map { it.id })
            .containsExactly("D", "E", "F", "G").inOrder()
    }
}
