package com.bunny.agybot.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BrightnessAuto
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.LightMode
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
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.bunny.agybot.data.model.AcpModelOption
import com.bunny.agybot.data.model.ConnectionStatus
import com.bunny.agybot.data.model.Entity
import com.bunny.agybot.data.model.HealthResult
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
    activeThreadId: String,
    serverConfig: ServerConfig,
    connectionStatus: ConnectionStatus,
    avatarUrlBuilder: (String) -> String,
    onSelectThread: (String) -> Unit,
    onOpenCreateBot: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val colors = LocalAgyColors.current
    var query by remember { mutableStateOf("") }

    val filtered = remember(entities, query) {
        val q = query.trim()
        if (q.isEmpty()) entities
        else entities.filter {
            it.name.contains(q, ignoreCase = true) ||
                it.role.contains(q, ignoreCase = true) ||
                it.lastPreview.contains(q, ignoreCase = true)
        }
    }
    val chiefs = remember(filtered) { filtered.filter { it.kind == "chief" } }
    val bots = remember(filtered) { filtered.filter { it.kind == "bot" } }
    val groups = remember(filtered) { filtered.filter { it.kind == "group" } }

    ModalDrawerSheet(
        drawerContainerColor = colors.surface,
        drawerContentColor = colors.textPrimary,
        modifier = Modifier.width(308.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            // Top bar: logo + New Bot pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    AgySparkMark(size = 24.dp, animate = false)
                    Text(
                        text = "Agy",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = colors.textPrimary,
                    )
                }

                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(colors.chipBg)
                        .border(1.dp, colors.border, RoundedCornerShape(999.dp))
                        .clickable(onClick = onOpenCreateBot)
                        .padding(horizontal = 11.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        tint = colors.textPrimary,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = "新建专员",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textPrimary,
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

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
                            text = "搜索助手或对话…",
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

            Spacer(Modifier.height(14.dp))

            // Entities list
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (chiefs.isNotEmpty()) {
                    item(key = "hdr_chief") { DrawerSectionLabel("主控") }
                    items(chiefs, key = { it.id }) { entity ->
                        DrawerEntityItem(
                            entity = entity,
                            selected = entity.id == activeThreadId,
                            avatarUrlBuilder = avatarUrlBuilder,
                            onClick = { onSelectThread(entity.id) },
                        )
                    }
                }
                if (bots.isNotEmpty()) {
                    item(key = "hdr_bots") { DrawerSectionLabel("专员助手") }
                    items(bots, key = { it.id }) { entity ->
                        DrawerEntityItem(
                            entity = entity,
                            selected = entity.id == activeThreadId,
                            avatarUrlBuilder = avatarUrlBuilder,
                            onClick = { onSelectThread(entity.id) },
                        )
                    }
                }
                if (groups.isNotEmpty()) {
                    item(key = "hdr_groups") { DrawerSectionLabel("协作群组") }
                    items(groups, key = { it.id }) { entity ->
                        DrawerEntityItem(
                            entity = entity,
                            selected = entity.id == activeThreadId,
                            avatarUrlBuilder = avatarUrlBuilder,
                            onClick = { onSelectThread(entity.id) },
                        )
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
                    contentDescription = "服务端设置",
                    tint = colors.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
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
private fun DrawerEntityItem(
    entity: Entity,
    selected: Boolean,
    avatarUrlBuilder: (String) -> String,
    onClick: () -> Unit,
) {
    val colors = LocalAgyColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) colors.surfaceElevated else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (entity.avatarUrl.isNotBlank()) {
            AsyncImage(
                model = avatarUrlBuilder(entity.avatarUrl),
                contentDescription = entity.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape),
            )
        } else {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(if (selected) colors.accent else colors.chipBg),
                contentAlignment = Alignment.Center,
            ) {
                if (entity.kind == "group") {
                    Icon(
                        imageVector = Icons.Rounded.Groups,
                        contentDescription = null,
                        tint = if (selected) colors.onAccent else colors.textSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                } else {
                    Text(
                        text = entity.short.ifBlank { entity.name.take(2) }.uppercase(),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = if (selected) colors.onAccent else colors.textPrimary,
                    )
                }
            }
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entity.name.ifBlank { entity.id },
                style = MaterialTheme.typography.titleSmall.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                ),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val sub = entity.lastPreview.ifBlank { entity.role.ifBlank { entity.subtitle } }
            if (sub.isNotBlank()) {
                Text(
                    text = sub,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (entity.unread > 0) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(colors.accent)
                    .padding(horizontal = 7.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (entity.unread > 99) "99+" else entity.unread.toString(),
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = colors.onAccent,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelAndThreadSheet(
    activeEntity: Entity?,
    acpModels: List<AcpModelOption>,
    onSwitchModel: (String) -> Unit,
    onResetSession: () -> Unit,
    onClearThread: () -> Unit,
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
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = activeEntity?.name?.ifBlank { "Chief" } ?: "Chief",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                )
                if (!activeEntity?.role.isNullOrBlank()) {
                    Text(
                        text = activeEntity?.role.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted,
                    )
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

            if (onDeleteBot != null && activeEntity != null && activeEntity.kind == "bot" && activeEntity.id != "chief") {
                TextButton(
                    onClick = {
                        onDeleteBot(activeEntity.id)
                        onDismiss()
                    },
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) {
                    Text("删除此专员助手", color = colors.statusError)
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
    onTestConnection: (url: String, token: String) -> Unit,
    onSave: (url: String, token: String, themeMode: ThemeMode) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalAgyColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var url by remember(config.serverUrl) { mutableStateOf(config.serverUrl) }
    var token by remember(config.apiToken) { mutableStateOf(config.apiToken) }
    var selectedTheme by remember(config.themeMode) { mutableStateOf(config.themeMode) }
    var showToken by remember { mutableStateOf(false) }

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
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = "服务端与外观",
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
            )

            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                label = { Text("服务器地址 (Tailscale 或本机)") },
                placeholder = { Text("https://debian.tail1551c9.ts.net:8790") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            // Quick presets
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
                        onSave(url, token, selectedTheme)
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

            Spacer(Modifier.height(6.dp))
        }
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
