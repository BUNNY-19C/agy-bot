package com.bunny.agybot.data.network

import com.bunny.agybot.data.model.AcpModelOption
import com.bunny.agybot.data.model.BootstrapData
import com.bunny.agybot.data.model.ChatMessage
import com.bunny.agybot.data.model.Conversation
import com.bunny.agybot.data.model.DeleteConversationResult
import com.bunny.agybot.data.model.Entity
import com.bunny.agybot.data.model.LocalLlmPreset
import com.bunny.agybot.data.model.LocalLlmSettings
import com.bunny.agybot.data.model.LocalModelOption
import com.bunny.agybot.data.model.MessageAttachment
import com.bunny.agybot.data.model.MessageMeta
import com.bunny.agybot.data.model.MessagePage
import com.bunny.agybot.data.model.NotificationSettings
import com.bunny.agybot.data.model.PermissionOption
import com.bunny.agybot.data.model.PermissionRequest
import com.bunny.agybot.data.model.PermissionToolCall
import com.bunny.agybot.data.model.ReasoningMeta
import com.bunny.agybot.data.model.RecentRunRecord
import com.bunny.agybot.data.model.RunStatusEvent
import com.bunny.agybot.data.model.ToolCallItem
import com.bunny.agybot.data.model.TraceStep
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

object AgyJsonParser {
    private val emptyObject = JsonObject(emptyMap())
    private val activeStatuses = setOf("running", "streaming", "tool_calling")

    internal fun readObject(raw: String): JsonObject? = try {
        Json.parseToJsonElement(raw) as? JsonObject
    } catch (_: IllegalArgumentException) {
        null
    }

    fun parseBootstrap(raw: String): BootstrapData = parseBootstrap(readObject(raw) ?: emptyObject)

    fun parseBootstrapV2(raw: String): BootstrapData = parseBootstrapV2(readObject(raw) ?: emptyObject)

    internal fun parseBootstrapV2(payload: JsonObject): BootstrapData = parseBootstrap(payload).copy(
        conversations = parseConversations(payload["conversations"]),
        latestEventId = payload.string("latestEventId")?.takeIf(String::isNotBlank),
        notifications = parseNotificationSettings(payload["notifications"]),
        isV2 = true,
    )

    internal fun parseBootstrap(payload: JsonObject): BootstrapData {
        val messages = (payload["messagesByThread"] as? JsonObject).orEmpty()
            .mapValues { (threadId, items) -> parseMessages(items, threadId) }
        val runs = when (val items = payload["activeRuns"]) {
            is JsonObject -> items.mapNotNull { (key, item) ->
                val obj = item as? JsonObject ?: return@mapNotNull null
                val run = parseRun(obj, true)
                run.copy(
                    runId = run.runId.ifBlank { key.takeIf { run.threadId.isNotBlank() }.orEmpty() },
                    threadId = run.threadId.ifBlank { key },
                )
            }
            else -> items.items().mapNotNull { (it as? JsonObject)?.let { obj -> parseRun(obj, true) } }
        }
        return BootstrapData(
            entities = payload["entities"].items().mapNotNull(::parseEntity),
            messagesByThread = messages,
            acpAvailable = payload.bool("acpAvailable"),
            acpModels = payload["acpModels"].items().mapNotNull(::parseModel),
            activeRuns = runs.filter { it.threadId.isNotBlank() && it.runId.isNotBlank() },
            pendingPermissions = payload["pendingPermissions"].items().mapNotNull(::parsePermission),
            uiLang = payload.string("uiLang"),
            uiTheme = payload.string("uiTheme"),
        )
    }

    fun parseConversation(element: JsonElement?): Conversation? {
        val obj = element as? JsonObject ?: return null
        val id = obj.text("id").takeIf(String::isNotBlank) ?: return null
        val entityId = obj.text("entityId").takeIf(String::isNotBlank) ?: return null
        return Conversation(
            id = id,
            entityId = entityId,
            title = obj.text("title"),
            titleSource = obj.text("titleSource", "default"),
            pinned = obj.bool("pinned"),
            unread = obj.string("unread")?.toIntOrNull() ?: 0,
            lastTime = obj.text("lastTime"),
            lastPreview = obj.text("lastPreview"),
            lastActivityAt = obj.text("lastActivityAt"),
            revision = obj.string("revision")?.toIntOrNull() ?: 1,
            isDefault = obj.bool("isDefault"),
            createdAt = obj.text("createdAt"),
            updatedAt = obj.text("updatedAt"),
        )
    }

    fun parseConversations(element: JsonElement?): List<Conversation> =
        element.items().mapNotNull(::parseConversation)

    fun parseNotificationSettings(element: JsonElement?): NotificationSettings? {
        val obj = element as? JsonObject ?: return null
        return NotificationSettings(
            ntfyUrl = obj.text("ntfyUrl"),
            barkUrl = obj.text("barkUrl"),
            webhookUrl = obj.text("webhookUrl"),
            ntfyToken = obj.text("ntfyToken"),
            webhookSecret = obj.text("webhookSecret"),
            minRunMs = obj.long("minRunMs")?.takeIf { it >= 0 } ?: 8000L,
        )
    }

    fun parseLocalLlmSettings(element: JsonElement?): LocalLlmSettings? {
        val obj = element as? JsonObject ?: return null
        return LocalLlmSettings(
            preset = obj.text("preset", "custom"),
            baseUrl = obj.text("baseUrl"),
            hasApiKey = obj.bool("hasApiKey"),
            apiKeyMasked = obj.text("apiKeyMasked"),
            presets = obj["presets"].items().mapNotNull { item ->
                val preset = item as? JsonObject ?: return@mapNotNull null
                val id = preset.text("id").takeIf(String::isNotBlank) ?: return@mapNotNull null
                LocalLlmPreset(id, preset.text("label", id), preset.text("defaultUrl"))
            },
        )
    }

    fun parseLocalModels(element: JsonElement?): List<LocalModelOption> =
        (element as? JsonObject)?.get("models").items().mapNotNull { item ->
            val model = item as? JsonObject ?: return@mapNotNull null
            val id = model.text("id").takeIf(String::isNotBlank) ?: return@mapNotNull null
            LocalModelOption(id, model.text("label", id))
        }

    fun parseRecentRuns(element: JsonElement?): List<RecentRunRecord> =
        (element as? JsonObject)?.get("runs").items().mapNotNull { item ->
            val run = item as? JsonObject ?: return@mapNotNull null
            val id = run.text("runId").takeIf(String::isNotBlank) ?: return@mapNotNull null
            val threadId = run.text("threadId").takeIf(String::isNotBlank) ?: return@mapNotNull null
            RecentRunRecord(
                id = id,
                threadId = threadId,
                botId = run.string("botId"),
                status = run.text("status"),
                summary = run.text("summary"),
                error = run.string("error"),
                createdAt = run.timestamp("startedAt"),
                updatedAt = run.timestamp("updatedAt"),
            )
        }

    private fun JsonObject.timestamp(key: String): String =
        long(key)?.let { Instant.ofEpochMilli(it).toString() } ?: text(key)

    fun parseMessagePage(raw: String, fallbackConversationId: String): MessagePage =
        parseMessagePage(readObject(raw) ?: emptyObject, fallbackConversationId)

    internal fun parseMessagePage(payload: JsonObject, fallbackConversationId: String): MessagePage {
        val id = payload.text("conversationId").ifBlank { payload.text("threadId") }
            .ifBlank { fallbackConversationId }
        return MessagePage(
            conversationId = id,
            messages = parseMessages(payload["messages"], id),
            nextCursor = payload.string("nextCursor")?.takeIf(String::isNotBlank),
            hasMore = payload.bool("hasMore"),
        )
    }

    fun parseDeleteConversationResult(raw: String, fallbackId: String): DeleteConversationResult =
        parseDeleteConversationResult(readObject(raw) ?: emptyObject, fallbackId)

    internal fun parseDeleteConversationResult(payload: JsonObject, fallbackId: String): DeleteConversationResult =
        DeleteConversationResult(
            deletedId = payload.text("id").ifBlank { fallbackId },
            replacementConversation = parseConversation(payload["replacementConversation"]),
        )

    fun parseSseEvent(type: String?, raw: String): AgySseEvent? {
        when (type) {
            "ready" -> return AgySseEvent.Ready
            "ping" -> return AgySseEvent.Ping
            "superseded" -> return AgySseEvent.Superseded(readObject(raw)?.string("reason"))
            "resync_required" -> return AgySseEvent.ResyncRequired(readObject(raw)?.text("reason").orEmpty())
        }
        val payload = readObject(raw) ?: return null
        return when (type) {
            "run_status" -> parseRun(payload).takeIf { it.runId.isNotBlank() && it.threadId.isNotBlank() }
                ?.let { AgySseEvent.RunStatus(it) }
            "message_added" -> eventMessage(payload)?.let { AgySseEvent.MessageAdded(it.threadId, it) }
            "message_updated" -> eventMessage(payload)?.let { AgySseEvent.MessageUpdated(it.threadId, it) }
            "entity_updated" -> parseEntity(payload["entity"])?.let { AgySseEvent.EntityUpdated(it) }
            "conversation_created" -> parseConversation(payload["conversation"])
                ?.let { AgySseEvent.ConversationCreated(it) }
            "conversation_updated" -> parseConversation(payload["conversation"])
                ?.let { AgySseEvent.ConversationUpdated(it) }
            "conversation_deleted" -> payload.string("id")?.takeIf(String::isNotBlank)?.let { id ->
                AgySseEvent.ConversationDeleted(
                    id = id,
                    entityId = payload.string("entityId"),
                    replacementConversation = parseConversation(payload["replacementConversation"]),
                )
            }
            "notification_settings_updated" -> parseNotificationSettings(payload["settings"] ?: payload)
                ?.let { AgySseEvent.NotificationSettingsUpdated(it) }
            "bot_created" -> responseEntity(payload)?.let { AgySseEvent.BotCreated(it) }
            "bot_deleted" -> (payload.string("botId") ?: payload.string("id"))
                ?.takeIf(String::isNotBlank)?.let { AgySseEvent.BotDeleted(it) }
            "thread_cleared" -> payload.string("threadId")?.takeIf(String::isNotBlank)
                ?.let { AgySseEvent.ThreadCleared(it, parseEntity(payload["entity"])) }
            "permission_request" -> parsePermission(payload)?.let { AgySseEvent.PermissionRequested(it) }
            "permission_resolved" -> payload.string("id")?.takeIf(String::isNotBlank)?.let { id ->
                AgySseEvent.PermissionResolved(
                    id,
                    payload.text("threadId"),
                    payload.string("runId"),
                    payload.string("optionId"),
                    payload.bool("cancelled"),
                )
            }
            else -> null
        }
    }

    internal fun responseEntity(payload: JsonObject): Entity? =
        parseEntity(payload["entity"]) ?: parseEntity(payload["bot"]) ?: parseEntity(payload["group"])

    private fun parseEntity(item: JsonElement?): Entity? {
        val obj = item as? JsonObject ?: return null
        val id = obj.text("id").takeIf(String::isNotBlank) ?: return null
        return Entity(
            id = id,
            kind = obj.text("kind", "bot"),
            name = obj.text("name"),
            short = obj.text("short"),
            role = obj.text("role"),
            subtitle = obj.text("subtitle"),
            color = obj.text("color", "#5EB5F7"),
            bg1 = obj.text("bg1", "#1E3A5F"),
            bg2 = obj.text("bg2", "#0F223A"),
            avatarUrl = obj.text("avatarUrl"),
            pinned = obj.bool("pinned"),
            unread = obj.string("unread")?.toIntOrNull() ?: 0,
            lastTime = obj.text("lastTime"),
            lastPreview = obj.text("lastPreview"),
            engine = obj.text("engine", "acp"),
            model = obj.text("model"),
            tone = obj.text("tone"),
            sandbox = obj.bool("sandbox", true),
            skills = obj["skills"].items().mapNotNull { it.scalar() },
            keywords = obj.text("keywords"),
            members = obj["members"].items().mapNotNull { it.scalar() },
            agyConversationId = obj.string("agyConversationId"),
            custom = obj.bool("custom"),
            createdAt = obj.text("createdAt"),
        )
    }

    internal fun parseAttachment(item: JsonElement?): MessageAttachment? {
        val obj = item as? JsonObject ?: return null
        val path = obj.text("path").takeIf(String::isNotBlank) ?: return null
        return MessageAttachment(
            id = obj.text("id"),
            name = obj.text("name"),
            path = path,
            mimeType = obj.text("mimeType"),
            size = obj.long("size") ?: 0L,
            kind = obj.text("kind", "file"),
            isText = obj.bool("isText"),
        )
    }

    internal fun parseMessages(item: JsonElement?, threadId: String): List<ChatMessage> =
        item.items().mapNotNull { parseMessage(it, threadId) }

    private fun eventMessage(payload: JsonObject): ChatMessage? =
        parseMessage(payload["message"], payload.text("threadId"))

    internal fun parseMessage(item: JsonElement?, threadId: String): ChatMessage? {
        val obj = item as? JsonObject ?: return null
        val id = obj.text("id").takeIf(String::isNotBlank) ?: return null
        val resolvedThread = obj.text("threadId").ifBlank { threadId }.takeIf(String::isNotBlank) ?: return null
        return ChatMessage(
            id = id,
            threadId = resolvedThread,
            role = obj.text("role", "bot"),
            senderId = obj.string("senderId"),
            type = obj.text("type", "text"),
            text = obj.text("text"),
            meta = parseMeta(obj["meta"]),
            time = obj.text("time"),
            createdAt = obj.text("createdAt"),
        )
    }

    private fun parseMeta(item: JsonElement?): MessageMeta? {
        val raw = item.rendered() ?: return null
        val obj = (item as? JsonObject) ?: readObject(raw) ?: return MessageMeta(rawJson = raw)
        val reasoning = (obj["reasoning"] as? JsonObject)?.let {
            ReasoningMeta(
                thinking = it.text("thinking"),
                label = it.text("label"),
                model = it.text("model"),
                toolCalls = parseToolCalls(it["toolCalls"]),
                steps = parseSteps(it["steps"]),
                durationMs = it.long("durationMs"),
            )
        }
        return MessageMeta(
            attachments = obj["attachments"].items().mapNotNull(::parseAttachment),
            reasoning = reasoning,
            steps = parseSteps(obj["steps"]),
            summary = obj.text("summary", obj.text("summaryTitle")),
            error = obj["error"].rendered()?.takeUnless { it == "false" },
            delegatedBy = obj.string("delegatedBy"),
            rawJson = raw,
        )
    }

    private fun parseToolCalls(item: JsonElement?): List<ToolCallItem> =
        item.items().mapNotNull { call ->
            when (call) {
                is JsonObject -> ToolCallItem(
                    id = call.text("id", call.text("toolCallId")),
                    title = call.text("title", call.text("summary")),
                    name = call.text("name"),
                    status = call.text("status"),
                    kind = call.text("kind"),
                    detail = call["detail"].rendered() ?: call["rawInput"].rendered()
                        ?: call["args"].rendered() ?: call.text("summary"),
                )
                else -> call.scalar()?.let { ToolCallItem(title = it) }
            }
        }

    private fun parseSteps(item: JsonElement?): List<TraceStep> =
        item.items().mapNotNull { step ->
            when (step) {
                is JsonObject -> {
                    val label = step.string("label") ?: step.string("thinking")?.takeIf(String::isNotBlank)
                        ?: parseToolCalls(step["toolCalls"]).joinToString(", ") { it.title.ifBlank { it.name } }
                            .ifBlank { step.long("stepIndex")?.let { "Step $it" }.orEmpty() }
                    TraceStep(label, step.bool("done"), step.bool("active"))
                }
                else -> step.scalar()?.let { TraceStep(label = it) }
            }
        }

    private fun parseRun(obj: JsonObject, activeByDefault: Boolean = false): RunStatusEvent {
        val status = obj.text("status")
        return RunStatusEvent(
            runId = obj.text("runId", obj.text("id")),
            threadId = obj.text("threadId"),
            botId = obj.string("botId"),
            botName = obj.string("botName"),
            status = status,
            label = obj.text("label"),
            toolCalls = parseToolCalls(obj["toolCalls"]),
            thinking = obj.text("thinking"),
            steps = parseSteps(obj["steps"]),
            partialText = obj.text("partialText"),
            model = obj.string("model"),
            startedAt = obj.long("startedAt"),
            active = obj.bool("active", activeByDefault || status in activeStatuses),
        )
    }

    private fun parsePermission(item: JsonElement?): PermissionRequest? {
        val obj = item as? JsonObject ?: return null
        val id = obj.text("id").takeIf(String::isNotBlank) ?: return null
        val tool = when (val call = obj["toolCall"]) {
            is JsonObject -> PermissionToolCall(
                title = call.text("title", call.text("name")),
                kind = call.text("kind"),
                rawInput = call["rawInput"].rendered().orEmpty(),
                toolCallId = call.text("toolCallId", call.text("id")),
            )
            else -> call.scalar()?.let { PermissionToolCall(title = it) }
        }
        return PermissionRequest(
            id = id,
            runId = obj.string("runId"),
            threadId = obj.text("threadId"),
            botId = obj.string("botId"),
            botName = obj.string("botName"),
            toolCall = tool,
            options = obj["options"].items().mapNotNull { option ->
                val entry = option as? JsonObject ?: return@mapNotNull null
                val optionId = entry.text("optionId").takeIf(String::isNotBlank) ?: return@mapNotNull null
                PermissionOption(optionId, entry.text("name"), entry.text("kind"))
            },
            createdAt = obj.long("createdAt") ?: 0L,
        )
    }

    private fun parseModel(item: JsonElement): AcpModelOption? {
        if (item is JsonObject) {
            val id = (item.string("modelId") ?: item.string("id"))?.takeIf(String::isNotBlank) ?: return null
            return AcpModelOption(id, item.text("name", item.text("label", id)), item.text("description"))
        }
        return item.scalar()?.takeIf(String::isNotBlank)?.let { AcpModelOption(it, it) }
    }

    private fun JsonElement?.items(): List<JsonElement> = (this as? JsonArray).orEmpty()
    private fun JsonElement?.scalar(): String? = (this as? JsonPrimitive)?.contentOrNull
    private fun JsonElement?.rendered(): String? = when (this) {
        null, JsonNull -> null
        is JsonPrimitive -> content
        else -> toString()
    }

    internal fun JsonObject.string(key: String): String? = this[key].scalar()
    private fun JsonObject.text(key: String, default: String = ""): String = string(key) ?: default
    private fun JsonObject.long(key: String): Long? = string(key)?.toLongOrNull()
    internal fun JsonObject.bool(key: String, default: Boolean = false): Boolean = when (string(key)) {
        "true", "1" -> true
        "false", "0" -> false
        else -> default
    }
}
