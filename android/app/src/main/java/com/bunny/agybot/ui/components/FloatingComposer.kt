package com.bunny.agybot.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.bunny.agybot.data.model.MessageAttachment
import com.bunny.agybot.ui.theme.LocalAgyColors

@Composable
fun FloatingComposer(
    text: String,
    placeholder: String,
    attachments: List<MessageAttachment>,
    isUploading: Boolean,
    isSending: Boolean,
    isRunning: Boolean,
    mediaUrlBuilder: (String) -> String,
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
    onCancelRun: () -> Unit,
    onVoiceInput: () -> Unit,
    onPickImage: () -> Unit,
    onPickFile: () -> Unit,
    onRemoveAttachment: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAgyColors.current
    val haptic = LocalHapticFeedback.current
    val keyboard = LocalSoftwareKeyboardController.current
    var attachMenuOpen by remember { mutableStateOf(false) }
    var isFocused by remember { mutableStateOf(false) }

    val canSend = (text.isNotBlank() || attachments.isNotEmpty()) && !isUploading && !isSending
    val showVoice = !isRunning && !isSending && text.isBlank() && attachments.isEmpty() && !isUploading
    val borderColor by animateColorAsState(
        targetValue = if (isFocused) colors.textMuted else colors.border,
        label = "composer_border",
    )

    Column(modifier = modifier.fillMaxWidth()) {
        // Subtle fade edge so scrolling conversation melts cleanly into the floating composer
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(14.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, colors.canvas),
                    )
                ),
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.canvas)
                .navigationBarsPadding()
                .imePadding()
                .padding(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AnimatedVisibility(visible = attachments.isNotEmpty() || isUploading) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    attachments.forEach { att ->
                        ComposerAttachmentChip(
                            attachment = att,
                            mediaUrlBuilder = mediaUrlBuilder,
                            onRemove = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onRemoveAttachment(att.id)
                            },
                        )
                    }
                    if (isUploading) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(colors.surfaceElevated)
                                .border(1.dp, colors.border, RoundedCornerShape(14.dp))
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = colors.textSecondary,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = "上传中…",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary,
                            )
                        }
                    }
                }
            }

            // Grok / ChatGPT floating rounded capsule with tactile focus ring & voice/send morphing
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(28.dp))
                    .background(colors.surfaceElevated)
                    .border(1.dp, borderColor, RoundedCornerShape(28.dp))
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(colors.chipBg.copy(alpha = 0.65f))
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                attachMenuOpen = true
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "添加附件",
                            tint = colors.textSecondary,
                            modifier = Modifier.size(21.dp),
                        )
                    }

                    DropdownMenu(
                        expanded = attachMenuOpen,
                        onDismissRequest = { attachMenuOpen = false },
                        containerColor = colors.surfaceElevated,
                    ) {
                        DropdownMenuItem(
                            text = { Text("相册图片", color = colors.textPrimary) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Image,
                                    contentDescription = null,
                                    tint = colors.textSecondary,
                                )
                            },
                            onClick = {
                                attachMenuOpen = false
                                onPickImage()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("本地文件", color = colors.textPrimary) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.AttachFile,
                                    contentDescription = null,
                                    tint = colors.textSecondary,
                                )
                            },
                            onClick = {
                                attachMenuOpen = false
                                onPickFile()
                            },
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 24.dp, max = 148.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (text.isEmpty()) {
                            Text(
                                text = placeholder,
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BasicTextField(
                            value = text,
                            onValueChange = onTextChange,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.textPrimary),
                            cursorBrush = SolidColor(colors.accent),
                            maxLines = 6,
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                            modifier = Modifier
                                .fillMaxWidth()
                                .onFocusChanged { isFocused = it.isFocused },
                        )
                    }
                    if (text.length >= 200) {
                        Text(
                            text = "${text.length} 字",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textMuted,
                        )
                    }
                }

                val actionState = when {
                    isRunning -> 0
                    isSending -> 1
                    showVoice -> 2
                    else -> 3
                }
                val buttonBg by animateColorAsState(
                    targetValue = when {
                        isRunning || canSend -> colors.accent
                        showVoice -> colors.chipBg
                        else -> colors.chipBg
                    },
                    label = "composer_btn_bg",
                )
                val buttonFg by animateColorAsState(
                    targetValue = when {
                        isRunning || canSend -> colors.onAccent
                        showVoice -> colors.textPrimary
                        else -> colors.textMuted
                    },
                    label = "composer_btn_fg",
                )

                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(buttonBg)
                        .then(
                            if (showVoice) {
                                Modifier.border(1.dp, colors.border, CircleShape)
                            } else {
                                Modifier
                            }
                        )
                        .clickable(enabled = isRunning || canSend || showVoice) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            when {
                                isRunning -> onCancelRun()
                                showVoice -> {
                                    keyboard?.hide()
                                    onVoiceInput()
                                }
                                else -> {
                                    keyboard?.hide()
                                    onSend()
                                }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    AnimatedContent(targetState = actionState, label = "composer_action") { state ->
                        when (state) {
                            0 -> Icon(
                                imageVector = Icons.Rounded.Stop,
                                contentDescription = "停止生成",
                                tint = buttonFg,
                                modifier = Modifier.size(18.dp),
                            )
                            1 -> CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = colors.textSecondary,
                                modifier = Modifier.size(16.dp),
                            )
                            2 -> Icon(
                                imageVector = Icons.Rounded.Mic,
                                contentDescription = "语音输入",
                                tint = buttonFg,
                                modifier = Modifier.size(19.dp),
                            )
                            else -> Icon(
                                imageVector = Icons.Rounded.ArrowUpward,
                                contentDescription = "发送",
                                tint = buttonFg,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ComposerAttachmentChip(
    attachment: MessageAttachment,
    mediaUrlBuilder: (String) -> String,
    onRemove: () -> Unit,
) {
    val colors = LocalAgyColors.current
    val isImage = attachment.kind == "image" || attachment.mimeType.startsWith("image/")

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surfaceElevated)
            .border(1.dp, colors.border, RoundedCornerShape(14.dp))
            .padding(start = 6.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (isImage && attachment.path.isNotBlank()) {
            AsyncImage(
                model = mediaUrlBuilder(attachment.path),
                contentDescription = attachment.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(8.dp)),
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.Description,
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier.size(16.dp),
            )
        }
        Column(modifier = Modifier.widthIn(max = 128.dp)) {
            Text(
                text = attachment.name.ifBlank { "附件" },
                style = MaterialTheme.typography.labelSmall,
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
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(colors.chipBg)
                .clickable(onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "移除附件",
                tint = colors.textSecondary,
                modifier = Modifier.size(12.dp),
            )
        }
    }
}
