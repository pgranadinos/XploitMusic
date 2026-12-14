package com.xploitmusic.app.domain.recommendation

/**
 * Tipos de señal de gusto que alimentan el perfil.
 *
 * Las señales positivas suman siempre, sin depender del estado de reproducción
 * (búsqueda, playlist, favorito y descarga también cuentan sin red).
 */
enum class TasteSignalType {
    SEARCH_CLICK,
    COMPLETE_PLAY,
    PLAYLIST_ADD,
    FAVORITE,
    DOWNLOAD,
    EARLY_SKIP
}

/**
 * Estado de descarte por saltos tempranos acumulados en la ventana de 14 días.
 */
enum class DiscardState {
    NONE,
    MILD_PENALTY,
    COOLDOWN,
    LOW_AFFINITY
}

/**
 * Política pura del perfil de gusto. No conoce Android, Room ni el reproductor.
 */
object TasteSignalPolicy {

    /** Umbral de reproducción real para considerar una escucha completa. */
    const val COMPLETE_RATIO = 0.80

    /** A partir de este tiempo se aplica la regla de cola para temas largos. */
    const val LONG_TRACK_MIN_MS = 4L * 60L * 1000L

    /** Ventana final que hay que alcanzar en un tema largo. */
    const val TAIL_WINDOW_MS = 15_000L

    /** Tiempo mínimo realmente escuchado para que cuente la regla de cola. */
    const val TAIL_MIN_PLAYED_MS = 30_000L

    /** Ventana de acumulación de saltos tempranos. */
    const val DISCARD_WINDOW_MS = 14L * 24L * 60L * 60L * 1000L

    fun weightFor(type: TasteSignalType): Double = when (type) {
        TasteSignalType.SEARCH_CLICK -> 1.0
        TasteSignalType.COMPLETE_PLAY -> 2.5
        TasteSignalType.PLAYLIST_ADD -> 4.0
        TasteSignalType.FAVORITE -> 5.0
        TasteSignalType.DOWNLOAD -> 6.0
        TasteSignalType.EARLY_SKIP -> -2.0
    }

    /**
     * Escucha completa: [playedMs] / [durationMs] >= 80 % sin seek, o en temas de
     * más de 4 minutos llegar a los últimos 15 s habiendo escuchado >= 30 s.
     *
     * En repetición inmediata sin interacción no cuenta como completa desde la
     * segunda vuelta salvo que cumpla el umbral de tiempo real (80 %).
     */
    fun isCompletePlay(
        playedMs: Long,
        durationMs: Long,
        seekDuringPlay: Boolean,
        endPositionMs: Long = playedMs,
        immediateRepeat: Boolean = false
    ): Boolean {
        if (playedMs <= 0L || durationMs <= 0L) return false
        val realTimeComplete = !seekDuringPlay &&
            playedMs.toDouble() / durationMs >= COMPLETE_RATIO
        val longTrackTailComplete = durationMs > LONG_TRACK_MIN_MS &&
            playedMs >= TAIL_MIN_PLAYED_MS &&
            endPositionMs >= durationMs - TAIL_WINDOW_MS
        return if (immediateRepeat) realTimeComplete else realTimeComplete || longTrackTailComplete
    }

    /**
     * Saltos tempranos dentro de los últimos 14 días: 1 leve, 2 enfriamiento y
     * 3 o más baja afinidad.
     */
    fun discardState(earlySkipTimestamps: List<Long>, now: Long): DiscardState {
        val since = now - DISCARD_WINDOW_MS
        val recentSkips = earlySkipTimestamps.count { it in since..now }
        return when {
            recentSkips >= 3 -> DiscardState.LOW_AFFINITY
            recentSkips == 2 -> DiscardState.COOLDOWN
            recentSkips == 1 -> DiscardState.MILD_PENALTY
            else -> DiscardState.NONE
        }
    }

    /**
     * Señales que devuelven el tema al ranking tras un descarte.
     */
    fun clearsDiscard(type: TasteSignalType): Boolean = when (type) {
        TasteSignalType.SEARCH_CLICK,
        TasteSignalType.COMPLETE_PLAY,
        TasteSignalType.PLAYLIST_ADD,
        TasteSignalType.FAVORITE -> true

        TasteSignalType.DOWNLOAD,
        TasteSignalType.EARLY_SKIP -> false
    }
}
