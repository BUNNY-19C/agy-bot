package com.bunny.agybot.data.network

import com.bunny.agybot.data.model.BootstrapData
import com.bunny.agybot.data.model.ChatMessage
import com.bunny.agybot.data.model.Conversation
import com.bunny.agybot.data.model.DeleteConversationResult
import com.bunny.agybot.data.model.Entity
import com.bunny.agybot.data.model.HealthResult
import com.bunny.agybot.data.model.LocalLlmSettings
import com.bunny.agybot.data.model.LocalModelOption
import com.bunny.agybot.data.model.MessageAttachment
import com.bunny.agybot.data.model.MessagePage
import com.bunny.agybot.data.model.NotificationSettings
import com.bunny.agybot.data.model.RecentRunRecord
import com.bunny.agybot.data.model.ServerConfig
import com.bunny.agybot.data.model.toDefaultConversation
import com.bunny.agybot.data.network.AgyJsonParser.bool
import com.bunny.agybot.data.network.AgyJsonParser.string
import java.io.IOException
import java.net.URLEncoder
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources

private val explicitScheme = Regex("^[a-z][a-z0-9+.-]*://", RegexOption.IGNORE_CASE)
private val ipv4 = Regex("""(?:\d{1,3}\.){3}\d{1,3}""")
private val jsonType = "application/json; charset=utf-8".toMediaType()
private val binaryType = "application/octet-stream".toMediaType()
private val emptyPayload = JsonObject(emptyMap())

private class HttpStatusException(val code: Int, message: String) : IOException(message)

fun normalizeBaseUrl(raw: String): String {
    val clean = raw.trim().trimEnd('/')
    if (clean.isEmpty() || explicitScheme.containsMatchIn(clean)) return clean

    val authority = clean.takeWhile { it != '/' && it != '?' && it != '#' }
    val host = authority.substringBefore(':')
    if (authority.startsWith('[')) return "http://$clean"
    if (authority.count { it == ':' } >= 2) {
        return "http://[$authority]" + clean.removePrefix(authority)
    }
    val scheme = if (host.equals("localhost", ignoreCase = true) || ipv4.matches(host)) "http" else "https"
    return "$scheme://$clean"
}

internal fun baseHttpUrl(raw: String): HttpUrl? = normalizeBaseUrl(raw).toHttpUrlOrNull()?.takeIf {
    it.username.isEmpty() && it.password.isEmpty() && it.query == null && it.fragment == null
}

private fun HttpUrl.apiUrl(vararg segments: String): HttpUrl.Builder =
    newBuilder().addPathSegment("api").apply { segments.forEach { addPathSegment(it) } }

fun buildMediaUrl(baseUrl: String, path: String, token: String): String {
    if (path.isBlank()) return ""
    return baseHttpUrl(baseUrl)?.apiUrl("media")
        ?.addQueryParameter("path", path)?.withToken(token)?.build()?.toString().orEmpty()
}

fun buildAvatarUrl(baseUrl: String, avatarUrl: String, token: String): String {
    val avatar = avatarUrl.trim()
    if (avatar.isEmpty()) return ""
    val base = baseHttpUrl(baseUrl)
    val resolved = avatar.toHttpUrlOrNull() ?: base?.let {
        val directory = it.newBuilder().apply {
            if (!it.encodedPath.endsWith('/')) addPathSegment("")
        }.build()
        directory.resolve(if (avatar.startsWith("/api/")) avatar.removePrefix("/") else avatar)
    } ?: return ""
    val sameOrigin = base != null && resolved.scheme == base.scheme &&
        resolved.host == base.host && resolved.port == base.port
    val apiPath = base?.apiUrl()?.build()?.encodedPath.orEmpty() + "/"
    return if (sameOrigin && resolved.encodedPath.startsWith(apiPath)) {
        resolved.newBuilder().withToken(token).build().toString()
    } else {
        resolved.toString()
    }
}

private fun HttpUrl.Builder.withToken(token: String): HttpUrl.Builder = apply {
    val clean = token.trim()
    if (clean.isNotEmpty()) setQueryParameter("token", clean)
}

data class SendMessageResult(
    val runId: String?,
    val userMessage: ChatMessage?,
    val cleared: Boolean,
    val conversation: Conversation? = null,
)

class AgyApiClient(
    private val client: OkHttpClient = OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).build(),
) {
    private val eventSources = EventSources.createFactory(
        client.newBuilder().readTimeout(35, TimeUnit.SECONDS).build()
    )

    suspend fun checkHealth(config: ServerConfig): HealthResult {
        val start = TimeSource.Monotonic.markNow()
        return try {
            val result = request(config, "health")
            val ok = result.bool("ok")
            HealthResult(
                ok = ok,
                latencyMs = start.elapsedNow().inWholeMilliseconds,
                authRequired = result.bool("authRequired"),
                error = if (ok) null else result.string("error") ?: "Health check failed",
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            HealthResult(false, start.elapsedNow().inWholeMilliseconds, error = e.message ?: "Health check failed")
        }
    }

    suspend fun fetchBootstrap(config: ServerConfig): BootstrapData = withContext(Dispatchers.Default) {
        withLegacyFallback(
            preferred = { AgyJsonParser.parseBootstrapV2(request(config, "v2", "bootstrap")) },
            legacy = {
                val snapshot = AgyJsonParser.parseBootstrap(request(config, "bootstrap"))
                snapshot.copy(conversations = snapshot.entities.map { it.toDefaultConversation() })
            },
        )
    }

    suspend fun fetchConversations(
        config: ServerConfig,
        entityId: String? = null,
        query: String? = null,
        limit: Int = 100,
    ): List<Conversation> = AgyJsonParser.parseConversations(
        request(
            config, "v2", "conversations",
            query = mapOf("entityId" to entityId, "q" to query, "limit" to limit.toString()),
        )["conversations"]
    )

    suspend fun createConversation(config: ServerConfig, entityId: String, title: String? = null): Conversation =
        requireConversation(request(config, "v2", "conversations", method = "POST", payload = buildJsonObject {
            put("entityId", entityId)
            title?.let { put("title", it) }
        }))

    suspend fun updateConversation(
        config: ServerConfig,
        conversationId: String,
        title: String? = null,
        pinned: Boolean? = null,
    ): Conversation = requireConversation(
        request(config, "v2", "conversations", conversationId, method = "PATCH", payload = buildJsonObject {
            title?.let { put("title", it) }
            pinned?.let { put("pinned", it) }
        })
    )

    suspend fun deleteConversation(config: ServerConfig, conversationId: String): DeleteConversationResult =
        AgyJsonParser.parseDeleteConversationResult(
            request(config, "v2", "conversations", conversationId, method = "DELETE"), conversationId,
        )

    suspend fun fetchConversationMessages(
        config: ServerConfig,
        conversationId: String,
        limit: Int = 50,
        before: String? = null,
    ): MessagePage {
        val query = mapOf("limit" to limit.toString(), "before" to before)
        val response = withLegacyFallback(
            preferred = { request(config, "v2", "conversations", conversationId, "messages", query = query) },
            legacy = { request(config, "threads", conversationId, "messages", query = query) },
        )
        return AgyJsonParser.parseMessagePage(response, conversationId)
    }

    suspend fun fetchThreadMessages(config: ServerConfig, threadId: String): List<ChatMessage> =
        AgyJsonParser.parseMessages(request(config, "threads", threadId, "messages")["messages"], threadId)

    suspend fun sendMessage(
        config: ServerConfig,
        threadId: String,
        text: String,
        attachments: List<MessageAttachment> = emptyList(),
        clientMsgId: String = UUID.randomUUID().toString(),
    ): SendMessageResult = parseSendResult(
        request(
            config, "threads", threadId, "messages", method = "POST",
            payload = messagePayload(text, attachments, clientMsgId, config.language),
        ),
        threadId,
    )

    suspend fun sendConversationMessage(
        config: ServerConfig,
        conversationId: String,
        text: String,
        attachments: List<MessageAttachment>,
        clientMsgId: String = UUID.randomUUID().toString(),
        lang: String = config.language,
    ): SendMessageResult {
        val payload = messagePayload(text, attachments, clientMsgId, lang)
        val response = withLegacyFallback(
            preferred = {
                request(config, "v2", "conversations", conversationId, "messages", method = "POST", payload = payload)
            },
            legacy = { request(config, "threads", conversationId, "messages", method = "POST", payload = payload) },
        )
        return parseSendResult(response, conversationId)
    }

    private fun messagePayload(
        text: String,
        attachments: List<MessageAttachment>,
        clientMsgId: String,
        lang: String,
    ): JsonObject = buildJsonObject {
        put("text", text)
        put("lang", lang)
        put("clientMsgId", clientMsgId)
        put("attachments", Json.encodeToJsonElement(attachments))
    }

    private fun parseSendResult(response: JsonObject, threadId: String) = SendMessageResult(
        runId = response.string("runId"),
        userMessage = AgyJsonParser.parseMessage(response["userMessage"], threadId),
        cleared = response.bool("cleared"),
        conversation = AgyJsonParser.parseConversation(response["conversation"]),
    )

    suspend fun uploadAttachment(
        config: ServerConfig,
        name: String,
        mimeType: String,
        bytes: ByteArray,
    ): MessageAttachment = withContext(Dispatchers.Default) {
        val response = withLegacyFallback(
            preferred = {
                val url = endpoint(config, "uploads", "raw").build()
                val encodedName = URLEncoder.encode(name, "UTF-8").replace("+", "%20")
                val body = bytes.toRequestBody(mimeType.toMediaTypeOrNull() ?: binaryType)
                val request = requestBuilder(config, url, "application/json")
                    .header("X-File-Name", encodedName)
                    .post(body)
                    .build()
                executeJson(request)
            },
            legacy = {
                request(config, "uploads", method = "POST", payload = buildJsonObject {
                    put("name", name)
                    put("mimeType", mimeType)
                    put("dataBase64", Base64.getEncoder().encodeToString(bytes))
                })
            },
        )
        AgyJsonParser.parseAttachment(response["attachment"])
            ?: throw IOException("Server returned an invalid attachment")
    }

    suspend fun markRead(config: ServerConfig, threadId: String): Entity? =
        AgyJsonParser.responseEntity(request(config, "threads", threadId, "read", method = "POST"))

    suspend fun clearThread(config: ServerConfig, threadId: String): Entity? =
        AgyJsonParser.responseEntity(request(config, "threads", threadId, "clear", method = "POST"))

    suspend fun markConversationRead(config: ServerConfig, conversationId: String): Conversation =
        requireConversation(request(config, "v2", "conversations", conversationId, "read", method = "POST"))

    suspend fun clearConversation(config: ServerConfig, conversationId: String): Conversation =
        requireConversation(request(config, "v2", "conversations", conversationId, "clear", method = "POST"))

    suspend fun resetConversation(config: ServerConfig, conversationId: String): Conversation =
        requireConversation(request(config, "v2", "conversations", conversationId, "reset", method = "POST"))

    suspend fun fetchNotificationSettings(config: ServerConfig): NotificationSettings =
        requireNotificationSettings(request(config, "settings", "notifications"))

    suspend fun updateNotificationSettings(
        config: ServerConfig,
        ntfyUrl: String? = null,
        barkUrl: String? = null,
        webhookUrl: String? = null,
        minRunMs: Long? = null,
    ): NotificationSettings = requireNotificationSettings(
        request(config, "settings", "notifications", method = "PATCH", payload = buildJsonObject {
            ntfyUrl?.let { put("ntfyUrl", it) }
            barkUrl?.let { put("barkUrl", it) }
            webhookUrl?.let { put("webhookUrl", it) }
            minRunMs?.let { put("minRunMs", it) }
        })
    )

    suspend fun resolvePermission(config: ServerConfig, permId: String, optionId: String?, cancelled: Boolean) {
        request(config, "permissions", permId, method = "POST", payload = buildJsonObject {
            if (optionId != null) put("optionId", optionId) else put("optionId", JsonNull)
            put("cancelled", cancelled)
        })
    }

    suspend fun cancelRun(config: ServerConfig, runId: String) {
        request(config, "runs", runId, "cancel", method = "POST")
    }

    suspend fun updateBotModel(config: ServerConfig, botId: String, modelId: String): Entity =
        updateBot(config, botId, model = modelId)

    suspend fun updateBot(
        config: ServerConfig,
        botId: String,
        name: String? = null,
        role: String? = null,
        tone: String? = null,
        engine: String? = null,
        model: String? = null,
        sandbox: Boolean? = null,
    ): Entity =
        requireEntity(request(config, "bots", botId, method = "PATCH", payload = buildJsonObject {
            name?.let { put("name", it) }
            role?.let { put("role", it) }
            tone?.let { put("tone", it) }
            engine?.let { put("engine", it) }
            model?.let { put("model", it) }
            sandbox?.let { put("sandbox", it) }
        }))

    suspend fun uploadBotAvatar(config: ServerConfig, botId: String, mimeType: String, bytes: ByteArray): Entity =
        withContext(Dispatchers.Default) {
            require(bytes.size in 1..(1024 * 1024)) { "Avatar image must be between 1 byte and 1 MB" }
            val type = mimeType.trim().lowercase().let { if (it == "image/jpg") "image/jpeg" else it }
            require(type in setOf("image/png", "image/jpeg", "image/webp", "image/gif")) {
                "Avatar image must be PNG, JPG, WebP, or GIF"
            }
            val encoded = Base64.getEncoder().encodeToString(bytes)
            requireEntity(request(config, "bots", botId, "avatar", method = "POST", payload = buildJsonObject {
                put("dataUrl", "data:$type;base64,$encoded")
            }))
        }

    suspend fun createGroup(config: ServerConfig, name: String, members: List<String>, subtitle: String? = null): Entity =
        requireEntity(request(config, "groups", method = "POST", payload = buildJsonObject {
            put("name", name)
            put("members", Json.encodeToJsonElement(members))
            subtitle?.let { put("subtitle", it) }
        }))

    suspend fun fetchLocalLlmSettings(config: ServerConfig): LocalLlmSettings =
        requireLocalLlmSettings(request(config, "settings", "local-llm"))

    suspend fun updateLocalLlmSettings(
        config: ServerConfig,
        preset: String?,
        baseUrl: String,
        apiKey: String?,
    ): LocalLlmSettings = updateLocalLlmSettingsAndModels(config, preset, baseUrl, apiKey).first

    internal suspend fun updateLocalLlmSettingsAndModels(
        config: ServerConfig,
        preset: String?,
        baseUrl: String,
        apiKey: String?,
    ): Pair<LocalLlmSettings, List<LocalModelOption>> {
        val response = request(config, "settings", "local-llm", method = "PATCH", payload = buildJsonObject {
            preset?.let { put("preset", it) }
            if (baseUrl.isNotBlank()) put("baseUrl", baseUrl)
            if (apiKey != null) {
                if (apiKey.isBlank()) put("clearApiKey", true) else put("apiKey", apiKey)
            }
        })
        return requireLocalLlmSettings(response) to AgyJsonParser.parseLocalModels(response["localLlm"])
    }

    suspend fun fetchLocalModels(config: ServerConfig): List<LocalModelOption> =
        AgyJsonParser.parseLocalModels(request(config, "local", "models"))

    suspend fun fetchRecentRuns(config: ServerConfig, limit: Int = 30): List<RecentRunRecord> =
        AgyJsonParser.parseRecentRuns(request(config, "runs", "recent", query = mapOf("limit" to limit.toString())))

    suspend fun createBot(config: ServerConfig, name: String, role: String, model: String?): Entity =
        requireEntity(request(config, "bots", method = "POST", payload = buildJsonObject {
            put("name", name)
            put("role", role)
            if (!model.isNullOrBlank()) put("model", model)
        }))

    suspend fun deleteBot(config: ServerConfig, botId: String) {
        request(config, "bots", botId, method = "DELETE")
    }

    suspend fun resetBotSession(config: ServerConfig, botId: String): Entity =
        requireEntity(request(config, "bots", botId, "reset", method = "POST"))

    fun observeEvents(
        config: ServerConfig,
        clientId: String,
        lastEventId: String? = null,
    ): Flow<AgySseEvent> = callbackFlow {
        val url = endpoint(config, "events").addQueryParameter("clientId", clientId).build()
        val request = requestBuilder(config, url, "text/event-stream").apply {
            if (!lastEventId.isNullOrBlank()) header("Last-Event-ID", lastEventId)
        }.build()

        fun publish(event: AgySseEvent) {
            val result = trySend(event)
            if (result.isFailure && !result.isClosed) close(IOException("SSE event buffer is full"))
        }

        val source = eventSources.newEventSource(request, object : EventSourceListener() {
            override fun onOpen(eventSource: EventSource, response: Response) {
                publish(AgySseEvent.Connected)
            }

            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                val event = AgyJsonParser.parseSseEvent(type, data)
                if (!id.isNullOrBlank()) publish(AgySseEvent.WithEventId(id, event))
                else if (event != null) publish(event)
                if (event is AgySseEvent.Superseded) close()
            }

            override fun onClosed(eventSource: EventSource) {
                publish(AgySseEvent.Disconnected())
                close()
            }

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                val error = if (response != null && !response.isSuccessful) {
                    if (response.code == 401) "Unauthorized" else "HTTP " + response.code
                } else {
                    t?.message ?: "Event stream closed"
                }
                publish(AgySseEvent.Disconnected(error))
                close()
            }
        })
        awaitClose { source.cancel() }
    }

    private fun requireEntity(payload: JsonObject): Entity =
        AgyJsonParser.responseEntity(payload) ?: throw IOException("Server returned an invalid bot")

    private fun requireConversation(payload: JsonObject): Conversation =
        AgyJsonParser.parseConversation(payload["conversation"]) ?: throw IOException("Server returned an invalid conversation")

    private fun requireNotificationSettings(payload: JsonObject): NotificationSettings =
        AgyJsonParser.parseNotificationSettings(payload) ?: throw IOException("Server returned invalid notification settings")

    private fun requireLocalLlmSettings(payload: JsonObject): LocalLlmSettings =
        AgyJsonParser.parseLocalLlmSettings(payload) ?: throw IOException("Server returned invalid local LLM settings")

    private suspend fun <T> withLegacyFallback(preferred: suspend () -> T, legacy: suspend () -> T): T =
        try {
            preferred()
        } catch (e: HttpStatusException) {
            if (e.code != 404) throw e
            legacy()
        }

    private fun endpoint(config: ServerConfig, vararg segments: String): HttpUrl.Builder =
        baseHttpUrl(config.serverUrl)?.apiUrl(*segments) ?: throw IOException("Invalid HTTP or HTTPS server URL")

    private fun requestBuilder(config: ServerConfig, url: HttpUrl, accept: String): Request.Builder =
        Request.Builder().url(url).header("Accept", accept).apply {
            val token = config.apiToken.trim()
            if (token.isNotEmpty()) header("Authorization", "Bearer $token")
        }

    private suspend fun request(
        config: ServerConfig,
        vararg segments: String,
        method: String = "GET",
        payload: JsonObject = emptyPayload,
        query: Map<String, String?> = emptyMap(),
    ): JsonObject {
        val body = if (method == "POST" || method == "PATCH") payload.toString().toRequestBody(jsonType) else null
        val url = endpoint(config, *segments).apply {
            query.forEach { (key, value) -> if (value != null) addQueryParameter(key, value) }
        }.build()
        return executeJson(requestBuilder(config, url, "application/json").method(method, body).build())
    }

    private suspend fun executeJson(request: Request): JsonObject =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val result = response.use {
                            val json = AgyJsonParser.readObject(it.body?.string().orEmpty())
                            if (!it.isSuccessful) {
                                throw HttpStatusException(it.code, json?.string("error") ?: "HTTP " + it.code)
                            }
                            json ?: throw IOException("Server returned invalid JSON")
                        }
                        continuation.resume(result)
                    } catch (e: IOException) {
                        continuation.resumeWithException(e)
                    }
                }
            })
        }
}
