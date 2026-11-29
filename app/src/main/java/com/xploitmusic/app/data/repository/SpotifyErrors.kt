package com.xploitmusic.app.data.repository

import retrofit2.HttpException

/**
 * Traduce los errores de la Web API de Spotify a mensajes que el usuario pueda entender.
 *
 * El 403 es el caso importante: en modo desarrollo Spotify solo deja entrar al dueño de la app
 * y a los usuarios que estén en la lista de acceso del Developer Dashboard.
 */
internal object SpotifyErrors {

    fun messageFor(error: Throwable): String? = when {
        error is HttpException && error.code() == 403 ->
            "Spotify no autoriza esta cuenta para la app. En modo desarrollo solo pueden entrar " +
                "el dueño de la app y hasta 5 usuarios añadidos en la lista de acceso del " +
                "Developer Dashboard. Puedes importar la playlist pegando su enlace público."

        error is HttpException && error.code() == 429 ->
            "Spotify ha limitado las peticiones temporalmente. Espera un momento e inténtalo de nuevo."

        else -> null
    }

    fun toUserError(error: Throwable): Throwable =
        messageFor(error)?.let { IllegalStateException(it, error) } ?: error

    /** True si Spotify rechazó la cuenta por no estar en la lista de acceso del modo desarrollo. */
    fun isForbidden(error: Throwable?): Boolean =
        generateSequence(error) { it.cause }.any { it is HttpException && it.code() == 403 }
}
