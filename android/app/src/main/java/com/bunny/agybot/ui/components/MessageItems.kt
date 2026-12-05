package com.bunny.agybot.ui.components

import android.content.Intent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.bunny.agybot.data.model.ChatMessage
import com.bunny.agybot.data.model.ConnectionStatus
import com.bunny.agybot.data.model.Entity
import com.bunny.agybot.data.model.MessageAttachment
import com.bunny.agybot.ui.theme.LocalAgyColors
import kotlinx.coroutines.delay

@Composable
fun AgySparkMark(
    size: Dp = 44.dp,
    animate: Boolean = true,
) {
    val colors = LocalAgyColors.current
    val pulse = if (animate) {
        val transition = rememberInfiniteTransition(label = "spark_orbit")
        transition.animateFloat(
            initialValue = 0.72f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(2200),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "spark_scale",
        ).value
    } else {
        1f
    }

    Canvas(modifier = Modifier.size(size)) {
        val center = Offset(this.size.width / 2f, this.size.height / 2f)
        val r = this.size.minDimension * 0.37f
        if (animate) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        colors.accentGlow.copy(alpha = if (colors.isDark) 0.15f * pulse else 0.10f * pulse),
                        Color.Transparent,
                    ),
                    center = center,
                    radius = this.size.minDimension * 0.62f,
                ),
                radius = this.size.minDimension * 0.62f,
                center = center,
            )
        }
        drawCircle(
            color = colors.border,
            radius = r,
            center = center,
            style = Stroke(width = this.size.minDimension * 0.055f),
        )
        drawLine(
            color = colors.accent,
            start = Offset(center.x - r * 0.78f, center.y + r * 0.78f),
            end = Offset(center.x + r * 0.78f, center.y - r * 0.78f),
            strokeWidth = this.size.minDimension * 0.075f,
            cap = StrokeCap.Round,
        )
        drawCircle(
            color = colors.accent.copy(alpha = pulse),
            radius = this.size.minDimension * 0.085f,
            center = Offset(center.x + r * 0.34f, center.y + r * 0.34f),
        )
    }
}

private data class QuickPromptSuggestion(
    val title: String,
    val subtitle: String,
    val prompt: String,
    val icon: ImageVector,
)

@Composable
fun EmptyWelcomeStage(
    activeEntity: Entity?,
    connectionStatus: ConnectionStatus,
    onQuickPrompt: (String) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAgyColors.current
    val haptic = LocalHapticFeedback.current
    val isChief = activeEntity == null || activeEntity.kind == "chief"
    val botName = activeEntity?.name?.ifBlank { "Chief" } ?: "Chief"

    val suggestions = remember(isChief, botName) {
        if (isChief) {
            listOf(
                QuickPromptSuggestion(
                    title = "深度拆解",
                    subtitle = "委派专员并行调研",
                    prompt = "帮我拆解这个任务，必要时调用专员并行调研并给我直接结论：",
                    icon = Icons.Rounded.Hub,
                ),
                QuickPromptSuggestion(
                    title = "代码审查",
                    subtitle = "查架构与性能瓶颈",
                    prompt = "请帮我审查当前工作区的关键代码结构，指出最值得优化的 3 个地方。",
                    icon = Icons.Rounded.Terminal,
                ),
                QuickPromptSuggestion(
                    title = "快速总结",
                    subtitle = "提炼重点与行动项",
                    prompt = "用三句话总结核心结论，并按优先级列出下一步行动清单。",
                    icon = Icons.Rounded.AutoAwesome,
                ),
                QuickPromptSuggestion(
                    title = "组建专员",
                    subtitle = "创建专属 AI 角色",
                    prompt = "帮我创建一个新的后端架构专员，擅长 Node.js、SQLite 和 Tailscale 运维。",
                    icon = Icons.Rounded.Description,
                ),
            )
        } else {
            listOf(
                QuickPromptSuggestion(
                    title = "直接开始",
                    subtitle = "向 $botName 提问",
                    prompt = "你好，简短介绍一下你现在擅长的方向，我们可以直接开始。",
                    icon = Icons.Rounded.AutoAwesome,
                ),
                QuickPromptSuggestion(
                    title = "技术方案",
                    subtitle = "输出可执行设计",
                    prompt = "给我一个精简、可直接落地的技术实现方案，先给结论再给细节。",
                    icon = Icons.Rounded.Terminal,
                ),
            )
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        AgySparkMark(size = 54.dp, animate = true)
        Spacer(Modifier.height(20.dp))
        Text(
            text = if (isChief) "今天想推进什么？" else "与 $botName 对话",
            style = MaterialTheme.typography.headlineSmall,
            color = colors.textPrimary,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = activeEntity?.role?.ifBlank { "随时发问，或让 Chief 调度专员协作" }
                ?: "随时发问，或让 Chief 调度专员协作",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textMuted,
            textAlign = TextAlign.Center,
        )

        if (connectionStatus == ConnectionStatus.CONNECTING) {
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(colors.surface)
                    .border(1.dp, colors.borderSubtle, RoundedCornerShape(999.dp))
                    .padding(horizontal = 13.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                CircularProgressIndicator(
                    strokeWidth = 1.8.dp,
                    color = colors.statusWorking,
                    modifier = Modifier.size(12.dp),
                )
                Text(
                    text = "正在连接服务端…",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary,
                )
            }
        } else if (connectionStatus == ConnectionStatus.ERROR || connectionStatus == ConnectionStatus.DISCONNECTED) {
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(colors.errorBg)
                    .border(1.dp, colors.statusError.copy(alpha = 0.35f), RoundedCornerShape(999.dp))
                    .clickable(onClick = onOpenSettings)
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.ErrorOutline,
                    contentDescription = null,
                    tint = colors.statusError,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = "未连接到服务端 · 点此配置新加坡直连 / 本机地址",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.statusError,
                )
            }
        }

        Spacer(Modifier.height(28.dp))

        val rows = suggestions.chunked(2)
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            rows.forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    rowItems.forEach { item ->
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(18.dp))
                                .background(colors.surface)
                                .border(1.dp, colors.borderSubtle, RoundedCornerShape(18.dp))
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onQuickPrompt(item.prompt)
                                }
                                .padding(horizontal = 14.dp, vertical = 13.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(colors.chipBg)
                                    .border(1.dp, colors.borderSubtle, RoundedCornerShape(10.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = item.icon,
                                    contentDescription = null,
                                    tint = colors.textPrimary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = item.subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (rowItems.size == 1) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun UserMessageRow(
    message: ChatMessage,
    mediaUrlBuilder: (String) -> String,
    onImageClick: (String) -> Unit,
    onReusePrompt: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAgyColors.current
    val clipboard = LocalClipboardManager.current
    val haptic = LocalHapticFeedback.current
    val attachments = message.meta?.attachments.orEmpty()
    val isOptimistic = message.id.startsWith("optimistic_")
    var menuExpanded by remember(message.id) { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (isOptimistic) 0.78f else 1f),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (attachments.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                attachments.forEach { att ->
                    AttachmentPreviewItem(
                        attachment = att,
                        mediaUrlBuilder = mediaUrlBuilder,
                        onImageClick = onImageClick,
                    )
                }
            }
        }

        if (message.text.isNotBlank()) {
            Box {
                Box(
                    modifier = Modifier
                        .widthIn(max = 310.dp)
                        .clip(
                            RoundedCornerShape(
                                topStart = 22.dp,
                                topEnd = 22.dp,
                                bottomStart = 22.dp,
                                bottomEnd = 6.dp,
                            )
                        )
                        .background(colors.userBubble)
                        .combinedClickable(
                            onClick = {},
                            onLongClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                menuExpanded = true
                            },
                        )
                        .padding(horizontal = 16.dp, vertical = 11.dp),
                ) {
                    Text(
                        text = message.text,
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.textPrimary,
                    )
                }

                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    containerColor = colors.surfaceElevated,
                ) {
                    DropdownMenuItem(
                        text = { Text("复制提问", color = colors.textPrimary) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = null,
                                tint = colors.textSecondary,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            clipboard.setText(AnnotatedString(message.text))
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("填回输入框编辑", color = colors.textPrimary) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Edit,
                                contentDescription = null,
                                tint = colors.textSecondary,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onReusePrompt(message.text)
                        },
                    )
                }
            }
        }

        if (isOptimistic) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier.padding(end = 4.dp),
            ) {
                CircularProgressIndicator(
                    strokeWidth = 1.4.dp,
                    color = colors.textMuted,
                    modifier = Modifier.size(10.dp),
                )
                Text(
                    text = "发送中…",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textMuted,
                )
            }
        }
    }
}

@Composable
private fun AttachmentPreviewItem(
    attachment: MessageAttachment,
    mediaUrlBuilder: (String) -> String,
    onImageClick: (String) -> Unit,
) {
    val colors = LocalAgyColors.current
    val isImg = attachment.kind == "image" || attachment.mimeType.startsWith("image/")
    if (isImg && attachment.path.isNotBlank()) {
        val url = remember(attachment.path) { mediaUrlBuilder(attachment.path) }
        AsyncImage(
            model = url,
            contentDescription = attachment.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(132.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(colors.surfaceElevated)
                .border(1.dp, colors.border, RoundedCornerShape(16.dp))
                .clickable { onImageClick(url) },
        )
    } else {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(colors.surfaceElevated)
                .border(1.dp, colors.border, RoundedCornerShape(12.dp))
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Description,
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier.size(15.dp),
            )
            Column(modifier = Modifier.widthIn(max = 180.dp)) {
                Text(
                    text = attachment.name.ifBlank { "附件" },
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (attachment.size > 0) {
                    Text(
                        text = formatFileSize(attachment.size),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textMuted,
                    )
                }
            }
        }
    }
}

@Composable
fun AssistantMessageRow(
    message: ChatMessage,
    senderName: String?,
    showSenderHeader: Boolean,
    mediaUrlBuilder: ((String) -> String)? = null,
    onImageClick: ((String) -> Unit)? = null,
    onRegenerate: (() -> Unit)? = null,
    onResetSession: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAgyColors.current
    val clipboard = LocalClipboardManager.current
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current
    var copied by remember(message.id) { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1400)
            copied = false
        }
    }

    if (message.type == "routing_trace") {
        RoutingTraceRow(message = message, modifier = modifier)
        return
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (showSenderHeader && !senderName.isNullOrBlank()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AgySparkMark(size = 16.dp, animate = false)
                Text(
                    text = senderName,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textSecondary,
                )
                val modelTag = message.meta?.reasoning?.model?.takeIf { it.isNotBlank() }
                if (modelTag != null) {
                    Text(
                        text = "· ${shortModelLabel(modelTag)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textMuted,
                    )
                }
            }
        }

        val reasoning = message.meta?.reasoning
        if (reasoning != null) {
            CollapsibleReasoningPill(
                reasoning = reasoning,
                extraSteps = message.meta.steps,
            )
        }

        if (message.text.isNotBlank()) {
            MarkdownText(
                markdown = message.text,
                selectable = true,
                mediaUrlBuilder = mediaUrlBuilder,
                onImageClick = onImageClick,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        val errorMsg = message.meta?.error
        if (!errorMsg.isNullOrBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.errorBg)
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.ErrorOutline,
                    contentDescription = null,
                    tint = colors.statusError,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = errorMsg,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.statusError,
                )
            }
        }

        // Subtle Grok/ChatGPT footer actions: Copy, Share, Regenerate, Reset, Time
        if (message.text.isNotBlank()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.padding(top = 2.dp),
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            clipboard.setText(AnnotatedString(message.text))
                            copied = true
                        }
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                        contentDescription = "复制回复",
                        tint = if (copied) colors.statusOnline else colors.textMuted,
                        modifier = Modifier.size(15.dp),
                    )
                    if (copied) {
                        Text(
                            text = "已复制",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.statusOnline,
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, message.text)
                            }
                            context.startActivity(Intent.createChooser(sendIntent, "分享回复"))
                        }
                        .padding(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Share,
                        contentDescription = "分享回复",
                        tint = colors.textMuted,
                        modifier = Modifier.size(15.dp),
                    )
                }

                if (onRegenerate != null) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onRegenerate()
                            }
                            .padding(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Replay,
                            contentDescription = "重新生成",
                            tint = colors.textMuted,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }

                if (onResetSession != null) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onResetSession()
                            }
                            .padding(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "重置上下文",
                            tint = colors.textMuted,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }

                if (message.time.isNotBlank()) {
                    Text(
                        text = message.time,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textMuted,
                    )
                }
            }
        }
    }
}

@Composable
private fun RoutingTraceRow(
    message: ChatMessage,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAgyColors.current
    val steps = message.meta?.steps.orEmpty()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(colors.surface)
            .border(1.dp, colors.borderSubtle, RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Hub,
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = message.text.ifBlank { "多专员协同执行" },
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
            )
        }
        steps.forEach { step ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                when {
                    step.done -> Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = colors.statusOnline,
                        modifier = Modifier.size(13.dp),
                    )
                    step.active -> CircularProgressIndicator(
                        strokeWidth = 1.6.dp,
                        color = colors.textSecondary,
                        modifier = Modifier.size(12.dp),
                    )
                    else -> Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(colors.textMuted)
                    )
                }
                Text(
                    text = step.label,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (step.done) colors.textSecondary else colors.textPrimary,
                )
            }
        }
    }
}

fun formatFileSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> "${bytes / 1024L} KB"
    else -> "$bytes B"
}

fun shortModelLabel(modelId: String): String {
    val raw = modelId.trim()
    if (raw.isEmpty()) return "Auto"
    return when {
        raw.contains("neon-xhigh", ignoreCase = true) -> "Neon XHigh"
        raw.contains("neon-high", ignoreCase = true) -> "Neon High"
        raw.contains("neon", ignoreCase = true) -> "Neon"
        raw.contains("hydrogen-high", ignoreCase = true) -> "Hydrogen High"
        raw.contains("hydrogen-low", ignoreCase = true) -> "Hydrogen Low"
        raw.contains("hydrogen", ignoreCase = true) -> "Hydrogen"
        raw.contains("carbon", ignoreCase = true) -> "Carbon"
        raw.contains("opus", ignoreCase = true) -> "Opus"
        raw.contains("sonnet", ignoreCase = true) -> "Sonnet"
        else -> raw.take(20)
    }
}
