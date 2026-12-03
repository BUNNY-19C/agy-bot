package com.bunny.agybot.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddComment
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.South
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bunny.agybot.data.model.ConnectionStatus
import com.bunny.agybot.data.model.Entity
import com.bunny.agybot.state.ChatViewModel
import com.bunny.agybot.ui.components.AgyDrawerContent
import com.bunny.agybot.ui.components.AssistantMessageRow
import com.bunny.agybot.ui.components.CreateBotDialog
import com.bunny.agybot.ui.components.EmptyWelcomeStage
import com.bunny.agybot.ui.components.FloatingComposer
import com.bunny.agybot.ui.components.ImageLightboxDialog
import com.bunny.agybot.ui.components.LiveRunStreamCard
import com.bunny.agybot.ui.components.ModelAndThreadSheet
import com.bunny.agybot.ui.components.PermissionApprovalCard
import com.bunny.agybot.ui.components.ServerSettingsSheet
import com.bunny.agybot.ui.components.UserMessageRow
import com.bunny.agybot.ui.components.shortModelLabel
import com.bunny.agybot.ui.theme.AgyTheme
import com.bunny.agybot.ui.theme.LocalAgyColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AgyAppRoot(viewModel: ChatViewModel) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    AgyTheme(themeMode = uiState.serverConfig.themeMode) {
        AgyMainShell(viewModel = viewModel)
    }
}

@Composable
private fun AgyMainShell(viewModel: ChatViewModel) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = LocalAgyColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val listState = rememberLazyListState()
    val snackbarHostState = remember { SnackbarHostState() }

    var showModelSheet by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showCreateBotDialog by remember { mutableStateOf(false) }
    var lightboxUrl by remember { mutableStateOf<String?>(null) }

    // Snackbar delivery
    LaunchedEffect(uiState.snackbarMessage) {
        val msg = uiState.snackbarMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    // Read picked Uri off main thread and attach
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

    val messages = uiState.activeMessages
    val activeRun = uiState.activeRun
    val activeEntity = uiState.activeEntity
    val entitiesById = remember(uiState.entities) { uiState.entities.associateBy { it.id } }

    // Auto-scroll when new messages arrive or streaming updates near bottom
    val isNearBottom by remember {
        derivedStateOf {
            val layout = listState.layoutInfo
            val lastVisible = layout.visibleItemsInfo.lastOrNull()?.index ?: 0
            layout.totalItemsCount == 0 || lastVisible >= (layout.totalItemsCount - 2)
        }
    }

    LaunchedEffect(uiState.activeThreadId, messages.size, activeRun?.partialText?.length) {
        val total = messages.size + if (activeRun != null) 1 else 0
        if (total > 0 && isNearBottom) {
            listState.animateScrollToItem(total - 1)
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            AgyDrawerContent(
                entities = uiState.entities,
                activeThreadId = uiState.activeThreadId,
                serverConfig = uiState.serverConfig,
                connectionStatus = uiState.connectionStatus,
                avatarUrlBuilder = viewModel::buildAvatarUrl,
                onSelectThread = { id ->
                    viewModel.selectThread(id)
                    scope.launch { drawerState.close() }
                },
                onOpenCreateBot = {
                    scope.launch { drawerState.close() }
                    showCreateBotDialog = true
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
                GrokMinimalTopBar(
                    activeEntity = activeEntity,
                    connectionStatus = uiState.connectionStatus,
                    totalOtherUnread = uiState.totalOtherUnread,
                    onOpenDrawer = { scope.launch { drawerState.open() } },
                    onOpenModelSheet = { showModelSheet = true },
                    onNewChat = { viewModel.resetActiveSession() },
                    onOpenSettings = { showSettingsSheet = true },
                )
            },
            bottomBar = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // Inline tool permission approval cards docked cleanly above composer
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
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                if (messages.isEmpty() && activeRun == null) {
                    EmptyWelcomeStage(
                        activeEntity = activeEntity,
                        connectionStatus = uiState.connectionStatus,
                        onQuickPrompt = viewModel::sendQuickPrompt,
                        onOpenSettings = { showSettingsSheet = true },
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        items(messages, key = { it.id.ifBlank { "${it.createdAt}_${it.text.hashCode()}" } }) { msg ->
                            if (msg.role == "user") {
                                UserMessageRow(
                                    message = msg,
                                    mediaUrlBuilder = viewModel::buildMediaUrl,
                                    onImageClick = { lightboxUrl = it },
                                )
                            } else {
                                val sender = msg.senderId?.let { entitiesById[it]?.name } ?: activeEntity?.name
                                val isGroup = activeEntity?.kind == "group"
                                AssistantMessageRow(
                                    message = msg,
                                    senderName = sender,
                                    showSenderHeader = isGroup || (msg.senderId != null && msg.senderId != activeEntity?.id),
                                    onResetSession = if (activeEntity?.kind != "group") viewModel::resetActiveSession else null,
                                )
                            }
                        }

                        if (activeRun != null) {
                            item(key = "live_run_${activeRun.runId}") {
                                LiveRunStreamCard(run = activeRun)
                            }
                        }

                        item(key = "bottom_spacer") {
                            Spacer(Modifier.height(6.dp))
                        }
                    }

                    // Floating scroll-to-bottom button when scrolled up
                    androidx.compose.animation.AnimatedVisibility(
                        visible = !isNearBottom && messages.isNotEmpty(),
                        enter = fadeIn(),
                        exit = fadeOut(),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(colors.surfaceElevated)
                                .border(1.dp, colors.border, CircleShape)
                                .clickable {
                                    scope.launch {
                                        val lastIdx = (messages.size + (if (activeRun != null) 1 else 0) - 1).coerceAtLeast(0)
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
                    }
                }
            }
        }
    }

    if (showModelSheet) {
        ModelAndThreadSheet(
            activeEntity = activeEntity,
            acpModels = uiState.acpModels,
            onSwitchModel = viewModel::switchModel,
            onResetSession = viewModel::resetActiveSession,
            onClearThread = viewModel::clearActiveThread,
            onDeleteBot = viewModel::deleteBot,
            onDismiss = { showModelSheet = false },
        )
    }

    if (showSettingsSheet) {
        ServerSettingsSheet(
            config = uiState.serverConfig,
            healthResult = uiState.healthCheckResult,
            isTesting = uiState.isTestingConnection,
            onTestConnection = viewModel::testConnection,
            onSave = viewModel::saveServerConfig,
            onDismiss = { showSettingsSheet = false },
        )
    }

    if (showCreateBotDialog) {
        CreateBotDialog(
            onCreate = { name, role -> viewModel.createBot(name, role, null) },
            onDismiss = { showCreateBotDialog = false },
        )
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
    connectionStatus: ConnectionStatus,
    totalOtherUnread: Int,
    onOpenDrawer: () -> Unit,
    onOpenModelSheet: () -> Unit,
    onNewChat: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val colors = LocalAgyColors.current
    val statusColor = when (connectionStatus) {
        ConnectionStatus.CONNECTED -> colors.statusOnline
        ConnectionStatus.CONNECTING -> colors.statusWorking
        ConnectionStatus.DISCONNECTED, ConnectionStatus.ERROR -> colors.statusError
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.canvas)
            .statusBarsPadding()
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        // Left: Drawer button with unread dot
        Box {
            IconButton(onClick = onOpenDrawer) {
                Icon(
                    imageVector = Icons.Rounded.Menu,
                    contentDescription = "打开侧边栏",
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

        // Center: Grok/ChatGPT model + agent pill
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(colors.surface)
                .border(1.dp, colors.borderSubtle, RoundedCornerShape(999.dp))
                .clickable(onClick = onOpenModelSheet)
                .padding(horizontal = 13.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(statusColor)
            )
            Text(
                text = activeEntity?.name?.ifBlank { "Chief" } ?: "Chief",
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
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = "切换模型或操作",
                tint = colors.textMuted,
                modifier = Modifier.size(16.dp),
            )
        }

        // Right: Reset/New chat + Quick server settings
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onNewChat) {
                Icon(
                    imageVector = Icons.Rounded.AddComment,
                    contentDescription = "开启新上下文",
                    tint = colors.textSecondary,
                    modifier = Modifier.size(20.dp),
                )
            }
            IconButton(onClick = onOpenSettings) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = "服务端设置",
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
