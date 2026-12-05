package com.bunny.agybot.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddComment
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.South
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bunny.agybot.data.model.ConnectionStatus
import com.bunny.agybot.data.model.Conversation
import com.bunny.agybot.data.model.Entity
import com.bunny.agybot.state.ChatViewModel
import com.bunny.agybot.ui.components.AgyDrawerContent
import com.bunny.agybot.ui.components.AssistantMessageRow
import com.bunny.agybot.ui.components.BotProfileEditorSheet
import com.bunny.agybot.ui.components.ConfirmActionDialog
import com.bunny.agybot.ui.components.CreateBotDialog
import com.bunny.agybot.ui.components.CreateGroupDialog
import com.bunny.agybot.ui.components.EmptyWelcomeStage
import com.bunny.agybot.ui.components.FloatingComposer
import com.bunny.agybot.ui.components.ImageLightboxDialog
import com.bunny.agybot.ui.components.LiveRunStreamCard
import com.bunny.agybot.ui.components.ModelAndThreadSheet
import com.bunny.agybot.ui.components.PermissionApprovalCard
import com.bunny.agybot.ui.components.RecentRunsSheet
import com.bunny.agybot.ui.components.RenameConversationDialog
import com.bunny.agybot.ui.components.ServerSettingsSheet
import com.bunny.agybot.ui.components.UserMessageRow
import com.bunny.agybot.ui.components.shortModelLabel
import com.bunny.agybot.ui.theme.AgyTheme
import com.bunny.agybot.ui.theme.LocalAgyColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface PendingDestructiveAction {
    data object ClearThread : PendingDestructiveAction
    data class DeleteConversation(val conversation: Conversation) : PendingDestructiveAction
    data class DeleteBot(val entity: Entity) : PendingDestructiveAction
}

@Composable
fun AgyAppRoot(viewModel: ChatViewModel) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    AgyTheme(themeMode = uiState.serverConfig.themeMode) {
        AgyMainShell(viewModel = viewModel)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AgyMainShell(viewModel: ChatViewModel) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = LocalAgyColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val haptic = LocalHapticFeedback.current

    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val listState = rememberLazyListState()
    val snackbarHostState = remember { SnackbarHostState() }

    var showModelSheet by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showCreateBotDialog by remember { mutableStateOf(false) }
    var showCreateGroupDialog by remember { mutableStateOf(false) }
    var showRecentRunsSheet by remember { mutableStateOf(false) }
    var editingBotId by remember { mutableStateOf<String?>(null) }
    var renamingConversation by remember { mutableStateOf<Conversation?>(null) }
    var pendingConfirm by remember { mutableStateOf<PendingDestructiveAction?>(null) }
    var lightboxUrl by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(uiState.snackbarMessage) {
        val msg = uiState.snackbarMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    // Dismiss keyboard naturally when user drags the conversation list
    val dismissKeyboardOnScroll = remember(focusManager, keyboard) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && kotlin.math.abs(available.y) > 8f) {
                    focusManager.clearFocus()
                    keyboard?.hide()
                }
                return Offset.Zero
            }
        }
    }

    fun handlePickedUri(uri: Uri?) {
        if (uri == null) return
        scope.launch {
            val payload = withContext(Dispatchers.IO) { readUriBytes(context, uri) }
            if (payload != null) {
                viewModel.attachFile(payload.name, payload.mimeType, payload.bytes)
            }
        }
    }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
        onResult = ::handlePickedUri,
    )
    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = ::handlePickedUri,
    )
    val avatarPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
        onResult = { uri ->
            val targetBotId = editingBotId
            if (uri != null && !targetBotId.isNullOrBlank()) {
                scope.launch {
                    val payload = withContext(Dispatchers.IO) { readUriBytes(context, uri) }
                    if (payload != null) {
                        viewModel.uploadBotAvatar(targetBotId, payload.mimeType, payload.bytes)
                    }
                }
            }
        },
    )
    val speechLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
        onResult = { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val spoken = result.data
                    ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()
                if (spoken.isNotBlank()) {
                    val existing = uiState.composerText
                    val merged = if (existing.isBlank()) spoken else "$existing $spoken"
                    viewModel.updateComposerText(merged)
                }
            }
        },
    )

    fun launchVoiceInput() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "请说出你的问题…")
        }
        try {
            speechLauncher.launch(intent)
        } catch (_: ActivityNotFoundException) {
            scope.launch { snackbarHostState.showSnackbar("当前设备未安装系统语音识别服务") }
        }
    }

    val messages = uiState.activeMessages
    val activeRun = uiState.activeRun
    val activeEntity = uiState.activeEntity
    val activeConversation = uiState.activeConversation
    val entitiesById = remember(uiState.entities) { uiState.entities.associateBy { it.id } }

    // Cross-conversation pending permission alert
    val otherPendingPermission = remember(uiState.pendingPermissions, uiState.activeConversationId) {
        uiState.pendingPermissions.firstOrNull { it.threadId != uiState.activeConversationId }
    }

    val isNearBottom by remember {
        derivedStateOf {
            val layout = listState.layoutInfo
            val lastVisible = layout.visibleItemsInfo.lastOrNull()?.index ?: 0
            layout.totalItemsCount == 0 || lastVisible >= (layout.totalItemsCount - 2)
        }
    }

    val lastMessageId = messages.lastOrNull()?.id
    LaunchedEffect(uiState.activeConversationId, lastMessageId, activeRun?.partialText?.length) {
        val loadMoreHeaderOffset = if (uiState.canLoadMoreMessages || uiState.isLoadingMoreMessages) 1 else 0
        val total = loadMoreHeaderOffset + messages.size + (if (activeRun != null) 1 else 0)
        if (total > 0 && isNearBottom) {
            listState.animateScrollToItem((total - 1).coerceAtLeast(0))
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            AgyDrawerContent(
                entities = uiState.entities,
                conversations = uiState.conversations,
                remoteSearchResults = uiState.remoteSearchResults,
                isSearchingRemote = uiState.isSearchingRemote,
                activeRunsCount = uiState.activeRunsByThread.size,
                activeConversationId = uiState.activeConversationId,
                activeEntityId = activeEntity?.id,
                serverConfig = uiState.serverConfig,
                connectionStatus = uiState.connectionStatus,
                avatarUrlBuilder = viewModel::buildAvatarUrl,
                onSearchRemote = viewModel::searchConversationsRemote,
                onSelectConversation = { id ->
                    viewModel.selectConversation(id)
                    scope.launch { drawerState.close() }
                },
                onCreateNewConversation = { entityId ->
                    viewModel.createNewConversation(entityId = entityId)
                    scope.launch { drawerState.close() }
                },
                onRenameConversation = { conv ->
                    renamingConversation = conv
                },
                onTogglePinConversation = viewModel::togglePinConversation,
                onRequestDeleteConversation = { conv ->
                    pendingConfirm = PendingDestructiveAction.DeleteConversation(conv)
                },
                onOpenCreateBot = {
                    scope.launch { drawerState.close() }
                    showCreateBotDialog = true
                },
                onOpenCreateGroup = {
                    scope.launch { drawerState.close() }
                    showCreateGroupDialog = true
                },
                onOpenRecentRuns = {
                    scope.launch { drawerState.close() }
                    showRecentRunsSheet = true
                },
                onOpenSettings = {
                    scope.launch { drawerState.close() }
                    showSettingsSheet = true
                },
            )
        },
    ) {
        Scaffold(
            containerColor = colors.canvas,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    GrokMinimalTopBar(
                        activeEntity = activeEntity,
                        activeConversation = activeConversation,
                        connectionStatus = uiState.connectionStatus,
                        isRunning = activeRun != null,
                        totalOtherUnread = uiState.totalOtherUnread,
                        onOpenDrawer = {
                            focusManager.clearFocus()
                            keyboard?.hide()
                            scope.launch { drawerState.open() }
                        },
                        onOpenModelSheet = {
                            focusManager.clearFocus()
                            keyboard?.hide()
                            showModelSheet = true
                        },
                        onNewConversation = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.createNewConversation()
                        },
                        onOpenSettings = {
                            focusManager.clearFocus()
                            keyboard?.hide()
                            showSettingsSheet = true
                        },
                    )

                    // Slim non-intrusive offline banner with 1-tap reconnect
                    AnimatedVisibility(
                        visible = (uiState.connectionStatus == ConnectionStatus.ERROR ||
                            uiState.connectionStatus == ConnectionStatus.DISCONNECTED) && messages.isNotEmpty(),
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 4.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.errorBg)
                                .border(1.dp, colors.statusError.copy(alpha = 0.3f), RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.WifiOff,
                                contentDescription = null,
                                tint = colors.statusError,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = uiState.connectionError?.take(48) ?: "与服务端连接已断开",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.statusError,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(colors.statusError.copy(alpha = 0.18f))
                                    .clickable {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        viewModel.reconnect()
                                    }
                                    .padding(horizontal = 9.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = null,
                                    tint = colors.statusError,
                                    modifier = Modifier.size(12.dp),
                                )
                                Text(
                                    text = "重连",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.statusError,
                                )
                            }
                        }
                    }

                    // Cross-conversation pending permission alert pill
                    AnimatedVisibility(
                        visible = otherPendingPermission != null,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut(),
                    ) {
                        val perm = otherPendingPermission
                        if (perm != null) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 4.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(colors.surfaceElevated)
                                    .border(1.dp, colors.statusWorking.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                                    .clickable {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        viewModel.selectConversation(perm.threadId)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Security,
                                    contentDescription = null,
                                    tint = colors.statusWorking,
                                    modifier = Modifier.size(15.dp),
                                )
                                Text(
                                    text = "「${perm.botName?.ifBlank { "助手" } ?: "助手"}」在另一对话等待工具审批",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = "前往处理 →",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.statusWorking,
                                )
                            }
                        }
                    }
                }
            },
            bottomBar = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    val permissions = uiState.activePermissions
                    if (permissions.isNotEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            permissions.forEach { perm ->
                                PermissionApprovalCard(
                                    permission = perm,
                                    onDecision = { optionId, cancelled ->
                                        viewModel.resolvePermission(perm.id, optionId, cancelled)
                                    },
                                )
                            }
                        }
                    }

                    FloatingComposer(
                        text = uiState.composerText,
                        placeholder = "向 ${activeEntity?.name?.ifBlank { "Chief" } ?: "Chief"} 提问…",
                        attachments = uiState.pendingAttachments,
                        isUploading = uiState.isUploadingAttachment,
                        isSending = uiState.isSending,
                        isRunning = activeRun != null,
                        mediaUrlBuilder = viewModel::buildMediaUrl,
                        onTextChange = viewModel::updateComposerText,
                        onSend = viewModel::sendMessage,
                        onCancelRun = viewModel::cancelActiveRun,
                        onVoiceInput = ::launchVoiceInput,
                        onPickImage = {
                            imagePicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        onPickFile = { filePicker.launch(arrayOf("*/*")) },
                        onRemoveAttachment = viewModel::removeAttachment,
                    )
                }
            },
        ) { innerPadding ->
            PullToRefreshBox(
                isRefreshing = uiState.isLoadingBootstrap,
                onRefresh = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    viewModel.reconnect()
                },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                when {
                    uiState.isLoadingMessages && messages.isEmpty() && activeRun == null -> {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = colors.textSecondary,
                                modifier = Modifier.size(24.dp),
                            )
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = "加载对话…",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted,
                            )
                        }
                    }

                    messages.isEmpty() && activeRun == null -> {
                        EmptyWelcomeStage(
                            activeEntity = activeEntity,
                            connectionStatus = uiState.connectionStatus,
                            onQuickPrompt = viewModel::sendQuickPrompt,
                            onOpenSettings = { showSettingsSheet = true },
                            modifier = Modifier
                                .fillMaxSize()
                                .clickable(
                                    indication = null,
                                    interactionSource = remember { MutableInteractionSource() },
                                ) {
                                    focusManager.clearFocus()
                                    keyboard?.hide()
                                },
                        )
                    }

                    else -> {
                        val lastAssistantIdx = remember(messages) {
                            messages.indexOfLast { it.role != "user" && it.type != "routing_trace" }
                        }

                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxSize()
                                .nestedScroll(dismissKeyboardOnScroll),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(18.dp),
                        ) {
                            if (uiState.canLoadMoreMessages || uiState.isLoadingMoreMessages) {
                                item(key = "load_older_header") {
                                    Box(
                                        modifier = Modifier.fillMaxWidth(),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(colors.surface)
                                                .border(1.dp, colors.borderSubtle, RoundedCornerShape(999.dp))
                                                .clickable(enabled = !uiState.isLoadingMoreMessages) {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    viewModel.loadMoreMessages()
                                                }
                                                .padding(horizontal = 14.dp, vertical = 7.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            if (uiState.isLoadingMoreMessages) {
                                                CircularProgressIndicator(
                                                    strokeWidth = 1.8.dp,
                                                    color = colors.textSecondary,
                                                    modifier = Modifier.size(13.dp),
                                                )
                                                Text(
                                                    text = "正在加载更早消息…",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = colors.textSecondary,
                                                )
                                            } else {
                                                Icon(
                                                    imageVector = Icons.Rounded.History,
                                                    contentDescription = null,
                                                    tint = colors.textSecondary,
                                                    modifier = Modifier.size(14.dp),
                                                )
                                                Text(
                                                    text = "加载更早的消息",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = colors.textSecondary,
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            itemsIndexed(
                                items = messages,
                                key = { _, msg -> msg.id.ifBlank { "${msg.createdAt}_${msg.text.hashCode()}" } },
                            ) { idx, msg ->
                                if (msg.role == "user") {
                                    UserMessageRow(
                                        message = msg,
                                        mediaUrlBuilder = viewModel::buildMediaUrl,
                                        onImageClick = { lightboxUrl = it },
                                        onReusePrompt = { promptText ->
                                            viewModel.updateComposerText(promptText)
                                        },
                                    )
                                } else {
                                    val sender = msg.senderId?.let { entitiesById[it]?.name } ?: activeEntity?.name
                                    val isGroup = activeEntity?.kind == "group"
                                    val prevUserPrompt = if (idx == lastAssistantIdx && activeRun == null) {
                                        messages.subList(0, idx).lastOrNull { it.role == "user" && it.text.isNotBlank() }?.text
                                    } else {
                                        null
                                    }
                                    AssistantMessageRow(
                                        message = msg,
                                        senderName = sender,
                                        showSenderHeader = isGroup || (msg.senderId != null && msg.senderId != activeEntity?.id),
                                        mediaUrlBuilder = viewModel::buildMediaUrl,
                                        onImageClick = { lightboxUrl = it },
                                        onRegenerate = prevUserPrompt?.let { prompt ->
                                            { viewModel.sendQuickPrompt(prompt) }
                                        },
                                        onResetSession = if (activeEntity?.kind != "group") viewModel::resetActiveSession else null,
                                    )
                                }
                            }

                            if (activeRun != null) {
                                item(key = "live_run_${activeRun.runId}") {
                                    LiveRunStreamCard(
                                        run = activeRun,
                                        mediaUrlBuilder = viewModel::buildMediaUrl,
                                        onImageClick = { lightboxUrl = it },
                                    )
                                }
                            }

                            item(key = "bottom_spacer") {
                                Spacer(Modifier.height(6.dp))
                            }
                        }

                        // Scroll-to-bottom floating button (with live dot when streaming below)
                        AnimatedVisibility(
                            visible = !isNearBottom && messages.isNotEmpty(),
                            enter = fadeIn(),
                            exit = fadeOut(),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 12.dp),
                        ) {
                            Box {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(colors.surfaceElevated)
                                        .border(1.dp, colors.border, CircleShape)
                                        .clickable {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            scope.launch {
                                                val header = if (uiState.canLoadMoreMessages || uiState.isLoadingMoreMessages) 1 else 0
                                                val lastIdx = (header + messages.size + (if (activeRun != null) 1 else 0) - 1)
                                                    .coerceAtLeast(0)
                                                listState.animateScrollToItem(lastIdx)
                                            }
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.South,
                                        contentDescription = "回到底部",
                                        tint = colors.textPrimary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                if (activeRun != null) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .size(9.dp)
                                            .clip(CircleShape)
                                            .background(colors.statusOnline)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showModelSheet) {
        ModelAndThreadSheet(
            activeEntity = activeEntity,
            activeConversation = activeConversation,
            acpModels = uiState.acpModels,
            localModels = uiState.localModels,
            onSwitchModel = viewModel::switchModel,
            onOpenEditBot = { bot -> editingBotId = bot.id },
            onRenameConversation = {
                if (activeConversation != null) {
                    renamingConversation = activeConversation
                }
            },
            onTogglePinConversation = {
                if (activeConversation != null) {
                    viewModel.togglePinConversation(activeConversation.id)
                }
            },
            onResetSession = viewModel::resetActiveSession,
            onRequestClearThread = {
                pendingConfirm = PendingDestructiveAction.ClearThread
            },
            onRequestDeleteConversation = activeConversation?.let { conv ->
                { pendingConfirm = PendingDestructiveAction.DeleteConversation(conv) }
            },
            onRequestDeleteBot = { entity ->
                pendingConfirm = PendingDestructiveAction.DeleteBot(entity)
            },
            onDismiss = { showModelSheet = false },
        )
    }

    val editingBot = editingBotId?.let { id -> entitiesById[id] }
    if (editingBot != null) {
        BotProfileEditorSheet(
            entity = editingBot,
            acpModels = uiState.acpModels,
            localModels = uiState.localModels,
            isSaving = uiState.isSavingBot,
            avatarUrlBuilder = viewModel::buildAvatarUrl,
            onLoadLocalModels = viewModel::loadLocalLlmSettings,
            onPickAvatar = {
                avatarPicker.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            },
            onSave = { name, role, tone, engine, model, sandbox ->
                viewModel.updateBotProfile(editingBot.id, name, role, tone, engine, model, sandbox)
            },
            onDismiss = { editingBotId = null },
        )
    }

    if (showRecentRunsSheet) {
        RecentRunsSheet(
            runs = uiState.recentRuns,
            entities = uiState.entities,
            isLoading = uiState.isLoadingRecentRuns,
            onRefresh = viewModel::loadRecentRuns,
            onJumpToThread = viewModel::selectConversation,
            onDismiss = { showRecentRunsSheet = false },
        )
    }

    if (showSettingsSheet) {
        ServerSettingsSheet(
            config = uiState.serverConfig,
            healthResult = uiState.healthCheckResult,
            isTesting = uiState.isTestingConnection,
            notificationSettings = uiState.notificationSettings,
            isSavingNotifications = uiState.isSavingNotifications,
            localLlmSettings = uiState.localLlmSettings,
            localModels = uiState.localModels,
            isLoadingLocalLlm = uiState.isLoadingLocalLlm,
            isSavingLocalLlm = uiState.isSavingLocalLlm,
            onLoadNotificationSettings = viewModel::loadNotificationSettings,
            onLoadLocalLlmSettings = viewModel::loadLocalLlmSettings,
            onTestConnection = viewModel::testConnection,
            onSaveServer = viewModel::saveServerConfig,
            onImportConnectConfig = viewModel::importConnectConfig,
            onExportConnectUri = viewModel::exportConnectUri,
            onSaveLocalLlmSettings = viewModel::saveLocalLlmSettings,
            onSaveNotifications = viewModel::saveNotificationSettings,
            onDismiss = { showSettingsSheet = false },
        )
    }

    if (showCreateBotDialog) {
        CreateBotDialog(
            onCreate = { name, role -> viewModel.createBot(name, role, null) },
            onDismiss = { showCreateBotDialog = false },
        )
    }

    if (showCreateGroupDialog) {
        CreateGroupDialog(
            entities = uiState.entities,
            onCreate = { name, members, subtitle -> viewModel.createGroup(name, members, subtitle) },
            onDismiss = { showCreateGroupDialog = false },
        )
    }

    val targetRename = renamingConversation
    if (targetRename != null) {
        RenameConversationDialog(
            currentTitle = targetRename.title,
            onConfirm = { newTitle -> viewModel.renameConversation(targetRename.id, newTitle) },
            onDismiss = { renamingConversation = null },
        )
    }

    when (val confirm = pendingConfirm) {
        PendingDestructiveAction.ClearThread -> {
            ConfirmActionDialog(
                title = "清空当前对话记录？",
                message = "将清空本对话内的所有消息并重置上下文，此操作不可撤销。",
                confirmLabel = "确认清空",
                onConfirm = viewModel::clearActiveThread,
                onDismiss = { pendingConfirm = null },
            )
        }
        is PendingDestructiveAction.DeleteConversation -> {
            val title = confirm.conversation.title.ifBlank { "此对话" }
            ConfirmActionDialog(
                title = "删除「$title」？",
                message = "删除后该对话的消息记录和上下文将一并移除。",
                confirmLabel = "删除",
                onConfirm = { viewModel.deleteConversation(confirm.conversation.id) },
                onDismiss = { pendingConfirm = null },
            )
        }
        is PendingDestructiveAction.DeleteBot -> {
            ConfirmActionDialog(
                title = "删除专员「${confirm.entity.name}」？",
                message = "将移除该专员及其关联对话记录。",
                confirmLabel = "删除专员",
                onConfirm = { viewModel.deleteBot(confirm.entity.id) },
                onDismiss = { pendingConfirm = null },
            )
        }
        null -> Unit
    }

    val previewUrl = lightboxUrl
    if (previewUrl != null) {
        ImageLightboxDialog(
            imageUrl = previewUrl,
            onDismiss = { lightboxUrl = null },
        )
    }
}

@Composable
private fun GrokMinimalTopBar(
    activeEntity: Entity?,
    activeConversation: Conversation?,
    connectionStatus: ConnectionStatus,
    isRunning: Boolean,
    totalOtherUnread: Int,
    onOpenDrawer: () -> Unit,
    onOpenModelSheet: () -> Unit,
    onNewConversation: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val colors = LocalAgyColors.current
    val statusColor = when {
        isRunning -> colors.statusWorking
        connectionStatus == ConnectionStatus.CONNECTED -> colors.statusOnline
        connectionStatus == ConnectionStatus.CONNECTING -> colors.statusWorking
        else -> colors.statusError
    }

    val entityName = activeEntity?.name?.ifBlank { "Chief" } ?: "Chief"
    val convTitle = activeConversation?.title?.trim().orEmpty()
    val hasDistinctTitle = convTitle.isNotEmpty() && !convTitle.equals(entityName, ignoreCase = true)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.canvas)
            .statusBarsPadding()
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Box {
            IconButton(onClick = onOpenDrawer) {
                Icon(
                    imageVector = Icons.Rounded.Menu,
                    contentDescription = "打开历史对话",
                    tint = colors.textPrimary,
                )
            }
            if (totalOtherUnread > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 10.dp, end = 10.dp)
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(colors.accent)
                )
            }
        }

        // Center Grok/ChatGPT pill with optional dual-line conversation title
        Row(
            modifier = Modifier
                .widthIn(max = 220.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(colors.surface)
                .border(1.dp, colors.borderSubtle, RoundedCornerShape(999.dp))
                .clickable(onClick = onOpenModelSheet)
                .padding(horizontal = 13.dp, vertical = if (hasDistinctTitle) 5.dp else 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(statusColor)
            )

            if (hasDistinctTitle) {
                Column(
                    modifier = Modifier.weight(1f, fill = false),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = convTitle,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (activeEntity?.kind != "group") {
                            "$entityName · ${shortModelLabel(activeEntity?.model.orEmpty())}"
                        } else {
                            entityName
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Text(
                    text = entityName,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (activeEntity?.kind != "group") {
                    Text(
                        text = shortModelLabel(activeEntity?.model.orEmpty()),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textMuted,
                        maxLines = 1,
                    )
                }
            }

            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = "切换模型或会话操作",
                tint = colors.textMuted,
                modifier = Modifier.size(16.dp),
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onNewConversation) {
                Icon(
                    imageVector = Icons.Rounded.AddComment,
                    contentDescription = "新建独立对话",
                    tint = colors.textSecondary,
                    modifier = Modifier.size(20.dp),
                )
            }
            IconButton(onClick = onOpenSettings) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = "服务端与推送设置",
                    tint = colors.textSecondary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

private data class PickedFilePayload(
    val name: String,
    val mimeType: String,
    val bytes: ByteArray,
)

private fun readUriBytes(context: Context, uri: Uri): PickedFilePayload? {
    return try {
        val resolver = context.contentResolver
        val mime = resolver.getType(uri) ?: "application/octet-stream"
        var displayName = "attachment"
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    displayName = cursor.getString(idx) ?: displayName
                }
            }
        }
        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
        PickedFilePayload(displayName, mime, bytes)
    } catch (_: Exception) {
        null
    }
}
