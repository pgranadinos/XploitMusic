package com.xploitmusic.app.core.network

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.URI

/**
 * Listas de mirrors activas.
 * El esquema del asset es {"schemaVersion":1,"piped":[...],"invidious":[...]}.
 */
data class MirrorLists(
    val schemaVersion: Int,
    val piped: List<String>,
    val invidious: List<String>
)

object MirrorListParser {

    fun parse(json: String): MirrorLists? {
        val root = try {
            JsonParser().parse(json) as? JsonObject
        } catch (_: Exception) {
            null
        } ?: return null

        val schemaVersion = try {
            root.get("schemaVersion")?.asInt
        } catch (_: Exception) {
            null
        } ?: return null
        if (schemaVersion != 1) return null

        return MirrorLists(
            schemaVersion = schemaVersion,
            piped = readHosts(root, "piped"),
            invidious = readHosts(root, "invidious")
        )
    }

    private fun readHosts(root: JsonObject, name: String): List<String> {
        val array = root.getAsJsonArray(name) ?: return emptyList()
        return array.mapNotNull { element ->
            try {
                normalize(element.asString)
            } catch (_: Exception) {
                null
            }
        }.distinct()
    }

    /**
     * Acepta solo https://host completo; devuelve el host normalizado o null.
     */
    internal fun normalize(raw: String): String? {
        val value = raw.trim()
        if (value.isEmpty()) return null
        if (!value.startsWith("https://", ignoreCase = true)) return null

        val withScheme = value

        val uri = try {
            URI(withScheme)
        } catch (_: Exception) {
            return null
        }

        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        if (uri.userInfo != null) return null
        if (uri.rawQuery != null || uri.rawFragment != null) return null
        if (uri.port != -1 && uri.port !in 1..65535) return null

        val host = uri.host?.lowercase() ?: return null
        if (host.isBlank()) return null
        if (host == "localhost" || host.endsWith(".localhost")) return null
        if (isLocalOrPrivate(host)) return null
        return host
    }

    private fun isLocalOrPrivate(host: String): Boolean {
        val v4 = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""").matchEntire(host)
        if (v4 != null) {
            val parts = v4.groupValues.drop(1).map { it.toIntOrNull() ?: return true }
            if (parts.any { it !in 0..255 }) return true
            val (a, b) = parts
            return a == 0 || a == 10 || a == 127 ||
                (a == 169 && b == 254) ||
                (a == 172 && b in 16..31) ||
                (a == 192 && b == 168)
        }
        if (!host.contains(':')) return false
        val ipv6 = host.removePrefix("[").removeSuffix("]").lowercase()
        val mappedIpv4 = Regex(
            """^::ffff:(\d{1,3}\.\d{1,3}\.\d{1,3}\.\d{1,3})$""",
            RegexOption.IGNORE_CASE
        ).matchEntire(ipv6)
        if (mappedIpv4 != null) return isLocalOrPrivate(mappedIpv4.groupValues[1])
        if (ipv6 == "::1") return true
        if (ipv6.startsWith("fe8") || ipv6.startsWith("fe9") ||
            ipv6.startsWith("fea") || ipv6.startsWith("feb")
        ) {
            return true
        }
        return ipv6.startsWith("fc") || ipv6.startsWith("fd")
    }
}
