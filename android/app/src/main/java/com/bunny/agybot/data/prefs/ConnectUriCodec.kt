package com.bunny.agybot.data.prefs

import com.bunny.agybot.data.network.baseHttpUrl
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

object ConnectUriCodec {
    fun parseConnectConfig(raw: String): Pair<String, String>? = runCatching {
        val clean = raw.trim()
        val (url, token) = if (clean.startsWith('{')) {
            val json = Json.parseToJsonElement(clean) as? JsonObject ?: return null
            fun field(name: String): String? =
                (json[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
            (field("url") ?: return null) to (field("token") ?: return null)
        } else {
            val uri = URI(clean)
            if (!uri.scheme.equals("agy", ignoreCase = true) ||
                !uri.rawAuthority.equals("connect", ignoreCase = true) ||
                !uri.rawPath.isNullOrEmpty() || uri.rawFragment != null
            ) return null
            val fields = (uri.rawQuery ?: return null).split('&').associate { part ->
                decode(part.substringBefore('=')) to decode(part.substringAfter('=', ""))
            }
            (fields["url"] ?: return null) to (fields["token"] ?: return null)
        }
        val serverUrl = url.trim()
        val server = URI(serverUrl)
        if (server.scheme?.lowercase() !in setOf("http", "https") ||
            server.rawAuthority == null || baseHttpUrl(serverUrl) == null
        ) return null
        serverUrl to token
    }.getOrNull()

    fun buildConnectUri(serverUrl: String, apiToken: String): String =
        "agy://connect?url=${encode(serverUrl)}&token=${encode(apiToken)}"

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    private fun decode(value: String): String = URLDecoder.decode(value, "UTF-8")
}
