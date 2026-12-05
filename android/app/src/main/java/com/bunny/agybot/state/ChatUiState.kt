package com.bunny.agybot.state

import com.bunny.agybot.data.model.AcpModelOption
import com.bunny.agybot.data.model.ChatMessage
import com.bunny.agybot.data.model.ConnectionStatus
import com.bunny.agybot.data.model.Conversation
import com.bunny.agybot.data.model.Entity
import com.bunny.agybot.data.model.HealthResult
import com.bunny.agybot.data.model.LocalLlmSettings
import com.bunny.agybot.data.model.LocalModelOption
import com.bunny.agybot.data.model.MessageAttachment
import com.bunny.agybot.data.model.NotificationSettings
import com.bunny.agybot.data.model.PermissionRequest
import com.bunny.agybot.data.model.RecentRunRecord
import com.bunny.agybot.data.model.RunStatusEvent
import com.bunny.agybot.data.model.ServerConfig

data class ChatUiState(
    val serverConfig: ServerConfig = ServerConfig(),
    val connectionStatus: ConnectionStatus = ConnectionStatus.DISCONNECTED,
    val connectionError: String? = null,
    val isLoadingBootstrap: Boolean = false,
    val entities: List<Entity> = emptyList(),
    val activeThreadId: String = "chief",
    val messagesByThread: Map<String, List<ChatMessage>> = emptyMap(),
    val activeRunsByThread: Map<String, RunStatusEvent> = emptyMap(),
    val pendingPermissions: List<PermissionRequest> = emptyList(),
    val acpModels: List<AcpModelOption> = emptyList(),
    val acpAvailable: Boolean = true,
    val composerText: String = "",
    val pendingAttachments: List<MessageAttachment> = emptyList(),
    val isUploadingAttachment: Boolean = false,
    val isSending: Boolean = false,
    val healthCheckResult: HealthResult? = null,
    val isTestingConnection: Boolean = false,
    val snackbarMessage: String? = null,
    val conversations: List<Conversation> = emptyList(),
    val activeConversationId: String = activeThreadId,
    val loadedConversations: Set<String> = emptySet(),
    val hasMoreByConversation: Map<String, Boolean> = emptyMap(),
    val nextCursorByConversation: Map<String, String?> = emptyMap(),
    val isLoadingMessages: Boolean = false,
    val isLoadingMoreMessages: Boolean = false,
    val notificationSettings: NotificationSettings? = null,
    val isSavingNotifications: Boolean = false,
    val localLlmSettings: LocalLlmSettings? = null,
    val localModels: List<LocalModelOption> = emptyList(),
    val isLoadingLocalLlm: Boolean = false,
    val isSavingLocalLlm: Boolean = false,
    val recentRuns: List<RecentRunRecord> = emptyList(),
    val isLoadingRecentRuns: Boolean = false,
    val remoteSearchResults: List<Conversation>? = null,
    val isSearchingRemote: Boolean = false,
    val isSavingBot: Boolean = false,
) {
    val activeConversation: Conversation? get() = conversations.firstOrNull { it.id == activeConversationId }
    val activeEntity: Entity? get() = activeConversation?.entityId?.let { id -> entities.firstOrNull { it.id == id } }
        ?: entities.firstOrNull { it.id == activeThreadId }
        ?: entities.firstOrNull()
    val activeMessages: List<ChatMessage> get() = messagesByThread[activeConversationId].orEmpty()
    val activeRun: RunStatusEvent? get() = activeRunsByThread[activeConversationId]
    val activePermissions: List<PermissionRequest> get() = pendingPermissions.filter { it.threadId == activeConversationId }
    val canLoadMoreMessages: Boolean get() = hasMoreByConversation[activeConversationId] == true &&
        !nextCursorByConversation[activeConversationId].isNullOrBlank()
    val totalOtherUnread: Int get() = if (conversations.isEmpty()) {
        entities.sumOf { if (it.id == activeConversationId) 0 else it.unread }
    } else {
        conversations.sumOf { if (it.id == activeConversationId) 0 else it.unread }
    }
}
