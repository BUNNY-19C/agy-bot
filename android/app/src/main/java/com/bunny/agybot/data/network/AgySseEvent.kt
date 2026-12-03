package com.bunny.agybot.data.network

import com.bunny.agybot.data.model.ChatMessage
import com.bunny.agybot.data.model.Conversation
import com.bunny.agybot.data.model.Entity
import com.bunny.agybot.data.model.NotificationSettings
import com.bunny.agybot.data.model.PermissionRequest
import com.bunny.agybot.data.model.RunStatusEvent

sealed interface AgySseEvent {
    data object Connected : AgySseEvent
    data class Disconnected(val error: String? = null) : AgySseEvent
    data object Ready : AgySseEvent
    data object Ping : AgySseEvent
    data class Superseded(val reason: String? = null) : AgySseEvent
    data class WithEventId(val id: String, val event: AgySseEvent?) : AgySseEvent
    data class ResyncRequired(val reason: String = "") : AgySseEvent
    data class ConversationCreated(val conversation: Conversation) : AgySseEvent
    data class ConversationUpdated(val conversation: Conversation) : AgySseEvent
    data class ConversationDeleted(
        val id: String,
        val entityId: String? = null,
        val replacementConversation: Conversation? = null,
    ) : AgySseEvent
    data class NotificationSettingsUpdated(val settings: NotificationSettings) : AgySseEvent
    data class RunStatus(val run: RunStatusEvent) : AgySseEvent
    data class MessageAdded(val threadId: String, val message: ChatMessage) : AgySseEvent
    data class MessageUpdated(val threadId: String, val message: ChatMessage) : AgySseEvent
    data class EntityUpdated(val entity: Entity) : AgySseEvent
    data class BotCreated(val entity: Entity) : AgySseEvent
    data class BotDeleted(val botId: String) : AgySseEvent
    data class ThreadCleared(val threadId: String, val entity: Entity? = null) : AgySseEvent
    data class PermissionRequested(val request: PermissionRequest) : AgySseEvent
    data class PermissionResolved(
        val id: String,
        val threadId: String,
        val runId: String? = null,
        val optionId: String? = null,
        val cancelled: Boolean = false,
    ) : AgySseEvent
}
