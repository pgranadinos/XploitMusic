package com.xploitmusic.app.domain.recommendation

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class TasteGenreNormalizerTest {

    @Test
    fun `criterio 1 - etiqueta exacta de la lista canonica devuelve ese genero`() {
        val esperados = mapOf(
            "Pop" to TasteGenre.POP,
            "Rock" to TasteGenre.ROCK,
            "Metal" to TasteGenre.METAL,
            "Salsa" to TasteGenre.SALSA,
            "Reggae" to TasteGenre.REGGAE,
            "Reggaetón" to TasteGenre.REGGAETON,
            "Balada" to TasteGenre.BALADA,
            "Electrónica/Techno" to TasteGenre.ELECTRONICA_TECHNO,
            "Hip-Hop" to TasteGenre.HIP_HOP,
            "Clásica/Soundtrack" to TasteGenre.CLASICA_SOUNDTRACK,
            "Latino/Regional" to TasteGenre.LATINO_REGIONAL,
            "Otros" to TasteGenre.OTROS
        )
        esperados.forEach { (etiqueta, genero) ->
            assertThat(TasteGenreNormalizer.normalize(etiqueta).first).isEqualTo(genero)
        }
    }

    @Test
    fun `criterio 2 - alias conocidos van al genero canonico`() {
        assertThat(TasteGenreNormalizer.normalize("hip hop").first).isEqualTo(TasteGenre.HIP_HOP)
        assertThat(TasteGenreNormalizer.normalize("rap").first).isEqualTo(TasteGenre.HIP_HOP)
        assertThat(TasteGenreNormalizer.normalize("trap").first).isEqualTo(TasteGenre.HIP_HOP)
        assertThat(TasteGenreNormalizer.normalize("reggaeton").first).isEqualTo(TasteGenre.REGGAETON)
        assertThat(TasteGenreNormalizer.normalize("reguetón").first).isEqualTo(TasteGenre.REGGAETON)
        assertThat(TasteGenreNormalizer.normalize("techno").first).isEqualTo(TasteGenre.ELECTRONICA_TECHNO)
        assertThat(TasteGenreNormalizer.normalize("electronica").first).isEqualTo(TasteGenre.ELECTRONICA_TECHNO)
        assertThat(TasteGenreNormalizer.normalize("soundtrack").first).isEqualTo(TasteGenre.CLASICA_SOUNDTRACK)
        assertThat(TasteGenreNormalizer.normalize("clasica").first).isEqualTo(TasteGenre.CLASICA_SOUNDTRACK)
        assertThat(TasteGenreNormalizer.normalize("salsa").first).isEqualTo(TasteGenre.SALSA)
    }

    @Test
    fun `criterio 3 - etiqueta desconocida va a Otros`() {
        assertThat(TasteGenreNormalizer.normalize("polka peruana").first).isEqualTo(TasteGenre.OTROS)
        assertThat(TasteGenreNormalizer.normalize("vaporwave").first).isEqualTo(TasteGenre.OTROS)
    }

    @Test
    fun `criterio 4 - la etiqueta original se conserva siempre`() {
        assertThat(TasteGenreNormalizer.normalize("Hip-Hop")).isEqualTo(TasteGenre.HIP_HOP to "Hip-Hop")
        assertThat(TasteGenreNormalizer.normalize("Reguetón")).isEqualTo(TasteGenre.REGGAETON to "Reguetón")
        assertThat(TasteGenreNormalizer.normalize("Música rara")).isEqualTo(TasteGenre.OTROS to "Música rara")
        assertThat(TasteGenreNormalizer.normalize("salsa")).isEqualTo(TasteGenre.SALSA to "salsa")
    }

    @Test
    fun `criterio 5 - mayusculas acentos espacios y guiones no cambian el resultado`() {
        val variantes = listOf("Hip-Hop", "hip hop", "HIP HOP", "hip-hop", "  Hip  Hop  ")
        variantes.forEach { etiqueta ->
            assertThat(TasteGenreNormalizer.normalize(etiqueta).first).isEqualTo(TasteGenre.HIP_HOP)
        }
        assertThat(TasteGenreNormalizer.normalize("ELECTRÓNICA").first)
            .isEqualTo(TasteGenreNormalizer.normalize("electronica").first)
        assertThat(TasteGenreNormalizer.normalize(" Reggaetón ").first).isEqualTo(TasteGenre.REGGAETON)
        assertThat(TasteGenreNormalizer.normalize("CLASICA / SOUNDTRACK").first)
            .isEqualTo(TasteGenre.CLASICA_SOUNDTRACK)
    }

    @Test
    fun `criterio 6 - sin etiqueta el genero es nulo`() {
        assertThat(TasteGenreNormalizer.normalize(null)).isEqualTo(null to null)
        assertThat(TasteGenreNormalizer.normalize("").first).isNull()
        assertThat(TasteGenreNormalizer.normalize("   ").first).isNull()
    }

    @Test
    fun `criterio 7 - busqueda duplica el peso y el resto no`() {
        assertThat(TasteGenreNormalizer.contributionWeight(baseWeight = 2.5, fromSearch = true))
            .isWithin(1e-9).of(5.0)
        assertThat(TasteGenreNormalizer.contributionWeight(baseWeight = 2.5, fromSearch = false))
            .isWithin(1e-9).of(2.5)
        assertThat(TasteGenreNormalizer.contributionWeight(baseWeight = 1.0, fromSearch = true))
            .isWithin(1e-9).of(2.0)
        assertThat(TasteGenreNormalizer.contributionWeight(baseWeight = 6.0, fromSearch = false))
            .isWithin(1e-9).of(6.0)
    }
}
