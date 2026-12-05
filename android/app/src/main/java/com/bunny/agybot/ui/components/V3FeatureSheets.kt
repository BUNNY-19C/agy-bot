package com.bunny.agybot.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.bunny.agybot.data.model.AcpModelOption
import com.bunny.agybot.data.model.Entity
import com.bunny.agybot.data.model.LocalModelOption
import com.bunny.agybot.data.model.RecentRunRecord
import com.bunny.agybot.ui.theme.LocalAgyColors

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BotProfileEditorSheet(
    entity: Entity,
    acpModels: List<AcpModelOption>,
    localModels: List<LocalModelOption>,
    isSaving: Boolean,
    avatarUrlBuilder: (String) -> String,
    onLoadLocalModels: () -> Unit,
    onPickAvatar: () -> Unit,
    onSave: (name: String, role: String, tone: String, engine: String, model: String, sandbox: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalAgyColors.current
    val haptic = LocalHapticFeedback.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isChief = entity.id == "chief" || entity.kind == "chief"

    var name by remember(entity.id, entity.name) { mutableStateOf(entity.name) }
    var role by remember(entity.id, entity.role) { mutableStateOf(entity.role) }
    var tone by remember(entity.id, entity.tone) { mutableStateOf(entity.tone) }
    var engine by remember(entity.id, entity.engine) {
        mutableStateOf(if (isChief) "acp" else entity.engine.ifBlank { "acp" })
    }
    var model by remember(entity.id, entity.model) { mutableStateOf(entity.model) }
    var sandbox by remember(entity.id, entity.sandbox) { mutableStateOf(entity.sandbox) }

    LaunchedEffect(engine) {
        if (engine == "local" && localModels.isEmpty()) {
            onLoadLocalModels()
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
            // Header with clickable Avatar uploader
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(58.dp)
                        .clip(CircleShape)
                        .background(colors.surfaceElevated)
                        .border(1.dp, colors.border, CircleShape)
                        .clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onPickAvatar()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    if (entity.avatarUrl.isNotBlank()) {
                        AsyncImage(
                            model = avatarUrlBuilder(entity.avatarUrl),
                            contentDescription = entity.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(58.dp)
                                .clip(CircleShape),
                        )
                    } else {
                        Text(
                            text = (entity.short.ifBlank { entity.name.take(2) }).uppercase(),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = colors.textPrimary,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(colors.accent)
                            .border(1.5.dp, colors.surface, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CameraAlt,
                            contentDescription = "更换头像",
                            tint = colors.onAccent,
                            modifier = Modifier.size(12.dp),
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "编辑助手档案",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "点击左侧头像更换图片 · 配置人设、沙箱与推理引擎",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textMuted,
                    )
                }
            }

            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("助手名称") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = role,
                onValueChange = { role = it },
                label = { Text("专长与职责") },
                placeholder = { Text("如：后端架构、代码审计、文案策划") },
                maxLines = 3,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = tone,
                onValueChange = { tone = it },
                label = { Text("沟通风格 / 语气提示（可选）") },
                placeholder = { Text("如：先给结论再给细节，简洁专业") },
                maxLines = 2,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            // Engine toggle
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "推理引擎",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary,
                    )
                    if (isChief) {
                        Text(
                            text = "Chief 固定使用官方 ACP",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textMuted,
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.surfaceElevated)
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    EngineChoicePill(
                        label = "官方 ACP (Agy)",
                        selected = engine != "local",
                        enabled = true,
                        onClick = { engine = "acp" },
                        modifier = Modifier.weight(1f),
                    )
                    EngineChoicePill(
                        label = "自定义 OpenAI 模型源",
                        selected = engine == "local",
                        enabled = !isChief,
                        onClick = { if (!isChief) engine = "local" },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            // Model picker matching chosen engine
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (engine == "local") "选择自定义模型" else "选择 ACP 模型",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary,
                )

                if (engine == "local") {
                    if (localModels.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            localModels.take(16).forEach { opt ->
                                val selected = model.equals(opt.id, ignoreCase = true)
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(if (selected) colors.accent else colors.chipBg)
                                        .border(
                                            1.dp,
                                            if (selected) colors.accent else colors.borderSubtle,
                                            RoundedCornerShape(999.dp),
                                        )
                                        .clickable { model = opt.id }
                                        .padding(horizontal = 11.dp, vertical = 6.dp),
                                ) {
                                    Text(
                                        text = opt.label.ifBlank { opt.id },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (selected) colors.onAccent else colors.textSecondary,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    } else {
                        Text(
                            text = "尚未发现自定义模型列表，可在「设置 → 模型源」保存拉取，或直接填写模型 ID。",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textMuted,
                        )
                    }
                    OutlinedTextField(
                        value = model,
                        onValueChange = { model = it },
                        label = { Text("自定义模型 ID") },
                        placeholder = { Text("如：deepseek-chat / qwen3.5-9b") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    val options = acpModels.ifEmpty {
                        listOf(
                            AcpModelOption("gemini-4-neon-high", "Gemini 4 Neon (High)"),
                            AcpModelOption("gemini-4-neon-xhigh", "Gemini 4 Neon (XHigh)"),
                            AcpModelOption("gemini-4-hydrogen-high", "Gemini 4 Hydrogen (High)"),
                            AcpModelOption("gemini-4-hydrogen-low", "Gemini 4 Hydrogen (Low)"),
                        )
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        options.forEach { opt ->
                            val selected = model.equals(opt.id, ignoreCase = true)
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(if (selected) colors.accent else colors.chipBg)
                                    .border(
                                        1.dp,
                                        if (selected) colors.accent else colors.borderSubtle,
                                        RoundedCornerShape(999.dp),
                                    )
                                    .clickable { model = opt.id }
                                    .padding(horizontal = 11.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    text = shortModelLabel(opt.id),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    ),
                                    color = if (selected) colors.onAccent else colors.textSecondary,
                                )
                            }
                        }
                    }
                }
            }

            // Sandbox toggle row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.surfaceElevated)
                    .border(1.dp, colors.borderSubtle, RoundedCornerShape(14.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "沙箱隔离模式",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "开启后执行终端和文件写入受安全策略保护",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textMuted,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = sandbox,
                    onCheckedChange = { sandbox = it },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = colors.onAccent,
                        checkedTrackColor = colors.accent,
                    ),
                )
            }

            Button(
                onClick = {
                    if (name.isNotBlank()) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSave(
                            name.trim(),
                            role.trim(),
                            tone.trim(),
                            engine,
                            model.trim(),
                            sandbox,
                        )
                        onDismiss()
                    }
                },
                enabled = name.isNotBlank() && !isSaving,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accent,
                    contentColor = colors.onAccent,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (isSaving) {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        color = colors.onAccent,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text("保存助手档案")
            }

            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun EngineChoicePill(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAgyColors.current
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) colors.accent else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = when {
                selected -> colors.onAccent
                !enabled -> colors.textMuted.copy(alpha = 0.55f)
                else -> colors.textSecondary
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecentRunsSheet(
    runs: List<RecentRunRecord>,
    entities: List<Entity>,
    isLoading: Boolean,
    onRefresh: () -> Unit,
    onJumpToThread: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalAgyColors.current
    val haptic = LocalHapticFeedback.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val entitiesById = remember(entities) { entities.associateBy { it.id } }

    LaunchedEffect(Unit) {
        onRefresh()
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
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.History,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(20.dp),
                    )
                    Column {
                        Text(
                            text = "任务中心",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary,
                        )
                        Text(
                            text = "服务端近期长任务与后台执行轨迹",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textMuted,
                        )
                    }
                }

                IconButton(onClick = onRefresh, enabled = !isLoading) {
                    if (isLoading) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            color = colors.textSecondary,
                            modifier = Modifier.size(16.dp),
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "刷新任务列表",
                            tint = colors.textSecondary,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }
            }

            if (runs.isEmpty() && !isLoading) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 36.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Memory,
                        contentDescription = null,
                        tint = colors.textMuted,
                        modifier = Modifier.size(28.dp),
                    )
                    Text(
                        text = "暂无近期后台任务记录",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted,
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    runs.forEach { run ->
                        val statusLower = run.status.lowercase()
                        val (statusLabel, statusColor, statusIcon) = when (statusLower) {
                            "succeeded", "completed", "done" -> Triple("已完成", colors.statusOnline, Icons.Rounded.CheckCircle)
                            "running", "queued", "pending" -> Triple("执行中", colors.statusWorking, Icons.Rounded.Schedule)
                            "failed", "error" -> Triple("失败", colors.statusError, Icons.Rounded.ErrorOutline)
                            "cancelled", "interrupted" -> Triple("已中断", colors.textMuted, Icons.Rounded.ErrorOutline)
                            else -> Triple(run.status.ifBlank { "未知" }, colors.textSecondary, Icons.Rounded.Schedule)
                        }
                        val botName = run.botId?.let { entitiesById[it]?.name } ?: "助手"
                        val timeText = run.updatedAt.ifBlank { run.createdAt }.take(16).replace("T", " ")

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(15.dp))
                                .background(colors.surfaceElevated)
                                .border(1.dp, colors.borderSubtle, RoundedCornerShape(15.dp))
                                .clickable(enabled = run.threadId.isNotBlank()) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onJumpToThread(run.threadId)
                                    onDismiss()
                                }
                                .padding(horizontal = 13.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = statusIcon,
                                contentDescription = null,
                                tint = statusColor,
                                modifier = Modifier.size(18.dp),
                            )
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = botName,
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(statusColor.copy(alpha = 0.14f))
                                            .padding(horizontal = 7.dp, vertical = 1.dp),
                                    ) {
                                        Text(
                                            text = statusLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = statusColor,
                                        )
                                    }
                                }

                                val detail = run.error?.takeIf { it.isNotBlank() }
                                    ?: run.summary.takeIf { it.isNotBlank() }
                                    ?: "点击跳转到对应会话"
                                Text(
                                    text = detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (!run.error.isNullOrBlank()) colors.statusError else colors.textSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )

                                if (timeText.isNotBlank()) {
                                    Text(
                                        text = timeText,
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                        color = colors.textMuted,
                                    )
                                }
                            }
                            Icon(
                                imageVector = Icons.Rounded.ChevronRight,
                                contentDescription = "跳转对话",
                                tint = colors.textMuted,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
fun CreateGroupDialog(
    entities: List<Entity>,
    onCreate: (name: String, members: List<String>, subtitle: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalAgyColors.current
    val haptic = LocalHapticFeedback.current
    val candidateBots = remember(entities) { entities.filter { it.kind != "group" } }
    var name by remember { mutableStateOf("") }
    var subtitle by remember { mutableStateOf("") }
    val selectedIds = remember { mutableStateListOf<String>() }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textSecondary,
        icon = {
            Icon(
                imageVector = Icons.Rounded.Groups,
                contentDescription = null,
                tint = colors.accent,
            )
        },
        title = { Text("新建协作群聊") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("群聊名称") },
                    placeholder = { Text("如：产品研发评审组") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = subtitle,
                    onValueChange = { subtitle = it },
                    label = { Text("协作主题（可选）") },
                    placeholder = { Text("如：架构评审与前端联调") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                HorizontalDivider(color = colors.borderSubtle, modifier = Modifier.padding(vertical = 2.dp))

                Text(
                    text = "选择群成员（已选 ${selectedIds.size}，至少 2 位）",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary,
                )

                if (candidateBots.isEmpty()) {
                    Text(
                        text = "当前暂无可选助手",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted,
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        candidateBots.forEach { bot ->
                            val checked = bot.id in selectedIds
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (checked) colors.surfaceElevated else Color.Transparent)
                                    .border(
                                        1.dp,
                                        if (checked) colors.accent else colors.borderSubtle,
                                        RoundedCornerShape(12.dp),
                                    )
                                    .clickable {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        if (checked) selectedIds.remove(bot.id) else selectedIds.add(bot.id)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = bot.name.ifBlank { bot.id },
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (bot.role.isNotBlank()) {
                                        Text(
                                            text = bot.role,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.textMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                if (checked) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = "已选中",
                                        tint = colors.accent,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (name.isNotBlank() && selectedIds.size >= 2) {
                        onCreate(name.trim(), selectedIds.toList(), subtitle.trim())
                        onDismiss()
                    }
                },
                enabled = name.isNotBlank() && selectedIds.size >= 2,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accent,
                    contentColor = colors.onAccent,
                ),
            ) {
                Text("创建群聊")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = colors.textSecondary)
            }
        },
    )
}
