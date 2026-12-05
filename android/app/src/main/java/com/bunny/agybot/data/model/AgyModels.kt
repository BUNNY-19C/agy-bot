package com.bunny.agybot.data.model

import kotlinx.serialization.Serializable

enum class ThemeMode { SYSTEM, DARK, LIGHT }

enum class ConnectionStatus { DISCONNECTED, CONNECTING, CONNECTED, ERROR }

data class ServerConfig(
    val serverUrl: String = "http://127.0.0.1:8790",
    val apiToken: String = "",
    val themeMode: ThemeMode = ThemeMode.DARK,
    val language: String = "zh",
)

@Serializable
data class Entity(
    val id: String,
    val kind: String = "bot",
    val name: String = "",
    val short: String = "",
    val role: String = "",
    val subtitle: String = "",
    val color: String = "#5EB5F7",
    val bg1: String = "#1E3A5F",
    val bg2: String = "#0F223A",
    val avatarUrl: String = "",
    val pinned: Boolean = false,
    val unread: Int = 0,
    val lastTime: String = "",
    val lastPreview: String = "",
    val engine: String = "acp",
    val model: String = "",
    val tone: String = "",
    val sandbox: Boolean = true,
    val skills: List<String> = emptyList(),
    val keywords: String = "",
    val members: List<String> = emptyList(),
    val agyConversationId: String? = null,
    val custom: Boolean = false,
    val createdAt: String = "",
)

@Serializable
data class Conversation(
    val id: String,
    val entityId: String,
    val title: String = "",
    val titleSource: String = "default",
    val pinned: Boolean = false,
    val unread: Int = 0,
    val lastTime: String = "",
    val lastPreview: String = "",
    val lastActivityAt: String = "",
    val revision: Int = 1,
    val isDefault: Boolean = false,
    val createdAt: String = "",
    val updatedAt: String = "",
)

internal fun Entity.toDefaultConversation() = Conversation(
    id = id,
    entityId = id,
    title = name,
    pinned = pinned,
    unread = unread,
    lastTime = lastTime,
    lastPreview = lastPreview,
    lastActivityAt = lastTime,
    isDefault = true,
    createdAt = createdAt,
)

data class NotificationSettings(
    val ntfyUrl: String = "",
    val barkUrl: String = "",
    val webhookUrl: String = "",
    val ntfyToken: String = "",
    val webhookSecret: String = "",
    val minRunMs: Long = 8000L,
)

data class LocalLlmPreset(val id: String, val label: String, val defaultUrl: String)

data class LocalLlmSettings(
    val preset: String = "custom",
    val baseUrl: String = "",
    val hasApiKey: Boolean = false,
    val apiKeyMasked: String = "",
    val presets: List<LocalLlmPreset> = emptyList(),
)

data class LocalModelOption(val id: String, val label: String = id)

data class RecentRunRecord(
    val id: String,
    val threadId: String,
    val botId: String? = null,
    val status: String = "",
    val summary: String = "",
    val error: String? = null,
    val createdAt: String = "",
    val updatedAt: String = "",
)

@Serializable
data class MessageAttachment(
    val id: String = "",
    val name: String = "",
    val path: String = "",
    val mimeType: String = "",
    val size: Long = 0L,
    val kind: String = "file",
    val isText: Boolean = false,
)

@Serializable
data class ToolCallItem(
    val id: String = "",
    val title: String = "",
    val name: String = "",
    val status: String = "",
    val kind: String = "",
    val detail: String = "",
)

@Serializable
data class TraceStep(
    val label: String = "",
    val done: Boolean = false,
    val active: Boolean = false,
)

@Serializable
data class ReasoningMeta(
    val thinking: String = "",
    val label: String = "",
    val model: String = "",
    val toolCalls: List<ToolCallItem> = emptyList(),
    val steps: List<TraceStep> = emptyList(),
    val durationMs: Long? = null,
)

@Serializable
data class MessageMeta(
    val attachments: List<MessageAttachment> = emptyList(),
    val reasoning: ReasoningMeta? = null,
    val steps: List<TraceStep> = emptyList(),
    val summary: String = "",
    val error: String? = null,
    val delegatedBy: String? = null,
    val rawJson: String? = null,
)

@Serializable
data class ChatMessage(
    val id: String = "",
    val threadId: String = "",
    val role: String = "bot",
    val senderId: String? = null,
    val type: String = "text",
    val text: String = "",
    val meta: MessageMeta? = null,
    val time: String = "",
    val createdAt: String = "",
)

internal const val OPTIMISTIC_MESSAGE_PREFIX = "optimistic_"
internal val ChatMessage.isOptimisticMessage: Boolean get() = id.startsWith(OPTIMISTIC_MESSAGE_PREFIX)

data class MessagePage(
    val conversationId: String,
    val messages: List<ChatMessage>,
    val nextCursor: String? = null,
    val hasMore: Boolean = false,
)

data class DeleteConversationResult(
    val deletedId: String,
    val replacementConversation: Conversation? = null,
)

data class RunStatusEvent(
    val runId: String = "",
    val threadId: String = "",
    val botId: String? = null,
    val botName: String? = null,
    val status: String = "",
    val label: String = "",
    val toolCalls: List<ToolCallItem> = emptyList(),
    val thinking: String = "",
    val steps: List<TraceStep> = emptyList(),
    val partialText: String = "",
    val model: String? = null,
    val startedAt: Long? = null,
    val active: Boolean = false,
)

data class PermissionOption(
    val optionId: String = "",
    val name: String = "",
    val kind: String = "",
)

data class PermissionToolCall(
    val title: String = "",
    val kind: String = "",
    val rawInput: String = "",
    val toolCallId: String = "",
)

data class PermissionRequest(
    val id: String = "",
    val runId: String? = null,
    val threadId: String = "",
    val botId: String? = null,
    val botName: String? = null,
    val toolCall: PermissionToolCall? = null,
    val options: List<PermissionOption> = emptyList(),
    val createdAt: Long = 0L,
)

@Serializable
data class AcpModelOption(val id: String, val label: String, val description: String = "")

data class HealthResult(
    val ok: Boolean,
    val latencyMs: Long,
    val authRequired: Boolean = false,
    val error: String? = null,
)

data class BootstrapData(
    val entities: List<Entity>,
    val messagesByThread: Map<String, List<ChatMessage>>,
    val acpAvailable: Boolean,
    val acpModels: List<AcpModelOption>,
    val activeRuns: List<RunStatusEvent>,
    val pendingPermissions: List<PermissionRequest>,
    val uiLang: String?,
    val uiTheme: String?,
    val conversations: List<Conversation> = emptyList(),
    val latestEventId: String? = null,
    val notifications: NotificationSettings? = null,
    val isV2: Boolean = false,
)
