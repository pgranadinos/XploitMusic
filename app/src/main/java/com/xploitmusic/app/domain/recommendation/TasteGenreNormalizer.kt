package com.xploitmusic.app.domain.recommendation

import java.text.Normalizer
import java.util.Locale

/**
 * Los 12 géneros canónicos del perfil de gusto.
 */
enum class TasteGenre(val label: String) {
    POP("Pop"),
    ROCK("Rock"),
    METAL("Metal"),
    SALSA("Salsa"),
    REGGAE("Reggae"),
    REGGAETON("Reggaetón"),
    BALADA("Balada"),
    ELECTRONICA_TECHNO("Electrónica/Techno"),
    HIP_HOP("Hip-Hop"),
    CLASICA_SOUNDTRACK("Clásica/Soundtrack"),
    LATINO_REGIONAL("Latino/Regional"),
    OTROS("Otros")
}

/**
 * Normaliza etiquetas de género libres a la lista canónica y aplica el
 * multiplicador de las señales de búsqueda.
 */
object TasteGenreNormalizer {

    /** La búsqueda pesa el doble que favoritos, playlists y descargas. */
    const val SEARCH_MULTIPLIER = 2.0

    private val aliases: Map<String, TasteGenre> = buildMap {
        TasteGenre.values().forEach { genre -> put(normalizeKey(genre.label), genre) }
        put("hip hop", TasteGenre.HIP_HOP)
        put("rap", TasteGenre.HIP_HOP)
        put("trap", TasteGenre.HIP_HOP)
        put("reggaeton", TasteGenre.REGGAETON)
        put("regueton", TasteGenre.REGGAETON)
        put("techno", TasteGenre.ELECTRONICA_TECHNO)
        put("electronica", TasteGenre.ELECTRONICA_TECHNO)
        put("soundtrack", TasteGenre.CLASICA_SOUNDTRACK)
        put("clasica", TasteGenre.CLASICA_SOUNDTRACK)
        put("salsa", TasteGenre.SALSA)
    }

    /**
     * Devuelve el género canónico (o null si no hay etiqueta) junto con la
     * etiqueta original, que se conserva siempre como metadato secundario.
     */
    fun normalize(rawTag: String?): Pair<TasteGenre?, String?> {
        if (rawTag == null) return null to null
        if (rawTag.isBlank()) return null to rawTag
        val genre = aliases[normalizeKey(rawTag)] ?: TasteGenre.OTROS
        return genre to rawTag
    }

    /**
     * Peso de la señal aplicado al perfil de géneros: x2 desde búsqueda,
     * x1 desde favoritos, playlists y descargas.
     */
    fun contributionWeight(baseWeight: Double, fromSearch: Boolean): Double =
        if (fromSearch) baseWeight * SEARCH_MULTIPLIER else baseWeight

    private fun normalizeKey(raw: String): String =
        Normalizer.normalize(raw, Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()
}
