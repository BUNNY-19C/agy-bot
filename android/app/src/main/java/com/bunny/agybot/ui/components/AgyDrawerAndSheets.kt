package com.bunny.agybot.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BrightnessAuto
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.bunny.agybot.data.model.AcpModelOption
import com.bunny.agybot.data.model.ConnectionStatus
import com.bunny.agybot.data.model.Conversation
import com.bunny.agybot.data.model.Entity
import com.bunny.agybot.data.model.HealthResult
import com.bunny.agybot.data.model.NotificationSettings
import com.bunny.agybot.data.model.ServerConfig
import com.bunny.agybot.data.model.ThemeMode
import com.bunny.agybot.ui.theme.LocalAgyColors

private val FALLBACK_MODELS = listOf(
    AcpModelOption("gemini-4-neon-high", "Gemini 4 Neon (High)", "深度推理与复杂编码"),
    AcpModelOption("gemini-4-neon-xhigh", "Gemini 4 Neon (XHigh)", "超高深度分析"),
    AcpModelOption("gemini-4-hydrogen-high", "Gemini 4 Hydrogen (High)", "快速均衡"),
    AcpModelOption("gemini-4-hydrogen-low", "Gemini 4 Hydrogen (Low)", "轻量极速"),
)

@Composable
fun AgyDrawerContent(
    entities: List<Entity>,
    conversations: List<Conversation>,
    activeConversationId: String,
    activeEntityId: String?,
    serverConfig: ServerConfig,
    connectionStatus: ConnectionStatus,
    avatarUrlBuilder: (String) -> String,
    onSelectConversation: (String) -> Unit,
    onCreateNewConversation: (entityId: String?) -> Unit,
    onRenameConversation: (Conversation) -> Unit,
    onTogglePinConversation: (String) -> Unit,
    onDeleteConversation: (String) -> Unit,
    onOpenCreateBot: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val colors = LocalAgyColors.current
    var query by remember { mutableStateOf("") }
    var selectedEntityFilter by remember { mutableStateOf<String?>(null) }

    val entitiesById = remember(entities) { entities.associateBy { it.id } }

    // Fallback: if conversations is empty (e.g. initial connect on older server), synthesize display list
    val effectiveConversations = remember(conversations, entities) {
        if (conversations.isNotEmpty()) {
            conversations
        } else {
            entities.map { e ->
                Conversation(
                    id = e.id,
                    entityId = e.id,
                    title = e.name.ifBlank { e.id },
                    pinned = e.pinned,
                    unread = e.unread,
                    lastTime = e.lastTime,
                    lastPreview = e.lastPreview,
                    isDefault = true,
                    createdAt = e.createdAt,
                )
            }
        }
    }

    val filteredConversations = remember(effectiveConversations, entitiesById, query, selectedEntityFilter) {
        val q = query.trim()
        effectiveConversations.filter { conv ->
            val entityMatch = selectedEntityFilter == null || conv.entityId == selectedEntityFilter
            if (!entityMatch) return@filter false
            if (q.isEmpty()) return@filter true
            val entityName = entitiesById[conv.entityId]?.name.orEmpty()
            conv.title.contains(q, ignoreCase = true) ||
                conv.lastPreview.contains(q, ignoreCase = true) ||
                entityName.contains(q, ignoreCase = true)
        }
    }

    val pinnedConvs = remember(filteredConversations) { filteredConversations.filter { it.pinned } }
    val recentConvs = remember(filteredConversations) { filteredConversations.filterNot { it.pinned } }

    ModalDrawerSheet(
        drawerContainerColor = colors.surface,
        drawerContentColor = colors.textPrimary,
        modifier = Modifier.width(316.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            // Top bar: Logo + Primary "+ 新对话" pill + "+ 专员" icon
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AgySparkMark(size = 24.dp, animate = false)
                    Text(
                        text = "Agy",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = colors.textPrimary,
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(colors.chipBg)
                            .border(1.dp, colors.border, CircleShape)
                            .clickable(onClick = onOpenCreateBot),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SmartToy,
                            contentDescription = "新建专员助手",
                            tint = colors.textSecondary,
                            modifier = Modifier.size(16.dp),
                        )
                    }

                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(colors.accent)
                            .clickable { onCreateNewConversation(selectedEntityFilter ?: activeEntityId) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            tint = colors.onAccent,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = "新对话",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.onAccent,
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // Minimalist search pill
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.surfaceElevated)
                    .border(1.dp, colors.borderSubtle, RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.size(17.dp),
                )
                Box(modifier = Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text(
                            text = "搜索历史对话或助手…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textMuted,
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.textPrimary),
                        cursorBrush = SolidColor(colors.accent),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (query.isNotEmpty()) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "清除",
                        tint = colors.textMuted,
                        modifier = Modifier
                            .size(16.dp)
                            .clickable { query = "" },
                    )
                }
            }

            // Horizontal agent filter strip (when > 1 entity exists)
            if (entities.size > 1) {
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AgentFilterChip(
                        label = "全部",
                        selected = selectedEntityFilter == null,
                        onClick = { selectedEntityFilter = null },
                    )
                    entities.forEach { entity ->
                        AgentFilterChip(
                            label = entity.name.ifBlank { entity.id },
                            selected = selectedEntityFilter == entity.id,
                            onClick = {
                                selectedEntityFilter = if (selectedEntityFilter == entity.id) null else entity.id
                            },
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // Conversations list
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                if (pinnedConvs.isNotEmpty()) {
                    item(key = "hdr_pinned") { DrawerSectionLabel("置顶对话") }
                    items(pinnedConvs, key = { it.id }) { conv ->
                        DrawerConversationRow(
                            conversation = conv,
                            entity = entitiesById[conv.entityId],
                            selected = conv.id == activeConversationId,
                            showEntityTag = selectedEntityFilter == null && entities.size > 1,
                            avatarUrlBuilder = avatarUrlBuilder,
                            onClick = { onSelectConversation(conv.id) },
                            onRename = { onRenameConversation(conv) },
                            onTogglePin = { onTogglePinConversation(conv.id) },
                            onDelete = { onDeleteConversation(conv.id) },
                        )
                    }
                }

                if (recentConvs.isNotEmpty()) {
                    item(key = "hdr_recent") { DrawerSectionLabel("最近对话") }
                    items(recentConvs, key = { it.id }) { conv ->
                        DrawerConversationRow(
                            conversation = conv,
                            entity = entitiesById[conv.entityId],
                            selected = conv.id == activeConversationId,
                            showEntityTag = selectedEntityFilter == null && entities.size > 1,
                            avatarUrlBuilder = avatarUrlBuilder,
                            onClick = { onSelectConversation(conv.id) },
                            onRename = { onRenameConversation(conv) },
                            onTogglePin = { onTogglePinConversation(conv.id) },
                            onDelete = { onDeleteConversation(conv.id) },
                        )
                    }
                }

                if (pinnedConvs.isEmpty() && recentConvs.isEmpty()) {
                    item(key = "empty_conv_search") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ChatBubbleOutline,
                                contentDescription = null,
                                tint = colors.textMuted,
                                modifier = Modifier.size(24.dp),
                            )
                            Text(
                                text = if (query.isNotBlank()) "没有匹配的对话" else "还没有对话记录",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted,
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = colors.borderSubtle, modifier = Modifier.padding(vertical = 10.dp))

            // Footer: Server connection card
            val statusColor = when (connectionStatus) {
                ConnectionStatus.CONNECTED -> colors.statusOnline
                ConnectionStatus.CONNECTING -> colors.statusWorking
                ConnectionStatus.DISCONNECTED, ConnectionStatus.ERROR -> colors.statusError
            }
            val statusLabel = when (connectionStatus) {
                ConnectionStatus.CONNECTED -> "已连接"
                ConnectionStatus.CONNECTING -> "连接中…"
                ConnectionStatus.ERROR -> "连接失败"
                ConnectionStatus.DISCONNECTED -> "未连接"
            }
            val compactHost = serverConfig.serverUrl
                .removePrefix("https://")
                .removePrefix("http://")
                .trimEnd('/')

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.surfaceElevated)
                    .border(1.dp, colors.borderSubtle, RoundedCornerShape(14.dp))
                    .clickable(onClick = onOpenSettings)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(statusColor)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                    )
                    Text(
                        text = compactHost,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.Settings,
                    contentDescription = "服务端与推送设置",
                    tint = colors.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun AgentFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalAgyColors.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) colors.accent else colors.chipBg)
            .border(1.dp, if (selected) colors.accent else colors.borderSubtle, RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 5.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = if (selected) colors.onAccent else colors.textSecondary,
            maxLines = 1,
        )
    }
}

@Composable
private fun DrawerSectionLabel(text: String) {
    val colors = LocalAgyColors.current
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = colors.textMuted,
        modifier = Modifier.padding(start = 10.dp, top = 8.dp, bottom = 4.dp),
    )
}

@Composable
private fun DrawerConversationRow(
    conversation: Conversation,
    entity: Entity?,
    selected: Boolean,
    showEntityTag: Boolean,
    avatarUrlBuilder: (String) -> String,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = LocalAgyColors.current
    var menuExpanded by remember { mutableStateOf(false) }

    val displayTitle = conversation.title.ifBlank {
        entity?.name?.ifBlank { conversation.entityId } ?: conversation.id
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) colors.surfaceElevated else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        // Subtle entity avatar / monogram
        val avatarUrl = entity?.avatarUrl.orEmpty()
        if (avatarUrl.isNotBlank()) {
            AsyncImage(
                model = avatarUrlBuilder(avatarUrl),
                contentDescription = displayTitle,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape),
            )
        } else {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(if (selected) colors.accent else colors.chipBg),
                contentAlignment = Alignment.Center,
            ) {
                if (entity?.kind == "group") {
                    Icon(
                        imageVector = Icons.Rounded.Groups,
                        contentDescription = null,
                        tint = if (selected) colors.onAccent else colors.textSecondary,
                        modifier = Modifier.size(15.dp),
                    )
                } else {
                    Text(
                        text = (entity?.short?.ifBlank { entity.name.take(2) } ?: displayTitle.take(2)).uppercase(),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = if (selected) colors.onAccent else colors.textPrimary,
                    )
                }
            }
        }

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (conversation.pinned) {
                    Icon(
                        imageVector = Icons.Rounded.PushPin,
                        contentDescription = null,
                        tint = colors.textMuted,
                        modifier = Modifier.size(12.dp),
                    )
                }
                Text(
                    text = displayTitle,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    ),
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }

            val previewLine = buildString {
                if (showEntityTag && entity != null && !displayTitle.equals(entity.name, ignoreCase = true)) {
                    append(entity.name)
                    if (conversation.lastPreview.isNotBlank()) append(" · ")
                }
                append(conversation.lastPreview.ifBlank { entity?.role.orEmpty() })
            }
            if (previewLine.isNotBlank()) {
                Text(
                    text = previewLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (conversation.unread > 0) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(colors.accent)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (conversation.unread > 99) "99+" else conversation.unread.toString(),
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = colors.onAccent,
                )
            }
        }

        Box {
            IconButton(
                onClick = { menuExpanded = true },
                modifier = Modifier.size(28.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = "更多操作",
                    tint = colors.textMuted,
                    modifier = Modifier.size(16.dp),
                )
            }

            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
                containerColor = colors.surfaceElevated,
            ) {
                DropdownMenuItem(
                    text = { Text("重命名", color = colors.textPrimary) },
                    leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(17.dp)) },
                    onClick = {
                        menuExpanded = false
                        onRename()
                    },
                )
                DropdownMenuItem(
                    text = { Text(if (conversation.pinned) "取消置顶" else "置顶对话", color = colors.textPrimary) },
                    leadingIcon = { Icon(Icons.Rounded.PushPin, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(17.dp)) },
                    onClick = {
                        menuExpanded = false
                        onTogglePin()
                    },
                )
                DropdownMenuItem(
                    text = { Text("删除对话", color = colors.statusError) },
                    leadingIcon = { Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = colors.statusError, modifier = Modifier.size(17.dp)) },
                    onClick = {
                        menuExpanded = false
                        onDelete()
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelAndThreadSheet(
    activeEntity: Entity?,
    activeConversation: Conversation?,
    acpModels: List<AcpModelOption>,
    onSwitchModel: (String) -> Unit,
    onRenameConversation: () -> Unit,
    onTogglePinConversation: () -> Unit,
    onResetSession: () -> Unit,
    onClearThread: () -> Unit,
    onDeleteConversation: (() -> Unit)?,
    onDeleteBot: ((String) -> Unit)?,
    onDismiss: () -> Unit,
) {
    val colors = LocalAgyColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val models = remember(acpModels) {
        if (acpModels.isNotEmpty()) acpModels else FALLBACK_MODELS
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = activeConversation?.title?.ifBlank { activeEntity?.name ?: "Chief" }
                            ?: activeEntity?.name?.ifBlank { "Chief" }
                            ?: "Chief",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val subtitle = buildString {
                        if (activeEntity != null) append(activeEntity.name)
                        if (!activeEntity?.role.isNullOrBlank()) append(" · ${activeEntity?.role}")
                    }
                    if (subtitle.isNotBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (activeConversation != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        IconButton(
                            onClick = {
                                onDismiss()
                                onRenameConversation()
                            },
                        ) {
                            Icon(Icons.Rounded.Edit, contentDescription = "重命名", tint = colors.textSecondary, modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = {
                                onTogglePinConversation()
                                onDismiss()
                            },
                        ) {
                            Icon(
                                Icons.Rounded.PushPin,
                                contentDescription = "置顶",
                                tint = if (activeConversation.pinned) colors.accent else colors.textSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            if (activeEntity?.kind != "group") {
                Text(
                    text = "选择模型",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary,
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    models.forEach { m ->
                        val isCurrent = activeEntity?.model.equals(m.id, ignoreCase = true)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (isCurrent) colors.surfaceElevated else Color.Transparent)
                                .border(
                                    1.dp,
                                    if (isCurrent) colors.border else colors.borderSubtle,
                                    RoundedCornerShape(14.dp),
                                )
                                .clickable {
                                    onSwitchModel(m.id)
                                    onDismiss()
                                }
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = m.label.ifBlank { m.id },
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.textPrimary,
                                )
                                if (m.description.isNotBlank()) {
                                    Text(
                                        text = m.description,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textMuted,
                                    )
                                }
                            }
                            if (isCurrent) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = "当前选中",
                                    tint = colors.accent,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = colors.borderSubtle)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (activeEntity?.kind != "group") {
                    OutlinedButton(
                        onClick = {
                            onResetSession()
                            onDismiss()
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("重置上下文", color = colors.textPrimary)
                    }
                }

                OutlinedButton(
                    onClick = {
                        onClearThread()
                        onDismiss()
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.statusError)
                    Spacer(Modifier.width(6.dp))
                    Text("清空记录", color = colors.statusError)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                if (onDeleteConversation != null && activeConversation != null) {
                    TextButton(
                        onClick = {
                            onDeleteConversation()
                            onDismiss()
                        },
                    ) {
                        Text("删除当前对话", color = colors.statusError)
                    }
                }

                if (onDeleteBot != null && activeEntity != null && activeEntity.kind == "bot" && activeEntity.id != "chief") {
                    TextButton(
                        onClick = {
                            onDeleteBot(activeEntity.id)
                            onDismiss()
                        },
                    ) {
                        Text("删除此专员", color = colors.statusError)
                    }
                }
            }

            Spacer(Modifier.height(6.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerSettingsSheet(
    config: ServerConfig,
    healthResult: HealthResult?,
    isTesting: Boolean,
    notificationSettings: NotificationSettings?,
    isSavingNotifications: Boolean,
    onLoadNotificationSettings: () -> Unit,
    onTestConnection: (url: String, token: String) -> Unit,
    onSaveServer: (url: String, token: String, themeMode: ThemeMode) -> Unit,
    onSaveNotifications: (ntfyUrl: String?, barkUrl: String?, webhookUrl: String?, minRunMs: Long?) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalAgyColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Server & Theme, 1 = Push Notifications
    var url by remember(config.serverUrl) { mutableStateOf(config.serverUrl) }
    var token by remember(config.apiToken) { mutableStateOf(config.apiToken) }
    var selectedTheme by remember(config.themeMode) { mutableStateOf(config.themeMode) }
    var showToken by remember { mutableStateOf(false) }

    var ntfyUrl by remember(notificationSettings?.ntfyUrl) { mutableStateOf(notificationSettings?.ntfyUrl.orEmpty()) }
    var barkUrl by remember(notificationSettings?.barkUrl) { mutableStateOf(notificationSettings?.barkUrl.orEmpty()) }
    var webhookUrl by remember(notificationSettings?.webhookUrl) { mutableStateOf(notificationSettings?.webhookUrl.orEmpty()) }
    var minRunSec by remember(notificationSettings?.minRunMs) {
        mutableStateOf(((notificationSettings?.minRunMs ?: 8000L) / 1000L).toString())
    }

    LaunchedEffect(selectedTab) {
        if (selectedTab == 1) {
            onLoadNotificationSettings()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Segmented tab switcher
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.surfaceElevated)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SettingsTabPill(
                    label = "连接与外观",
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    modifier = Modifier.weight(1f),
                )
                SettingsTabPill(
                    label = "后台推送",
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    modifier = Modifier.weight(1f),
                )
            }

            if (selectedTab == 0) {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("服务器地址 (Tailscale 或本机)") },
                    placeholder = { Text("https://debian.tail1551c9.ts.net:8790") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    PresetChip(
                        label = "本机 USB ADB",
                        onClick = { url = "http://127.0.0.1:8790" },
                    )
                    PresetChip(
                        label = "Tailscale 示例",
                        onClick = { url = "https://debian.tail1551c9.ts.net:8790" },
                    )
                }

                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it },
                    label = { Text("API Token（可选，对应 AGY_BOT_API_TOKEN）") },
                    singleLine = true,
                    visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showToken = !showToken }) {
                            Icon(
                                imageVector = if (showToken) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = "显示或隐藏 Token",
                            )
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                if (healthResult != null) {
                    val ok = healthResult.ok
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (ok) colors.surfaceElevated else colors.errorBg)
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (ok) colors.statusOnline else colors.statusError)
                        )
                        Text(
                            text = if (ok) {
                                "连接成功 · ${healthResult.latencyMs}ms" +
                                    if (healthResult.authRequired) " · 已启用 Token 校验" else ""
                            } else {
                                healthResult.error ?: "无法连接到服务端"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (ok) colors.statusOnline else colors.statusError,
                        )
                    }
                }

                Text(
                    text = "主题风格",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ThemeChoicePill(
                        label = "深色",
                        icon = Icons.Rounded.DarkMode,
                        selected = selectedTheme == ThemeMode.DARK,
                        onClick = { selectedTheme = ThemeMode.DARK },
                        modifier = Modifier.weight(1f),
                    )
                    ThemeChoicePill(
                        label = "浅色",
                        icon = Icons.Rounded.LightMode,
                        selected = selectedTheme == ThemeMode.LIGHT,
                        onClick = { selectedTheme = ThemeMode.LIGHT },
                        modifier = Modifier.weight(1f),
                    )
                    ThemeChoicePill(
                        label = "跟随系统",
                        icon = Icons.Rounded.BrightnessAuto,
                        selected = selectedTheme == ThemeMode.SYSTEM,
                        onClick = { selectedTheme = ThemeMode.SYSTEM },
                        modifier = Modifier.weight(1f),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = { onTestConnection(url, token) },
                        enabled = !isTesting && url.isNotBlank(),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        if (isTesting) {
                            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(6.dp))
                        }
                        Text("测试连接", color = colors.textPrimary)
                    }

                    Button(
                        onClick = {
                            onSaveServer(url, token, selectedTheme)
                            onDismiss()
                        },
                        enabled = url.isNotBlank(),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.accent,
                            contentColor = colors.onAccent,
                        ),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("保存并重连")
                    }
                }
            } else {
                // Push notifications tab
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.NotificationsActive,
                        contentDescription = null,
                        tint = colors.textSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "长任务完成、出错或等待权限审批时自动推送到手机",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }

                OutlinedTextField(
                    value = ntfyUrl,
                    onValueChange = { ntfyUrl = it },
                    label = { Text("ntfy 主题 URL（Android 推荐）") },
                    placeholder = { Text("https://ntfy.sh/your-private-topic") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = barkUrl,
                    onValueChange = { barkUrl = it },
                    label = { Text("Bark URL（可选）") },
                    placeholder = { Text("https://api.day.app/your-key") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = webhookUrl,
                    onValueChange = { webhookUrl = it },
                    label = { Text("通用 Webhook URL（可选）") },
                    placeholder = { Text("https://example.com/hook") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = minRunSec,
                    onValueChange = { raw -> minRunSec = raw.filter { it.isDigit() }.take(4) },
                    label = { Text("完成通知最小时长（秒）") },
                    placeholder = { Text("8") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                val hasEnvSecrets = !notificationSettings?.ntfyToken.isNullOrBlank() ||
                    !notificationSettings?.webhookSecret.isNullOrBlank()
                if (hasEnvSecrets) {
                    Text(
                        text = "已检测到服务端环境变量凭据（AGY_BOT_NTFY_TOKEN / WEBHOOK_SECRET），将自动随推送携带。",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.statusOnline,
                    )
                }

                Button(
                    onClick = {
                        val secs = minRunSec.toLongOrNull()?.coerceAtLeast(0L) ?: 8L
                        onSaveNotifications(
                            ntfyUrl.trim(),
                            barkUrl.trim(),
                            webhookUrl.trim(),
                            secs * 1000L,
                        )
                    },
                    enabled = !isSavingNotifications,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accent,
                        contentColor = colors.onAccent,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (isSavingNotifications) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            color = colors.onAccent,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text("保存推送配置")
                }
            }

            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun SettingsTabPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAgyColors.current
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) colors.accent else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = if (selected) colors.onAccent else colors.textSecondary,
        )
    }
}

@Composable
private fun PresetChip(
    label: String,
    onClick: () -> Unit,
) {
    val colors = LocalAgyColors.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(colors.chipBg)
            .border(1.dp, colors.borderSubtle, RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 5.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
        )
    }
}

@Composable
private fun ThemeChoicePill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAgyColors.current
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) colors.accent else colors.surfaceElevated)
            .border(1.dp, if (selected) colors.accent else colors.borderSubtle, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 9.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) colors.onAccent else colors.textSecondary,
            modifier = Modifier.size(15.dp),
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) colors.onAccent else colors.textPrimary,
        )
    }
}

@Composable
fun RenameConversationDialog(
    currentTitle: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalAgyColors.current
    var title by remember(currentTitle) { mutableStateOf(currentTitle) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textSecondary,
        title = { Text("重命名对话") },
        text = {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text("对话标题") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    if (title.isNotBlank()) {
                        onConfirm(title.trim())
                        onDismiss()
                    }
                },
                enabled = title.isNotBlank(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accent,
                    contentColor = colors.onAccent,
                ),
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = colors.textSecondary)
            }
        },
    )
}

@Composable
fun CreateBotDialog(
    onCreate: (name: String, role: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalAgyColors.current
    var name by remember { mutableStateOf("") }
    var role by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textSecondary,
        icon = {
            Icon(
                imageVector = Icons.Rounded.SmartToy,
                contentDescription = null,
                tint = colors.accent,
            )
        },
        title = { Text("新建专员助手") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("名称") },
                    placeholder = { Text("如：后端架构师 / 调研助手") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = role,
                    onValueChange = { role = it },
                    label = { Text("专长与职责") },
                    placeholder = { Text("如：擅长 Node.js、SQLite 与性能优化") },
                    maxLines = 3,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (name.isNotBlank()) {
                        onCreate(name.trim(), role.trim())
                        onDismiss()
                    }
                },
                enabled = name.isNotBlank(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accent,
                    contentColor = colors.onAccent,
                ),
            ) {
                Text("创建")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = colors.textSecondary)
            }
        },
    )
}

@Composable
fun ImageLightboxDialog(
    imageUrl: String,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.94f))
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = imageUrl,
                contentDescription = "图片预览",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(12.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.14f)),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "关闭",
                    tint = Color.White,
                )
            }
        }
    }
}
