package com.bunny.agybot

import com.bunny.agybot.data.network.AgyJsonParser
import com.bunny.agybot.data.network.AgySseEvent
import com.bunny.agybot.data.network.buildAvatarUrl
import com.bunny.agybot.data.network.buildMediaUrl
import com.bunny.agybot.data.network.normalizeBaseUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgyJsonParserTest {
    @Test
    fun normalizesServerUrls() {
        assertEquals("http://localhost:8790", normalizeBaseUrl("  localhost:8790//  "))
        assertEquals("http://127.0.0.1:8790", normalizeBaseUrl("127.0.0.1:8790"))
        assertEquals("http://192.168.1.4", normalizeBaseUrl("192.168.1.4"))
        assertEquals("http://[::1]:8790", normalizeBaseUrl("[::1]:8790"))
        assertEquals("https://agy.example.ts.net", normalizeBaseUrl("agy.example.ts.net/"))
        assertEquals("https://example.com", normalizeBaseUrl("example.com"))
        assertEquals("http://example.com", normalizeBaseUrl("http://example.com/"))
    }

    @Test
    fun encodesMediaQueriesAndScopesAvatarTokenToTheServer() {
        val baseUrl = "http://localhost:8790"
        val path = """C:\Users\Test\图片 #1.png"""
        val token = "a+b/c="
        val media = buildMediaUrl(baseUrl, path, token).toHttpUrl()
        assertEquals("/api/media", media.encodedPath)
        assertEquals(path, media.queryParameter("path"))
        assertEquals(token, media.queryParameter("token"))
        val avatar = buildAvatarUrl(baseUrl, "/api/avatars/chief.png", token).toHttpUrl()
        assertEquals("/api/avatars/chief.png", avatar.encodedPath)
        assertEquals(token, avatar.queryParameter("token"))
        val external = buildAvatarUrl(baseUrl, "https://cdn.example.com/api/avatars/chief.png", token)
        assertNull(external.toHttpUrl().queryParameter("token"))
    }

    @Test
    fun parsesBootstrapWithAcpModelOptionsAndThreadSnapshots() {
        val result = AgyJsonParser.parseBootstrap(
            """
            {
              "entities": [
                {"id":"chief","kind":"chief","name":"Chief","pinned":true,"unread":2,
                 "model":"gemini-4-hydrogen-high","agyConversationId":null,"skills":[]},
                {"id":"group","kind":"group","name":"Board","members":["chief"],"avatarUrl":null}
              ],
              "messagesByThread": {
                "chief":[{"id":"msg_1","threadId":"chief","role":"user","senderId":"user","type":"text",
                          "text":"Hello","meta":null,"time":"09:30","createdAt":"2026-12-03T09:30:00.000Z"}],
                "group":[]
              },
              "acpAvailable":true,
              "acpModels":[{"modelId":"gemini-4-hydrogen-high","name":"Gemini High"},
                           "gemini-4-low",{"id":"claude","label":"Claude","description":"Fast"},null],
              "activeRuns":[{"runId":"run_1","threadId":"chief","status":"running","active":true}],
              "pendingPermissions":[{"id":"perm_1","runId":"run_1","threadId":"chief","toolCall":null}],
              "uiLang":"zh",
              "uiTheme":"dark",
              "localLlm":{"models":[]}
            }
            """.trimIndent()
        )
        assertEquals(listOf("chief", "group"), result.entities.map { it.id })
        assertTrue(result.entities.first().pinned)
        assertEquals(2, result.entities.first().unread)
        assertEquals("", result.entities.last().avatarUrl)
        assertEquals("Hello", result.messagesByThread.getValue("chief").single().text)
        assertTrue(result.acpAvailable)
        assertEquals(listOf("Gemini High", "gemini-4-low", "Claude"), result.acpModels.map { it.label })
        assertEquals("Fast", result.acpModels.last().description)
        assertEquals("run_1", result.activeRuns.single().runId)
        assertNull(result.pendingPermissions.single().toolCall)
        assertEquals("zh", result.uiLang)
        assertEquals("dark", result.uiTheme)
    }

    @Test
    fun parsesRunStatusAndMapBasedBootstrapRuns() {
        val event = AgyJsonParser.parseSseEvent(
            "run_status",
            """
            {"runId":"run_1","threadId":"chief","botId":"chief","botName":"Chief",
             "status":"tool_calling","label":"Reading a file","thinking":"Checking state","partialText":"Here",
             "toolCalls":[{"id":"tc_1","name":"read_file","summary":"Read notes","status":"in_progress",
                           "args":{"path":"notes.txt"}}],
             "steps":["Initialize",{"label":"Read file","done":false,"active":true},
                      {"stepIndex":2,"thinking":"Check the contents","hasContent":false},null],
             "model":null,"startedAt":1720000000000,"active":true}
            """.trimIndent(),
        ) as AgySseEvent.RunStatus
        assertTrue(event.run.active)
        assertEquals("Here", event.run.partialText)
        assertEquals("Read notes", event.run.toolCalls.single().title)
        assertEquals("""{"path":"notes.txt"}""", event.run.toolCalls.single().detail)
        assertEquals(listOf("Initialize", "Read file", "Check the contents"), event.run.steps.map { it.label })
        assertTrue(event.run.steps[1].active)
        assertNull(event.run.model)
        assertEquals(1720000000000L, event.run.startedAt)

        val snapshot = AgyJsonParser.parseBootstrap(
            """{"activeRuns":{"chief":{"runId":"run_1","status":"streaming"},"invalid":null}}"""
        )
        assertEquals("chief", snapshot.activeRuns.single().threadId)
        assertTrue(snapshot.activeRuns.single().active)
        val finished = AgyJsonParser.parseSseEvent(
            "run_status", """{"runId":"run_1","threadId":"chief","status":"done","active":false}"""
        ) as AgySseEvent.RunStatus
        assertFalse(finished.run.active)
    }

    @Test
    fun parsesPermissionRequestsWithStructuredOrStringToolInput() {
        val event = AgyJsonParser.parseSseEvent(
            "permission_request",
            """
            {"id":"perm_1","runId":"run_1","threadId":"chief","botId":"chief","botName":"Chief",
             "toolCall":{"title":"Read project file","kind":"read","toolCallId":"tc_1",
                         "rawInput":{"path":"README.md","lines":[1,5]}},
             "options":[{"optionId":"allow","name":"Allow once","kind":"allow_once"},null],
             "createdAt":1720000000000}
            """.trimIndent(),
        ) as AgySseEvent.PermissionRequested
        assertEquals("perm_1", event.request.id)
        assertEquals("tc_1", event.request.toolCall?.toolCallId)
        assertEquals("""{"path":"README.md","lines":[1,5]}""", event.request.toolCall?.rawInput)
        assertEquals("allow_once", event.request.options.single().kind)
        assertEquals(1720000000000L, event.request.createdAt)

        val stringInput = AgyJsonParser.parseSseEvent(
            "permission_request",
            """{"id":"perm_2","threadId":"chief","runId":null,"toolCall":{"rawInput":"README.md"}}"""
        ) as AgySseEvent.PermissionRequested
        assertEquals("README.md", stringInput.request.toolCall?.rawInput)
        assertNull(stringInput.request.runId)
    }

    @Test
    fun parsesMessageAddedWithAttachmentReasoningAndExtraMetadata() {
        val event = AgyJsonParser.parseSseEvent(
            "message_added",
            """
            {"threadId":"chief","message":{"id":"msg_2","threadId":"chief","role":"bot",
             "senderId":"chief","type":"routing_trace","text":"Done","time":"09:31","createdAt":"2026-12-03T09:31:00.000Z",
             "meta":{"summaryTitle":"Routing complete","error":true,"open":true,"steps":[{"label":"Dispatched","done":true}],
              "attachments":[{"id":"att_1","name":"notes.txt","path":"/tmp/notes.txt","mimeType":"text/plain",
                              "size":32,"kind":"file","isText":true}],
              "reasoning":{"thinking":"Checked the file","model":null,"durationMs":3400,
                           "toolCalls":[{"name":"read_file","summary":"Read notes"}]}}}}
            """.trimIndent(),
        ) as AgySseEvent.MessageAdded
        val meta = requireNotNull(event.message.meta)
        assertEquals("chief", event.threadId)
        assertEquals("msg_2", event.message.id)
        assertEquals("routing_trace", event.message.type)
        assertEquals("Routing complete", meta.summary)
        assertTrue(meta.steps.single().done)
        assertTrue(meta.attachments.single().isText)
        assertEquals(32L, meta.attachments.single().size)
        assertEquals(3400L, meta.reasoning?.durationMs)
        assertEquals("Read notes", meta.reasoning?.toolCalls?.single()?.title)
        assertEquals("true", meta.error)
        assertTrue(meta.rawJson.orEmpty().contains("\"open\":true"))
    }

    @Test
    fun toleratesMalformedPayloadsAndOptionalFields() {
        assertNull(AgyJsonParser.parseSseEvent("message_added", "{"))
        assertNull(AgyJsonParser.parseSseEvent("message_added", """{"message":42}"""))
        val result = AgyJsonParser.parseBootstrap(
            """{"entities":[null,{"id":"chief","unread":{},"skills":null}],"activeRuns":true}"""
        )
        assertEquals(0, result.entities.single().unread)
        assertTrue(result.activeRuns.isEmpty())
    }
}
