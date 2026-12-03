package com.xploitmusic.app.data.provider

import com.google.common.truth.Truth.assertThat
import com.xploitmusic.app.domain.model.Song
import org.junit.Test

class SearchRelevanceTest {

    private fun song(id: String, title: String, artist: String) =
        Song(id = id, title = title, artist = artist, thumbnailUrl = "", durationSeconds = 180L)

    @Test
    fun `rejects a word that only looks similar`() {
        val results = listOf(song("angel", "Angel", "Romeo Santos"))

        assertThat(SearchRelevance.matches("Arcangel La Maravilla", results)).isFalse()
    }

    @Test
    fun `does not confuse angel with arcangel`() {
        val results = listOf(song("arcangel", "Arcangel - La Maravilla", "Arcangel"))

        assertThat(SearchRelevance.matches("Angel", results)).isFalse()
    }

    @Test
    fun `accepts an accented artist`() {
        val results = listOf(song("id", "La Maravilla", "Arcángel"))

        assertThat(SearchRelevance.matches("arcangel", results)).isTrue()
    }

    @Test
    fun `accepts when title and artist together cover the query`() {
        val results = listOf(song("id", "The Bitter End", "Placebo"))

        assertThat(SearchRelevance.matches("placebo bitter end", results)).isTrue()
    }

    @Test
    fun `accepts partial words while typing`() {
        val results = listOf(song("id", "Placebo - The Bitter End (Official Video)", "Placebo"))

        assertThat(SearchRelevance.matches("place", results)).isTrue()
    }

    @Test
    fun `accepts a user upload title`() {
        val results = listOf(
            song("ugc", "Arcangel - La Maravilla (Video Oficial)", "Arcangel")
        )

        assertThat(SearchRelevance.matches("arcangel la maravilla", results)).isTrue()
    }

    @Test
    fun `rejects results that only match the artist when the song title word is missing`() {
        // Caso real: "Arcangel Kastro el leon" devolvía "La Amenaza Lirical"
        // (Arcángel, Kastro y Randy), que no es "El León".
        val results = listOf(
            song("amenaza", "La Amenaza Lirical", "Arcángel, Kastro y Randy"),
            song("quien", "Quién Contra Mí", "Arcángel")
        )

        assertThat(SearchRelevance.matches("Arcangel Kastro el leon", results)).isFalse()
    }

    @Test
    fun `accepts the upload that carries every word of the query`() {
        val results = listOf(
            song("ugc", "10.Arcangel Ft  Kastro - El León", "Musica de Álbum")
        )

        assertThat(SearchRelevance.matches("Arcangel feat Kastro el leon", results)).isTrue()
    }

    @Test
    fun `ignores filler words when comparing`() {
        val results = listOf(song("id", "El León", "Arcángel"))

        assertThat(SearchRelevance.matches("arcangel video oficial el leon", results)).isTrue()
    }

    @Test
    fun `rejects a result missing one word of a two word title`() {
        val results = listOf(song("id", "El León", "Arcángel"))

        assertThat(SearchRelevance.matches("arcangel leon kastro", results)).isFalse()
    }

    @Test
    fun `rank puts the song that covers the whole query first`() {
        val other = song("amenaza", "La Amenaza Lirical", "Arcángel, Kastro y Randy")
        val target = song("leon", "10.Arcangel Ft Kastro - El León", "Musica de Álbum")
        val another = song("mueres", "13. arcangel ft. kastro - te mueres", "Vídeo")

        val ranked = SearchRelevance.rank("arcangel kastro el leon", listOf(other, another, target))

        assertThat(ranked.map { it.id }).containsExactly("leon", "amenaza", "mueres").inOrder()
    }

    @Test
    fun `rank keeps the original order when nothing covers the query`() {
        val first = song("a", "Canción A", "Artista")
        val second = song("b", "Canción B", "Artista")

        val ranked = SearchRelevance.rank("arcangel kastro el leon", listOf(first, second))

        assertThat(ranked.map { it.id }).containsExactly("a", "b").inOrder()
    }

    @Test
    fun `accepts any result when the query has no significant tokens`() {
        val results = listOf(song("id", "Otra canción", "Otro artista"))

        assertThat(SearchRelevance.matches("de la", results)).isTrue()
    }

    @Test
    fun `empty results never match`() {
        assertThat(SearchRelevance.matches("arcangel", emptyList())).isFalse()
    }

    @Test
    fun `tokenization strips accents and ignores short words`() {
        assertThat(SearchRelevance.tokens("Arcángel de La Maravilla"))
            .containsExactly("arcangel", "maravilla")
    }
}
