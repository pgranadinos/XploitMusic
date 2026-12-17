package com.xploitmusic.app.data.provider

import com.xploitmusic.app.domain.model.Song
import java.text.Normalizer
import java.util.Locale

/**
 * Decide si una lista de resultados responde de verdad a lo que se buscó.
 *
 * YouTube Music con el filtro de canciones devuelve resultados "parecidos"
 * aunque no coincidan: buscar "Arcangel Kastro el leon" devolvía temas de
 * Arcángel y Kastro, pero no "El León"; y buscar "Arcangel La Maravilla"
 * devolvía "Angel" de Romeo Santos. Sin esta comprobación el gateway daba por
 * buena esa respuesta y nunca probaba la búsqueda general ni Piped, que sí
 * encuentran el tema.
 *
 * La regla: **todas** las palabras significativas de la consulta (>= 3 letras,
 * sin relleno como "feat" o "video oficial") deben aparecer en el título o el
 * artista del mismo resultado, admitiendo prefijos ("place" → "placebo").
 * Comparar una sola palabra bastaba para aceptar discos del artista correcto
 * con la canción equivocada. Si la consulta no tiene palabras útiles se acepta
 * cualquier resultado.
 */
object SearchRelevance {

    private const val MIN_TOKEN_LENGTH = 3

    /** Palabras que el usuario escribe pero que no identifican la canción. */
    private val FILLER_WORDS = setOf(
        "feat", "ft", "the", "and", "con", "los", "las", "del",
        "por", "para", "video", "official", "oficial", "audio",
        "lyric", "lyrics", "letra", "hd", "hq", "mtv",
    )

    private val DIACRITICS = Regex("\\p{M}+")
    private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")
    private val WHITESPACE = Regex("\\s+")

    fun matches(query: String, songs: List<Song>): Boolean {
        if (songs.isEmpty()) return false
        val expected = tokens(query)
        if (expected.isEmpty()) return true
        return songs.any { song ->
            val actual = tokens(song.title) + tokens(song.artist)
            expected.all { token -> actual.any { actualToken -> tokenMatches(token, actualToken) } }
        }
    }

    /**
     * Deja primero las canciones que cubren toda la consulta y conserva el
     * orden original del resto. En la búsqueda general la canción buscada suele
     * venir detrás de resultados del artista, así que sin esto el usuario tiene
     * que bajar la lista para encontrarla.
     */
    fun rank(query: String, songs: List<Song>): List<Song> =
        songs.sortedByDescending { song -> matches(query, listOf(song)) }

    /** Igualdad o prefijo en cualquier dirección ("place" ↔ "placebo", "angel" ≠ "arcangel"). */
    private fun tokenMatches(queryToken: String, resultToken: String): Boolean =
        queryToken == resultToken ||
            resultToken.startsWith(queryToken) ||
            queryToken.startsWith(resultToken)

    /** Tokens normalizados (sin tildes, minúsculas) de longitud significativa. */
    internal fun tokens(text: String): Set<String> =
        normalize(text)
            .split(NON_WORD)
            .asSequence()
            .filter { it.length >= MIN_TOKEN_LENGTH && it !in FILLER_WORDS }
            .toSet()

    private fun normalize(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFD)
            .replace(DIACRITICS, "")
            .lowercase(Locale.ROOT)
            .replace(WHITESPACE, " ")
            .trim()
}
