package com.bunny.agybot.state

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.bunny.agybot.data.model.BootstrapData
import com.bunny.agybot.data.model.ChatMessage
import com.bunny.agybot.data.model.ConnectionStatus
import com.bunny.agybot.data.model.Entity
import com.bunny.agybot.data.model.MessageAttachment
import com.bunny.agybot.data.model.RunStatusEvent
import com.bunny.agybot.data.model.ServerConfig
import com.bunny.agybot.data.model.ThemeMode
import com.bunny.agybot.data.network.AgyApiClient
import com.bunny.agybot.data.network.AgySseEvent
import com.bunny.agybot.data.network.buildAvatarUrl
import com.bunny.agybot.data.network.buildMediaUrl
import com.bunny.agybot.data.network.normalizeBaseUrl
import com.bunny.agybot.data.prefs.ServerPrefsStore
import java.util.UUID
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class ChatViewModel(
    private val prefs: ServerPrefsStore,
    private val api: AgyApiClient = AgyApiClient(),
) : ViewModel() {
    private val state = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = state.asStateFlow()

    private data class Draft(
        val text: String = "",
        val attachments: List<MessageAttachment> = emptyList(),
    )

    private val drafts = mutableMapOf<String, Draft>()
    private val runsById = mutableMapOf<String, RunStatusEvent>()
    private val clientId = "android-" + UUID.randomUUID()
    private val settingsMutex = Mutex()
    private var serverSession = SupervisorJob(viewModelScope.coroutineContext[Job])
    private var connectionJob: Job? = null
    private var healthCheckJob: Job? = null

    init {
        viewModelScope.launch {
            settingsMutex.withLock {
                try {
                    val config = prefs.config.first()
                    state.update { it.copy(serverConfig = config) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    showError(e, "Could not load server settings")
                }
                if (connectionJob == null) reconnect()
            }
        }
    }

    fun buildMediaUrl(path: String): String {
        val config = state.value.serverConfig
        return buildMediaUrl(config.serverUrl, path, config.apiToken)
    }

    fun buildAvatarUrl(avatarUrl: String): String {
        val config = state.value.serverConfig
        return buildAvatarUrl(config.serverUrl, avatarUrl, config.apiToken)
    }

    fun selectThread(threadId: String) {
        val entity = state.value.entities.firstOrNull { it.id == threadId } ?: return
        state.update { it.selecting(threadId) }
        markReadIfActive(entity)
    }

    fun updateComposerText(text: String) = updateDraft(state.value.activeThreadId) { it.copy(text = text) }

    fun sendMessage() {
        val current = state.value
        if (current.isUploadingAttachment) return
        submitMessage(current.composerText, current.pendingAttachments, consumeDraft = true)
    }

    fun sendQuickPrompt(prompt: String) = submitMessage(prompt, emptyList(), consumeDraft = false)

    private fun submitMessage(text: String, attachments: List<MessageAttachment>, consumeDraft: Boolean) {
        val current = state.value
        val cleanText = text.trim()
        if (current.isSending || (cleanText.isEmpty() && attachments.isEmpty())) return
        val threadId = current.activeEntity?.id ?: return
        val session = serverSession
        state.update { it.copy(isSending = true) }
        withServer("Could not send message") { config ->
            try {
                api.sendMessage(config, threadId, cleanText, attachments)
                if (consumeDraft && state.value.entities.any { it.id == threadId }) {
                    updateDraft(threadId) { draft ->
                        draft.copy(
                            text = if (draft.text == text) "" else draft.text,
                            attachments = draft.attachments.filterNot { it in attachments },
                        )
                    }
                }
            } finally {
                if (serverSession === session) state.update { it.copy(isSending = false) }
            }
        }
    }

    fun attachFile(name: String, mimeType: String, bytes: ByteArray) {
        val current = state.value
        val threadId = current.activeEntity?.id ?: return
        if (current.isUploadingAttachment || current.isSending) return
        if (current.pendingAttachments.size >= 5) {
            state.update { it.copy(snackbarMessage = "Maximum 5 attachments per message") }
            return
        }
        if (bytes.size !in 1..(8 * 1024 * 1024)) {
            state.update { it.copy(snackbarMessage = "Attachment must be between 1 byte and 8 MB") }
            return
        }
        val session = serverSession
        state.update { it.copy(isUploadingAttachment = true) }
        withServer("Could not upload attachment") { config ->
            try {
                val attachment = api.uploadAttachment(config, name, mimeType, bytes)
                if (state.value.entities.any { it.id == threadId }) {
                    updateDraft(threadId) { it.copy(attachments = it.attachments + attachment) }
                }
            } finally {
                if (serverSession === session) state.update { it.copy(isUploadingAttachment = false) }
            }
        }
    }

    fun removeAttachment(id: String) = updateDraft(state.value.activeThreadId) { draft ->
        draft.copy(attachments = draft.attachments.filterNot { it.id == id })
    }

    fun cancelActiveRun() {
        val runId = state.value.activeRun?.runId ?: return
        withServer("Could not stop generation") { api.cancelRun(it, runId) }
    }

    fun resolvePermission(permId: String, optionId: String?, cancelled: Boolean) {
        withServer("Could not resolve permission") { api.resolvePermission(it, permId, optionId, cancelled) }
    }

    fun switchModel(modelId: String) {
        val bot = state.value.activeEntity?.takeUnless { it.kind == "group" } ?: return
        withServer("Could not switch model") { api.updateBotModel(it, bot.id, modelId) }
    }

    fun createBot(name: String, role: String, model: String?) {
        withServer("Could not create bot") { api.createBot(it, name, role, model) }
    }

    fun deleteBot(botId: String) {
        withServer("Could not delete bot") { api.deleteBot(it, botId) }
    }

    fun clearActiveThread() {
        val threadId = state.value.activeEntity?.id ?: return
        withServer("Could not clear thread") { api.clearThread(it, threadId) }
    }

    fun resetActiveSession() {
        val bot = state.value.activeEntity?.takeUnless { it.kind == "group" } ?: return
        withServer("Could not reset session") { api.resetBotSession(it, bot.id) }
    }

    fun saveServerConfig(url: String, token: String, themeMode: ThemeMode) {
        saveSettings {
            val previous = state.value.serverConfig
            val next = previous.copy(serverUrl = normalizeBaseUrl(url), apiToken = token.trim(), themeMode = themeMode)
            prefs.save(next)
            if (previous.serverUrl != next.serverUrl || previous.apiToken != next.apiToken) {
                val previousSession = serverSession
                serverSession = SupervisorJob(viewModelScope.coroutineContext[Job])
                previousSession.cancel()
                drafts.clear()
                runsById.clear()
                state.update {
                    ChatUiState(
                        serverConfig = next,
                        healthCheckResult = it.healthCheckResult,
                        isTestingConnection = it.isTestingConnection,
                    )
                }
            } else {
                state.update { it.copy(serverConfig = next) }
            }
            reconnect()
        }
    }

    fun setThemeMode(themeMode: ThemeMode) {
        saveSettings {
            prefs.setThemeMode(themeMode)
            state.update { it.copy(serverConfig = it.serverConfig.copy(themeMode = themeMode)) }
        }
    }

    fun testConnection(url: String, token: String) {
        val config = state.value.serverConfig.copy(serverUrl = normalizeBaseUrl(url), apiToken = token.trim())
        healthCheckJob?.cancel()
        state.update { it.copy(isTestingConnection = true, healthCheckResult = null) }
        healthCheckJob = viewModelScope.launch {
            val result = api.checkHealth(config)
            state.update { it.copy(isTestingConnection = false, healthCheckResult = result) }
        }
    }

    fun reconnect() {
        connectionJob?.cancel()
        val config = state.value.serverConfig
        state.update {
            it.copy(connectionStatus = ConnectionStatus.CONNECTING, connectionError = null, isLoadingBootstrap = false)
        }
        connectionJob = viewModelScope.launch(serverSession) { connect(config) }
    }

    fun clearSnackbar() {
        state.update { it.copy(snackbarMessage = null) }
    }

    private suspend fun connect(config: ServerConfig) {
        var backoffMs = 1_000L
        while (coroutineContext.isActive) {
            var disconnectedError: String? = null
            var superseded: AgySseEvent.Superseded? = null
            try {
                coroutineScope {
                    var bootstrapJob: Job? = null
                    val pendingEvents = mutableListOf<AgySseEvent>()
                    try {
                        api.observeEvents(config, clientId)
                            .takeWhile { event ->
                                if (event is AgySseEvent.Superseded) superseded = event
                                event !is AgySseEvent.Superseded
                            }
                            .collect { event ->
                                when (event) {
                                    AgySseEvent.Connected -> {
                                        state.update { it.copy(isLoadingBootstrap = true) }
                                        // Keep receiving events while the snapshot is in flight.
                                        bootstrapJob = launch {
                                            applyBootstrap(api.fetchBootstrap(config))
                                            pendingEvents.forEach(::applyEvent)
                                            pendingEvents.clear()
                                        }
                                    }
                                    is AgySseEvent.Disconnected -> disconnectedError = event.error
                                    AgySseEvent.Ping -> backoffMs = 1_000L
                                    AgySseEvent.Ready -> Unit
                                    else -> {
                                        if (bootstrapJob?.isActive == true) pendingEvents.add(event)
                                        else applyEvent(event)
                                    }
                                }
                            }
                    } finally {
                        bootstrapJob?.cancel()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                disconnectedError = e.message ?: "Could not connect to server"
            }

            val replacement = superseded
            if (replacement != null) {
                state.update {
                    it.copy(
                        connectionStatus = ConnectionStatus.DISCONNECTED,
                        connectionError = if (replacement.reason == "max_clients") {
                            "The server reached its connection limit"
                        } else {
                            "This connection was replaced"
                        },
                        isLoadingBootstrap = false,
                    )
                }
                return
            }
            state.update {
                it.copy(
                    connectionStatus = if (disconnectedError == null) ConnectionStatus.DISCONNECTED else ConnectionStatus.ERROR,
                    connectionError = disconnectedError,
                    isLoadingBootstrap = false,
                )
            }
            delay(backoffMs)
            backoffMs = (backoffMs * 2).coerceAtMost(30_000L)
            state.update { it.copy(connectionStatus = ConnectionStatus.CONNECTING) }
        }
    }

    private fun applyBootstrap(snapshot: BootstrapData) {
        runsById.clear()
        snapshot.activeRuns.filter { it.active }.associateByTo(runsById) { it.runId }
        val entityIds = snapshot.entities.mapTo(mutableSetOf()) { it.id }
        drafts.keys.retainAll(entityIds)
        state.update {
            val threadId = it.activeThreadId.takeIf(entityIds::contains) ?: defaultThread(snapshot.entities)
            it.copy(
                entities = snapshot.entities,
                messagesByThread = snapshot.messagesByThread,
                activeRunsByThread = latestRunsByThread(),
                pendingPermissions = snapshot.pendingPermissions,
                acpAvailable = snapshot.acpAvailable,
                acpModels = snapshot.acpModels,
                connectionStatus = ConnectionStatus.CONNECTED,
                connectionError = null,
                isLoadingBootstrap = false,
            ).selecting(threadId)
        }
        state.value.activeEntity?.let(::markReadIfActive)
    }

    private fun applyEvent(event: AgySseEvent) {
        when (event) {
            is AgySseEvent.RunStatus -> {
                val run = event.run
                if (run.active) runsById[run.runId] = run else runsById.remove(run.runId)
                state.update { it.copy(activeRunsByThread = latestRunsByThread()) }
            }
            is AgySseEvent.MessageAdded -> updateMessage(event.threadId, event.message)
            is AgySseEvent.MessageUpdated -> updateMessage(event.threadId, event.message)
            is AgySseEvent.EntityUpdated -> updateEntity(event.entity)
            is AgySseEvent.BotCreated -> updateEntity(event.entity)
            is AgySseEvent.BotDeleted -> removeBot(event.botId)
            is AgySseEvent.ThreadCleared -> {
                runsById.values.removeAll { it.threadId == event.threadId }
                state.update {
                    it.copy(
                        messagesByThread = it.messagesByThread + (event.threadId to emptyList()),
                        activeRunsByThread = latestRunsByThread(),
                        pendingPermissions = it.pendingPermissions.filterNot { item -> item.threadId == event.threadId },
                    )
                }
                event.entity?.let(::updateEntity)
            }
            is AgySseEvent.PermissionRequested -> state.update {
                it.copy(pendingPermissions = it.pendingPermissions.upsert(event.request) { item -> item.id })
            }
            is AgySseEvent.PermissionResolved -> state.update {
                it.copy(pendingPermissions = it.pendingPermissions.filterNot { item -> item.id == event.id })
            }
            else -> Unit
        }
    }

    private fun updateMessage(threadId: String, message: ChatMessage) {
        state.update {
            val messages = it.messagesByThread[threadId].orEmpty().upsert(message) { item -> item.id }
            it.copy(messagesByThread = it.messagesByThread + (threadId to messages))
        }
    }

    private fun updateEntity(entity: Entity) {
        state.update { it.copy(entities = it.entities.upsert(entity) { item -> item.id }) }
        markReadIfActive(entity)
    }

    private fun removeBot(botId: String) {
        drafts.remove(botId)
        runsById.values.removeAll { it.threadId == botId }
        state.update {
            val entities = it.entities.filterNot { entity -> entity.id == botId }
            val selected = if (it.activeThreadId == botId) defaultThread(entities) else it.activeThreadId
            it.copy(
                entities = entities,
                messagesByThread = it.messagesByThread - botId,
                activeRunsByThread = latestRunsByThread(),
                pendingPermissions = it.pendingPermissions.filterNot { item -> item.threadId == botId },
            ).selecting(selected)
        }
        state.value.activeEntity?.let(::markReadIfActive)
    }

    private fun latestRunsByThread(): Map<String, RunStatusEvent> =
        runsById.values.sortedBy { it.startedAt ?: 0L }.associateBy { it.threadId }

    private fun defaultThread(entities: List<Entity>): String =
        entities.firstOrNull { it.id == "chief" }?.id ?: entities.firstOrNull()?.id ?: "chief"

    private fun ChatUiState.selecting(threadId: String): ChatUiState {
        val draft = drafts[threadId] ?: Draft()
        return copy(activeThreadId = threadId, composerText = draft.text, pendingAttachments = draft.attachments)
    }

    private fun updateDraft(threadId: String, update: (Draft) -> Draft) {
        val draft = update(drafts[threadId] ?: Draft())
        if (draft == Draft()) drafts.remove(threadId) else drafts[threadId] = draft
        state.update { if (it.activeThreadId == threadId) it.selecting(threadId) else it }
    }

    private fun markReadIfActive(entity: Entity) {
        if (entity.unread > 0 && state.value.activeThreadId == entity.id) {
            withServer("Could not mark thread as read") { api.markRead(it, entity.id) }
        }
    }

    private fun withServer(fallback: String, action: suspend (ServerConfig) -> Unit) {
        val config = state.value.serverConfig
        viewModelScope.launch(serverSession) { reportErrors(fallback) { action(config) } }
    }

    private fun saveSettings(action: suspend () -> Unit) {
        viewModelScope.launch {
            settingsMutex.withLock { reportErrors("Could not save settings", action) }
        }
    }

    private suspend fun reportErrors(fallback: String, action: suspend () -> Unit) {
        try {
            action()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            showError(e, fallback)
        }
    }

    private fun showError(error: Exception, fallback: String) {
        state.update { it.copy(snackbarMessage = error.message ?: fallback) }
    }

    private fun <T> List<T>.upsert(item: T, key: (T) -> String): List<T> {
        val index = indexOfFirst { key(it) == key(item) }
        if (index == -1) return this + item
        return toMutableList().apply { this[index] = item }
    }
}

class ChatViewModelFactory(context: Context) : ViewModelProvider.Factory {
    private val appContext = context.applicationContext

    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass == ChatViewModel::class.java) { "Unsupported ViewModel " + modelClass.name }
        @Suppress("UNCHECKED_CAST")
        return ChatViewModel(ServerPrefsStore(appContext)) as T
    }
}
