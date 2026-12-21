package com.xploitmusic.app.core.util

/**
 * Formatea transiciones de canción para el log de sesión.
 * Sin URLs, sin tokens y sin parámetros de red.
 */
fun formatTransitionLog(
    previousSongId: String?,
    newSongId: String?,
    positionMs: Long,
    durationMs: Long,
    nowMs: Long
): String = "TRANSITION from=${previousSongId ?: "null"} " +
    "to=${newSongId ?: "null"} pos=$positionMs dur=$durationMs ts=$nowMs"
