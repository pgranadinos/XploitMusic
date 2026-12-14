package com.xploitmusic.app.domain.recommendation

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class TasteSignalPolicyTest {

    private val dayMs = 24L * 60L * 60L * 1000L

    @Test
    fun `pesos - cada senal tiene el peso aprobado`() {
        assertThat(TasteSignalPolicy.weightFor(TasteSignalType.SEARCH_CLICK)).isWithin(1e-9).of(1.0)
        assertThat(TasteSignalPolicy.weightFor(TasteSignalType.COMPLETE_PLAY)).isWithin(1e-9).of(2.5)
        assertThat(TasteSignalPolicy.weightFor(TasteSignalType.PLAYLIST_ADD)).isWithin(1e-9).of(4.0)
        assertThat(TasteSignalPolicy.weightFor(TasteSignalType.FAVORITE)).isWithin(1e-9).of(5.0)
        assertThat(TasteSignalPolicy.weightFor(TasteSignalType.DOWNLOAD)).isWithin(1e-9).of(6.0)
        assertThat(TasteSignalPolicy.weightFor(TasteSignalType.EARLY_SKIP)).isWithin(1e-9).of(-2.0)
    }

    @Test
    fun `completa - 80 por ciento sin seek cuenta`() {
        assertThat(
            TasteSignalPolicy.isCompletePlay(playedMs = 80_000L, durationMs = 100_000L, seekDuringPlay = false)
        ).isTrue()
        assertThat(
            TasteSignalPolicy.isCompletePlay(playedMs = 79_000L, durationMs = 100_000L, seekDuringPlay = false)
        ).isFalse()
    }

    @Test
    fun `completa - con seek durante la reproduccion no cuenta`() {
        assertThat(
            TasteSignalPolicy.isCompletePlay(playedMs = 100_000L, durationMs = 100_000L, seekDuringPlay = true)
        ).isFalse()
    }

    @Test
    fun `completa - tema de mas de 4 min llegando a los ultimos 15 s con 30 s tocados cuenta`() {
        assertThat(
            TasteSignalPolicy.isCompletePlay(
                playedMs = 60_000L,
                durationMs = 300_000L,
                seekDuringPlay = false,
                endPositionMs = 290_000L
            )
        ).isTrue()
        assertThat(
            TasteSignalPolicy.isCompletePlay(
                playedMs = 25_000L,
                durationMs = 300_000L,
                seekDuringPlay = false,
                endPositionMs = 290_000L
            )
        ).isFalse()
        assertThat(
            TasteSignalPolicy.isCompletePlay(
                playedMs = 240_000L,
                durationMs = 300_000L,
                seekDuringPlay = false,
                endPositionMs = 240_000L
            )
        ).isTrue() // 240/300 = 80 % exacto: cumple el umbral
        assertThat(
            TasteSignalPolicy.isCompletePlay(
                playedMs = 239_000L,
                durationMs = 300_000L,
                seekDuringPlay = false,
                endPositionMs = 239_000L
            )
        ).isFalse()
    }

    @Test
    fun `bucle - repeticion inmediata sin interaccion no suma completa salvo umbral real`() {
        // Cumple el 80 % real: si cuenta aunque sea repeticion inmediata.
        assertThat(
            TasteSignalPolicy.isCompletePlay(
                playedMs = 240_000L,
                durationMs = 300_000L,
                seekDuringPlay = false,
                immediateRepeat = true
            )
        ).isTrue()
        // Solo cumple el atajo de tema largo: no cuenta en repeticion inmediata.
        assertThat(
            TasteSignalPolicy.isCompletePlay(
                playedMs = 60_000L,
                durationMs = 300_000L,
                seekDuringPlay = false,
                endPositionMs = 290_000L,
                immediateRepeat = true
            )
        ).isFalse()
    }

    @Test
    fun `descarte - saltos tempranos escalan de penalizacion leve a baja afinidad`() {
        val now = 1_000_000_000_000L
        assertThat(TasteSignalPolicy.discardState(emptyList(), now)).isEqualTo(DiscardState.NONE)
        assertThat(
            TasteSignalPolicy.discardState(listOf(now - dayMs), now)
        ).isEqualTo(DiscardState.MILD_PENALTY)
        assertThat(
            TasteSignalPolicy.discardState(listOf(now - dayMs, now - 2 * dayMs), now)
        ).isEqualTo(DiscardState.COOLDOWN)
        assertThat(
            TasteSignalPolicy.discardState(listOf(now - dayMs, now - 2 * dayMs, now - 3 * dayMs), now)
        ).isEqualTo(DiscardState.LOW_AFFINITY)
    }

    @Test
    fun `descarte - saltos fuera de la ventana de 14 dias no cuentan`() {
        val now = 1_000_000_000_000L
        val old = now - 15 * dayMs
        assertThat(
            TasteSignalPolicy.discardState(listOf(old, old - dayMs, old - 2 * dayMs), now)
        ).isEqualTo(DiscardState.NONE)
    }

    @Test
    fun `vuelta al ranking - busqueda, completa, playlist o favorito levantan el descarte`() {
        assertThat(TasteSignalPolicy.clearsDiscard(TasteSignalType.SEARCH_CLICK)).isTrue()
        assertThat(TasteSignalPolicy.clearsDiscard(TasteSignalType.COMPLETE_PLAY)).isTrue()
        assertThat(TasteSignalPolicy.clearsDiscard(TasteSignalType.PLAYLIST_ADD)).isTrue()
        assertThat(TasteSignalPolicy.clearsDiscard(TasteSignalType.FAVORITE)).isTrue()
    }
}
