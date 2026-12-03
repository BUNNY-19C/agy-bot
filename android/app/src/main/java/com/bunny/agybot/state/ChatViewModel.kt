package com.bunny.agybot.state

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.bunny.agybot.data.model.BootstrapData
import com.bunny.agybot.data.model.ChatMessage
import com.bunny.agybot.data.model.ConnectionStatus
import com.bunny.agybot.data.model.Conversation
import com.bunny.agybot.data.model.Entity
import com.bunny.agybot.data.model.MessageAttachment
import com.bunny.agybot.data.model.RunStatusEvent
import com.bunny.agybot.data.model.ServerConfig
import com.bunny.agybot.data.model.ThemeMode
import com.bunny.agybot.data.model.toDefaultConversation
import com.bunny.agybot.data.network.AgyApiClient
import com.bunny.agybot.data.network.AgySseEvent
import com.bunny.agybot.data.network.buildAvatarUrl
import com.bunny.agybot.data.network.buildMediaUrl
import com.bunny.agybot.data.network.normalizeBaseUrl
import com.bunny.agybot.data.prefs.ServerPrefsStore
import java.util.UUID
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val conversationOrder = compareByDescending<Conversation> { it.pinned }
    .thenByDescending { it.lastActivityAt }
    .thenByDescending { it.createdAt }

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

    private data class MessageLoad(val job: Job, val older: Boolean)

    private val drafts = mutableMapOf<String, Draft>()
    private val runsById = mutableMapOf<String, RunStatusEvent>()
    private val messageLoads = mutableMapOf<String, MessageLoad>()
    private val clientId = "android-" + UUID.randomUUID()
    private val settingsMutex = Mutex()
    private val notificationSettingsMutex = Mutex()
    private var serverSession = SupervisorJob(viewModelScope.coroutineContext[Job])
    private var connectionJob: Job? = null
    private var healthCheckJob: Job? = null
    private var lastEventId: String? = null
    private var isV2 = false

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
        val current = state.value
        val conversation = current.conversations.firstOrNull { it.id == threadId }
            ?: current.conversations.firstOrNull { it.entityId == threadId }
        if (conversation != null) {
            selectConversation(conversation.id)
        } else if (isV2 && current.entities.any { it.id == threadId }) {
            withServer("Could not load conversations") { config ->
                val conversations = api.fetchConversations(config, entityId = threadId)
                conversations.forEach(::upsertConversation)
                if (state.value.activeConversationId == current.activeConversationId) {
                    val selected = conversations.firstOrNull { it.isDefault } ?: conversations.firstOrNull()
                    selected?.let { selectConversation(it.id) }
                }
            }
        }
    }

    fun selectConversation(conversationId: String) {
        val conversation = state.value.conversations.firstOrNull { it.id == conversationId } ?: return
        state.update { it.selecting(conversationId) }
        markActiveRead(conversation, force = true)
        loadFirstPage(conversationId)
    }

    fun createNewConversation(entityId: String? = null, title: String? = null) {
        val target = entityId ?: state.value.activeEntity?.id ?: return
        withServer("Could not create conversation") { config ->
            val conversation = api.createConversation(config, target, title)
            upsertConversation(conversation)
            state.update {
                it.copy(loadedConversations = it.loadedConversations + conversation.id)
            }
            selectConversation(conversation.id)
        }
    }

    fun renameConversation(conversationId: String, title: String) {
        withServer("Could not rename conversation") {
            upsertConversation(api.updateConversation(it, conversationId, title = title))
        }
    }

    fun togglePinConversation(conversationId: String) {
        val conversation = state.value.conversations.firstOrNull { it.id == conversationId } ?: return
        withServer("Could not change conversation pin") {
            upsertConversation(api.updateConversation(it, conversationId, pinned = !conversation.pinned))
        }
    }

    fun deleteConversation(conversationId: String) {
        withServer("Could not delete conversation") {
            val result = api.deleteConversation(it, conversationId)
            removeConversations(setOf(result.deletedId), replacement = result.replacementConversation)
        }
    }

    fun loadMoreMessages() {
        val current = state.value
        if (!current.canLoadMoreMessages) return
        val id = current.activeConversationId
        loadMessagePage(id, current.nextCursorByConversation[id] ?: return)
    }

    fun loadNotificationSettings() {
        withServer("Could not load notification settings") { config ->
            notificationSettingsMutex.withLock {
                val settings = api.fetchNotificationSettings(config)
                state.update { it.copy(notificationSettings = settings) }
            }
        }
    }

    fun saveNotificationSettings(ntfyUrl: String?, barkUrl: String?, webhookUrl: String?, minRunMs: Long?) {
        if (state.value.isSavingNotifications) return
        val session = serverSession
        state.update { it.copy(isSavingNotifications = true) }
        withServer("Could not save notification settings") { config ->
            try {
                notificationSettingsMutex.withLock {
                    val settings = api.updateNotificationSettings(config, ntfyUrl, barkUrl, webhookUrl, minRunMs)
                    state.update { it.copy(notificationSettings = settings) }
                }
            } finally {
                if (serverSession === session) state.update { it.copy(isSavingNotifications = false) }
            }
        }
    }

    fun updateComposerText(text: String) = updateDraft(state.value.activeConversationId) { it.copy(text = text) }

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
        val conversation = current.activeConversation ?: return
        val threadId = conversation.id
        val session = serverSession
        state.update { it.copy(isSending = true) }
        withServer("Could not send message") { config ->
            try {
                val result = api.sendConversationMessage(config, threadId, cleanText, attachments)
                result.conversation?.takeIf { result.cleared }?.let(::applyClearResult)
                if (consumeDraft && stillHasConversation(conversation)) {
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
        val conversation = current.activeConversation ?: return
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
                if (stillHasConversation(conversation)) {
                    updateDraft(conversation.id) { it.copy(attachments = it.attachments + attachment) }
                }
            } finally {
                if (serverSession === session) state.update { it.copy(isUploadingAttachment = false) }
            }
        }
    }

    fun removeAttachment(id: String) = updateDraft(state.value.activeConversationId) { draft ->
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
        withServer("Could not switch model") {
            val updated = api.updateBotModel(it, bot.id, modelId)
            if (state.value.entities.any { entity -> entity.id == bot.id }) updateEntity(updated)
        }
    }

    fun createBot(name: String, role: String, model: String?) {
        withServer("Could not create bot") { api.createBot(it, name, role, model) }
    }

    fun deleteBot(botId: String) {
        withServer("Could not delete bot") { api.deleteBot(it, botId) }
    }

    fun clearActiveThread() {
        val conversation = state.value.activeConversation ?: return
        val v2 = isV2
        withServer("Could not clear thread") {
            if (v2) {
                applyClearResult(api.clearConversation(it, conversation.id))
            } else {
                api.clearThread(it, conversation.id)?.let(::updateEntity)
            }
        }
    }

    fun resetActiveSession() {
        val conversation = state.value.activeConversation ?: return
        if (isV2) {
            withServer("Could not reset session") { upsertConversation(api.resetConversation(it, conversation.id)) }
        } else {
            state.value.activeEntity?.takeUnless { it.kind == "group" } ?: return
            withServer("Could not reset session") { updateEntity(api.resetBotSession(it, conversation.id)) }
        }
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
                messageLoads.clear()
                lastEventId = null
                isV2 = false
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
                api.observeEvents(config, clientId, lastEventId).firstOrNull { frame ->
                    val event = if (frame is AgySseEvent.WithEventId) frame.event else frame
                    when (event) {
                        AgySseEvent.Connected -> {
                            if (lastEventId == null) refreshBootstrap(config)
                            else state.value.activeConversation?.let { loadFirstPage(it.id) }
                            state.update {
                                it.copy(connectionStatus = ConnectionStatus.CONNECTED, connectionError = null)
                            }
                        }
                        is AgySseEvent.Disconnected -> disconnectedError = event.error
                        is AgySseEvent.Superseded -> superseded = event
                        is AgySseEvent.ResyncRequired -> {
                            lastEventId = null
                            refreshBootstrap(config)
                        }
                        AgySseEvent.Ping -> backoffMs = 1_000L
                        AgySseEvent.Ready -> Unit
                        else -> {
                            if (frame is AgySseEvent.WithEventId) {
                                if (alreadyApplied(frame.id)) return@firstOrNull false
                            }
                            event?.let(::applyEvent)
                            if (frame is AgySseEvent.WithEventId) lastEventId = frame.id
                        }
                    }
                    event is AgySseEvent.Superseded || event is AgySseEvent.Disconnected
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

    private suspend fun refreshBootstrap(config: ServerConfig) {
        state.update { it.copy(isLoadingBootstrap = true) }
        val snapshot = api.fetchBootstrap(config)
        applyBootstrap(snapshot)
        lastEventId = snapshot.latestEventId
        val active = state.value.activeConversation ?: return
        loadFirstPage(active.id)
        markActiveRead(active)
    }

    private fun alreadyApplied(id: String): Boolean {
        val cursor = lastEventId ?: return false
        if (id == cursor) return true
        // The stream is open during bootstrap, so its buffer can include events covered by the snapshot.
        if (id.substringBeforeLast(':') != cursor.substringBeforeLast(':')) return false
        val sequence = id.substringAfterLast(':').toLongOrNull() ?: return false
        val applied = cursor.substringAfterLast(':').toLongOrNull() ?: return false
        return sequence <= applied
    }

    private fun applyBootstrap(snapshot: BootstrapData) {
        isV2 = snapshot.isV2
        val loads = messageLoads.values.toList()
        messageLoads.clear()
        loads.forEach { it.job.cancel() }
        runsById.clear()
        snapshot.activeRuns.filter { it.active }.associateByTo(runsById) { it.runId }
        val conversations = snapshot.conversations.sortedWith(conversationOrder)
        val ids = conversations.mapTo(mutableSetOf()) { it.id }
        drafts.keys.retainAll(ids)
        state.update {
            val id = it.activeConversationId.takeIf(ids::contains) ?: defaultConversationId(conversations)
            it.copy(
                entities = snapshot.entities,
                conversations = conversations,
                messagesByThread = snapshot.messagesByThread,
                loadedConversations = snapshot.messagesByThread.keys,
                hasMoreByConversation = emptyMap(),
                nextCursorByConversation = emptyMap(),
                activeRunsByThread = latestRunsByThread(),
                pendingPermissions = snapshot.pendingPermissions,
                acpAvailable = snapshot.acpAvailable,
                acpModels = snapshot.acpModels,
                notificationSettings = snapshot.notifications,
                connectionStatus = ConnectionStatus.CONNECTED,
                connectionError = null,
                isLoadingBootstrap = false,
            ).selecting(id)
        }
    }

    private fun loadFirstPage(conversationId: String) {
        if (conversationId !in state.value.loadedConversations) loadMessagePage(conversationId)
    }

    private fun loadMessagePage(conversationId: String, before: String? = null) {
        if (conversationId in messageLoads) return
        val config = state.value.serverConfig
        val job = viewModelScope.launch(serverSession, start = CoroutineStart.LAZY) {
            try {
                reportErrors("Could not load messages") {
                    val page = api.fetchConversationMessages(config, conversationId, limit = 50, before = before)
                    state.update {
                        val cached = it.messagesByThread[conversationId].orEmpty()
                        val cachedById = cached.associateBy { message -> message.id }
                        val fromPage = page.messages.map { message -> cachedById[message.id] ?: message }
                        val messages = (fromPage + cached).distinctBy { message -> message.id }
                        it.copy(
                            messagesByThread = it.messagesByThread + (conversationId to messages),
                            loadedConversations = it.loadedConversations + conversationId,
                            hasMoreByConversation = it.hasMoreByConversation + (conversationId to page.hasMore),
                            nextCursorByConversation = it.nextCursorByConversation + (conversationId to page.nextCursor),
                        )
                    }
                }
            } finally {
                if (messageLoads[conversationId]?.job === coroutineContext[Job]) {
                    messageLoads.remove(conversationId)
                    state.update { it.withMessageLoading() }
                }
            }
        }
        messageLoads[conversationId] = MessageLoad(job, older = before != null)
        state.update { it.withMessageLoading() }
        job.start()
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
            is AgySseEvent.EntityUpdated -> {
                updateEntity(event.entity)
                if (!isV2) state.value.activeConversation?.let { markActiveRead(it) }
            }
            is AgySseEvent.BotCreated -> updateEntity(event.entity)
            is AgySseEvent.BotDeleted -> removeBot(event.botId)
            is AgySseEvent.ConversationCreated -> upsertConversation(event.conversation)
            is AgySseEvent.ConversationUpdated -> {
                upsertConversation(event.conversation)
                state.value.activeConversation?.takeIf { it.id == event.conversation.id }
                    ?.let { markActiveRead(it) }
            }
            is AgySseEvent.ConversationDeleted ->
                removeConversations(setOf(event.id), replacement = event.replacementConversation)
            is AgySseEvent.NotificationSettingsUpdated ->
                state.update { it.copy(notificationSettings = event.settings) }
            is AgySseEvent.ThreadCleared -> {
                if (state.value.conversations.any { it.id == event.threadId }) clearMessages(event.threadId)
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
        state.update {
            it.copy(
                entities = it.entities.upsert(entity) { item -> item.id },
                conversations = if (isV2) it.conversations else {
                    it.conversations.upsert(entity.toDefaultConversation()) { item -> item.id }
                        .sortedWith(conversationOrder)
                },
            )
        }
    }

    private fun upsertConversation(conversation: Conversation) {
        state.update {
            val previous = it.conversations.firstOrNull { item -> item.id == conversation.id }
            if (previous != null && (previous.revision > conversation.revision ||
                    (previous.revision == conversation.revision && previous.updatedAt > conversation.updatedAt))) {
                return@update it
            }
            it.copy(conversations = it.conversations.upsert(conversation) { item -> item.id }.sortedWith(conversationOrder))
        }
    }

    private fun stillHasConversation(conversation: Conversation): Boolean =
        state.value.conversations.any { it.id == conversation.id && it.createdAt == conversation.createdAt }

    private fun applyClearResult(conversation: Conversation) {
        val previous = state.value.conversations.firstOrNull { it.id == conversation.id } ?: return
        if (previous.revision >= conversation.revision) return
        clearMessages(conversation.id)
        upsertConversation(conversation)
    }

    private fun clearMessages(conversationId: String) {
        messageLoads.remove(conversationId)?.job?.cancel()
        runsById.values.removeAll { it.threadId == conversationId }
        state.update {
            it.copy(
                messagesByThread = it.messagesByThread + (conversationId to emptyList()),
                loadedConversations = it.loadedConversations + conversationId,
                hasMoreByConversation = it.hasMoreByConversation - conversationId,
                nextCursorByConversation = it.nextCursorByConversation - conversationId,
                activeRunsByThread = latestRunsByThread(),
                pendingPermissions = it.pendingPermissions.filterNot { item -> item.threadId == conversationId },
            ).withMessageLoading()
        }
    }

    private fun removeBot(botId: String) {
        val conversations = state.value.conversations.filter { it.entityId == botId }
        removeConversations(conversations.mapTo(mutableSetOf(botId)) { it.id }, removedEntityId = botId)
    }

    private fun removeConversations(
        ids: Set<String>,
        replacement: Conversation? = null,
        removedEntityId: String? = null,
    ) {
        val current = state.value
        val existingReplacement = current.conversations.firstOrNull { it.id == replacement?.id }
        if (replacement != null && replacement.id in ids &&
            existingReplacement != null && existingReplacement.revision >= replacement.revision) return
        val selectedWasRemoved = current.activeConversationId in ids
        drafts.keys.removeAll(ids)
        ids.forEach { messageLoads.remove(it)?.job?.cancel() }
        runsById.values.removeAll { it.threadId in ids }
        state.update {
            val remaining = it.conversations.filterNot { item -> item.id in ids }
            val addReplacement = replacement?.takeUnless { item -> remaining.any { entry -> entry.id == item.id } }
            val conversations = (remaining + listOfNotNull(addReplacement)).sortedWith(conversationOrder)
            val selected = if (selectedWasRemoved) {
                replacement?.id ?: conversations.firstOrNull()?.id ?: "chief"
            } else {
                it.activeConversationId
            }
            it.copy(
                entities = it.entities.filterNot { entity -> entity.id == removedEntityId },
                conversations = conversations,
                messagesByThread = it.messagesByThread - ids,
                loadedConversations = (it.loadedConversations - ids) + listOfNotNull(addReplacement?.id),
                hasMoreByConversation = it.hasMoreByConversation - ids,
                nextCursorByConversation = it.nextCursorByConversation - ids,
                activeRunsByThread = latestRunsByThread(),
                pendingPermissions = it.pendingPermissions.filterNot { item -> item.threadId in ids },
            ).selecting(selected)
        }
        if (selectedWasRemoved) state.value.activeConversation?.let {
            loadFirstPage(it.id)
            markActiveRead(it)
        }
    }

    private fun latestRunsByThread(): Map<String, RunStatusEvent> =
        runsById.values.sortedBy { it.startedAt ?: 0L }.associateBy { it.threadId }

    private fun defaultConversationId(conversations: List<Conversation>): String =
        conversations.firstOrNull { it.id == "chief" }?.id ?: conversations.firstOrNull()?.id ?: "chief"

    private fun ChatUiState.selecting(threadId: String): ChatUiState {
        val draft = drafts[threadId] ?: Draft()
        return copy(
            activeThreadId = threadId,
            activeConversationId = threadId,
            composerText = draft.text,
            pendingAttachments = draft.attachments,
        ).withMessageLoading()
    }

    private fun ChatUiState.withMessageLoading(): ChatUiState {
        val load = messageLoads[activeConversationId]
        return copy(
            isLoadingMessages = load?.older == false,
            isLoadingMoreMessages = load?.older == true,
        )
    }

    private fun updateDraft(threadId: String, update: (Draft) -> Draft) {
        val draft = update(drafts[threadId] ?: Draft())
        if (draft == Draft()) drafts.remove(threadId) else drafts[threadId] = draft
        state.update { if (it.activeConversationId == threadId) it.selecting(threadId) else it }
    }

    private fun markActiveRead(conversation: Conversation, force: Boolean = false) {
        if ((!force && conversation.unread <= 0) || state.value.activeConversationId != conversation.id) return
        val v2 = isV2
        withServer("Could not mark conversation as read") {
            if (v2) {
                val updated = api.markConversationRead(it, conversation.id)
                if (stillHasConversation(conversation)) upsertConversation(updated)
            } else {
                api.markRead(it, conversation.id)?.let(::updateEntity)
            }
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
