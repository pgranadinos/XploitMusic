package com.xploitmusic.app.domain.provider

sealed class ProviderError(open val providerId: String, message: String) : Exception(message) {
    class RateLimited(override val providerId: String) : ProviderError(providerId, "HTTP 429 - Rate limit exceeded on $providerId")
    class NetworkIssue(override val providerId: String, cause: Throwable? = null) : ProviderError(providerId, "Network or timeout issue on $providerId: ${cause?.message}") {
        init { cause?.let { initCause(it) } }
    }
    class NotFound(override val providerId: String) : ProviderError(providerId, "Content not found (HTTP 404) on $providerId")
    class ParseError(override val providerId: String) : ProviderError(providerId, "Failed to parse response from $providerId")
    class FatalError(override val providerId: String, message: String) : ProviderError(providerId, message)

    /**
     * Contenido restringido por edad: ningún cliente anónimo puede extraer el audio.
     * El gateway corta la cadena de fallback y el reproductor intenta una subida
     * alternativa del mismo tema.
     */
    class AgeRestricted(override val providerId: String) :
        ProviderError(providerId, "$AGE_RESTRICTED_MARKER on $providerId")

    companion object {
        const val AGE_RESTRICTED_MARKER = "Age restricted content"

        /** Detecta el marcador canónico y los textos que emiten los extractores. */
        fun isAgeRestricted(message: String?): Boolean {
            if (message.isNullOrBlank()) return false
            val lower = message.lowercase()
            return lower.contains(AGE_RESTRICTED_MARKER.lowercase()) ||
                lower.contains("age restricted") ||
                lower.contains("age-restricted") ||
                lower.contains("restringido por edad") ||
                lower.contains("confirma tu edad") ||
                lower.contains("confirm your age")
        }
    }
}
