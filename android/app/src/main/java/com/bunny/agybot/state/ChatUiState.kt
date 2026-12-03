package com.bunny.agybot.state

import com.bunny.agybot.data.model.AcpModelOption
import com.bunny.agybot.data.model.ChatMessage
import com.bunny.agybot.data.model.ConnectionStatus
import com.bunny.agybot.data.model.Entity
import com.bunny.agybot.data.model.HealthResult
import com.bunny.agybot.data.model.MessageAttachment
import com.bunny.agybot.data.model.PermissionRequest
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
) {
    val activeEntity: Entity? get() = entities.firstOrNull { it.id == activeThreadId }
    val activeMessages: List<ChatMessage> get() = messagesByThread[activeThreadId].orEmpty()
    val activeRun: RunStatusEvent? get() = activeRunsByThread[activeThreadId]
    val activePermissions: List<PermissionRequest> get() = pendingPermissions.filter { it.threadId == activeThreadId }
    val totalOtherUnread: Int get() = entities.sumOf { if (it.id == activeThreadId) 0 else it.unread }
}
