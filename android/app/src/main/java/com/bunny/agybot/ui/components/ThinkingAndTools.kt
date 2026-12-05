package com.bunny.agybot.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bunny.agybot.data.model.PermissionRequest
import com.bunny.agybot.data.model.ReasoningMeta
import com.bunny.agybot.data.model.RunStatusEvent
import com.bunny.agybot.data.model.ToolCallItem
import com.bunny.agybot.data.model.TraceStep
import com.bunny.agybot.ui.theme.LocalAgyColors
import kotlinx.coroutines.delay

@Composable
fun LiveRunStreamCard(
    run: RunStatusEvent,
    mediaUrlBuilder: ((String) -> String)? = null,
    onImageClick: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAgyColors.current
    var expanded by remember(run.runId) { mutableStateOf(false) }

    val pulseTransition = rememberInfiniteTransition(label = "thinking_pulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulse_alpha",
    )

    var nowMs by remember(run.runId) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(run.runId, run.active) {
        while (run.active) {
            nowMs = System.currentTimeMillis()
            delay(1000)
        }
    }
    val elapsedSec = run.startedAt?.let { ((nowMs - it).coerceAtLeast(0L)) / 1000L }

    val hasDetails = run.thinking.isNotBlank() || run.toolCalls.isNotEmpty() || run.steps.isNotEmpty()
    val headerLabel = buildString {
        append(run.label.ifBlank { if (run.toolCalls.isNotEmpty()) "正在执行工具…" else "正在思考…" })
        if (run.toolCalls.isNotEmpty() && !run.label.contains("工具") && !run.label.contains("tool", ignoreCase = true)) {
            append(" · ${run.toolCalls.size} 步")
        }
        if (elapsedSec != null && elapsedSec > 0) {
            append(" · ${elapsedSec}s")
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Grok / ChatGPT collapsible live thinking pill
        Column(
            modifier = Modifier
                .clip(RoundedCornerShape(16.dp))
                .background(colors.surface)
                .border(1.dp, colors.borderSubtle, RoundedCornerShape(16.dp))
                .clickable(enabled = hasDetails) { expanded = !expanded }
                .padding(horizontal = 13.dp, vertical = 9.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .alpha(pulseAlpha)
                        .clip(CircleShape)
                        .background(colors.accent)
                )
                Text(
                    text = headerLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (hasDetails) {
                    Icon(
                        imageVector = if (expanded) Icons.Rounded.ExpandMore else Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = colors.textMuted,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            AnimatedVisibility(
                visible = expanded && hasDetails,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                ReasoningDetailsBody(
                    thinking = run.thinking,
                    toolCalls = run.toolCalls,
                    steps = run.steps,
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
        }

        // Live streaming partial text
        if (run.partialText.isNotBlank()) {
            MarkdownText(
                markdown = run.partialText,
                selectable = false,
                trailingCursor = true,
                mediaUrlBuilder = mediaUrlBuilder,
                onImageClick = onImageClick,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
fun CollapsibleReasoningPill(
    reasoning: ReasoningMeta,
    extraSteps: List<TraceStep> = emptyList(),
    modifier: Modifier = Modifier,
) {
    val colors = LocalAgyColors.current
    val mergedSteps = if (reasoning.steps.isNotEmpty()) reasoning.steps else extraSteps
    if (reasoning.thinking.isBlank() && reasoning.toolCalls.isEmpty() && mergedSteps.isEmpty()) return

    var expanded by remember { mutableStateOf(false) }

    val summary = buildString {
        val dur = reasoning.durationMs?.takeIf { it > 0 }?.let {
            if (it >= 1000) String.format("%.1fs", it / 1000.0) else "${it}ms"
        }
        append(
            when {
                reasoning.toolCalls.isNotEmpty() -> "已思考并调用 ${reasoning.toolCalls.size} 个工具"
                mergedSteps.isNotEmpty() -> "已完成 ${mergedSteps.size} 个执行步骤"
                else -> "已思考"
            }
        )
        if (dur != null) append(" · $dur")
    }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surface)
            .border(1.dp, colors.borderSubtle, RoundedCornerShape(14.dp))
            .clickable { expanded = !expanded }
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Psychology,
                contentDescription = null,
                tint = colors.textMuted,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = summary,
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                imageVector = if (expanded) Icons.Rounded.ExpandMore else Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = colors.textMuted,
                modifier = Modifier.size(15.dp),
            )
        }

        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            ReasoningDetailsBody(
                thinking = reasoning.thinking,
                toolCalls = reasoning.toolCalls,
                steps = mergedSteps,
                modifier = Modifier.padding(top = 10.dp),
            )
        }
    }
}

@Composable
private fun ReasoningDetailsBody(
    thinking: String,
    toolCalls: List<ToolCallItem>,
    steps: List<TraceStep>,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAgyColors.current
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (thinking.isNotBlank()) {
            Text(
                text = thinking.trim(),
                style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
                color = colors.textMuted,
            )
        }

        if (steps.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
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
                                modifier = Modifier.size(14.dp),
                            )
                            step.active -> CircularProgressIndicator(
                                strokeWidth = 1.6.dp,
                                color = colors.textSecondary,
                                modifier = Modifier.size(13.dp),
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

        if (toolCalls.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                toolCalls.takeLast(16).forEach { tool ->
                    val statusLower = tool.status.lowercase()
                    val isDone = statusLower in setOf("completed", "done", "success", "ok")
                    val isErr = statusLower in setOf("failed", "error", "denied", "cancelled")
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.surfaceElevated)
                            .padding(horizontal = 9.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        when {
                            isDone -> Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = colors.statusOnline,
                                modifier = Modifier.size(13.dp),
                            )
                            isErr -> Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = colors.statusError,
                                modifier = Modifier.size(13.dp),
                            )
                            else -> Icon(
                                imageVector = Icons.Rounded.Build,
                                contentDescription = null,
                                tint = colors.statusWorking,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                        Text(
                            text = tool.title.ifBlank { tool.name.ifBlank { tool.kind.ifBlank { "Tool" } } },
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PermissionApprovalCard(
    permission: PermissionRequest,
    onDecision: (optionId: String?, cancelled: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAgyColors.current
    val haptic = LocalHapticFeedback.current
    var showRawInput by remember(permission.id) { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(colors.surfaceElevated)
            .border(1.dp, colors.border, RoundedCornerShape(20.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(colors.chipBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Security,
                    contentDescription = null,
                    tint = colors.statusWorking,
                    modifier = Modifier.size(16.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${permission.botName?.ifBlank { "助手" } ?: "助手"} 请求执行权限",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                )
                val toolTitle = permission.toolCall?.title?.ifBlank { permission.toolCall.kind }.orEmpty()
                if (toolTitle.isNotBlank()) {
                    Text(
                        text = toolTitle,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = colors.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        val rawInput = permission.toolCall?.rawInput.orEmpty().trim()
        if (rawInput.isNotBlank()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.codeBg)
                    .clickable { showRawInput = !showRawInput }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Text(
                    text = if (showRawInput) rawInput else rawInput.take(180) + if (rawInput.length > 180) "…" else "",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 16.sp,
                    ),
                    color = colors.textSecondary,
                )
            }
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val options = permission.options
            if (options.isNotEmpty()) {
                options.forEachIndexed { index, opt ->
                    val isReject = opt.kind.contains("reject", ignoreCase = true) ||
                        opt.name.contains("reject", ignoreCase = true) ||
                        opt.name.contains("deny", ignoreCase = true)
                    if (index == 0 && !isReject) {
                        Button(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onDecision(opt.optionId, false)
                            },
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.accent,
                                contentColor = colors.onAccent,
                            ),
                        ) {
                            Text(opt.name.ifBlank { "允许" }, style = MaterialTheme.typography.labelMedium)
                        }
                    } else {
                        OutlinedButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onDecision(opt.optionId, false)
                            },
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Text(
                                opt.name.ifBlank { if (isReject) "拒绝" else "选择" },
                                style = MaterialTheme.typography.labelMedium,
                                color = if (isReject) colors.statusError else colors.textPrimary,
                            )
                        }
                    }
                }
            } else {
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onDecision("allow", false)
                    },
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accent,
                        contentColor = colors.onAccent,
                    ),
                ) {
                    Text("允许执行", style = MaterialTheme.typography.labelMedium)
                }
            }

            OutlinedButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onDecision(null, true)
                },
                shape = RoundedCornerShape(999.dp),
            ) {
                Text("取消", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
            }
        }
    }
}
