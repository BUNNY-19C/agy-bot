package com.bunny.agybot

import com.bunny.agybot.data.model.ServerConfig
import com.bunny.agybot.data.network.AgyApiClient
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Test

class AgyApiClientContractTest {
    private val config = ServerConfig(serverUrl = "https://example.com/agy", apiToken = "test-token")

    @Test
    fun sendsBotAndGroupMutationsUsingSidecarPayloads() = runTest {
        val requests = mutableListOf<Request>()
        val api = client(requests) { request ->
            when (request.url.pathSegments.last()) {
                "avatar" -> """{"ok":true,"entity":{"id":"bot/1","avatarUrl":"/api/avatars/a.png"}}"""
                "groups" -> """{"group":{"id":"group_1","kind":"group"},"entity":{"id":"group_1","kind":"group"}}"""
                else -> """{"entity":{"id":"bot/1","name":"Helper"},"sessionReset":true}"""
            }
        }
        assertEquals("Helper", api.updateBot(config, "bot/1", name = "Helper", sandbox = false).name)
        assertEquals("/api/avatars/a.png", api.uploadBotAvatar(config, "bot/1", "image/png", byteArrayOf(1, 2, 3)).avatarUrl)
        assertEquals("group", api.createGroup(config, "Team", listOf("chief", "bot/1"), "Work").kind)

        assertRequest(requests[0], "PATCH", "/agy/api/bots/bot%2F1", """{"name":"Helper","sandbox":false}""")
        assertRequest(requests[1], "POST", "/agy/api/bots/bot%2F1/avatar", """{"dataUrl":"data:image/png;base64,AQID"}""")
        assertRequest(requests[2], "POST", "/agy/api/groups", """{"name":"Team","members":["chief","bot/1"],"subtitle":"Work"}""")
    }

    @Test
    fun usesWrappedModelAndRunResponsesAndEncodesSearchQuery() = runTest {
        val requests = mutableListOf<Request>()
        val api = client(requests) { request ->
            when (request.url.pathSegments.last()) {
                "local-llm" -> """{"preset":"ollama","baseUrl":"http://127.0.0.1:11434","hasApiKey":false,
                                  "presets":[],"localLlm":{"ok":true,"models":[{"id":"llama3"}]}}"""
                "models" -> """{"ok":true,"models":[{"id":"llama3"}]}"""
                "recent" -> """{"runs":[{"runId":"run_1","threadId":"chief","startedAt":1760000000000}]}"""
                else -> """{"conversations":[{"id":"chief","entityId":"chief"}]}"""
            }
        }
        assertEquals("ollama", api.fetchLocalLlmSettings(config).preset)
        val (settings, models) = api.updateLocalLlmSettingsAndModels(config, "ollama", "", "")
        assertEquals(false, settings.hasApiKey)
        assertEquals("llama3", models.single().id)
        assertEquals("llama3", api.fetchLocalModels(config).single().id)
        assertEquals("run_1", api.fetchRecentRuns(config).single().id)
        assertEquals("chief", api.fetchConversations(config, query = "财务 + /").single().id)

        assertRequest(requests[0], "GET", "/agy/api/settings/local-llm")
        assertRequest(requests[1], "PATCH", "/agy/api/settings/local-llm", """{"preset":"ollama","clearApiKey":true}""")
        assertRequest(requests[2], "GET", "/agy/api/local/models")
        assertRequest(requests[3], "GET", "/agy/api/runs/recent")
        assertEquals("30", requests[3].url.queryParameter("limit"))
        assertRequest(requests[4], "GET", "/agy/api/v2/conversations")
        assertEquals("财务 + /", requests[4].url.queryParameter("q"))
    }

    private fun client(requests: MutableList<Request>, body: (Request) -> String): AgyApiClient =
        AgyApiClient(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests.add(request)
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(body(request).toResponseBody("application/json".toMediaType()))
                .build()
        }.build())

    private fun assertRequest(request: Request, method: String, path: String, json: String? = null) {
        assertEquals(method, request.method)
        assertEquals(path, request.url.encodedPath)
        assertEquals("Bearer test-token", request.header("Authorization"))
        val body = request.body?.let { requestBody ->
            Buffer().apply { requestBody.writeTo(this) }.readUtf8()
        }
        assertEquals(json?.let { Json.parseToJsonElement(it) }, body?.let { Json.parseToJsonElement(it) })
    }
}
