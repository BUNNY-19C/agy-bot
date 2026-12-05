package com.bunny.agybot.state

import com.bunny.agybot.data.model.ChatMessage
import com.bunny.agybot.data.model.isOptimisticMessage
import java.time.Duration
import java.time.Instant

internal fun reconcileMessage(
    messages: List<ChatMessage>,
    message: ChatMessage,
    optimisticId: String? = null,
): List<ChatMessage> {
    val existing = messages.indexOfFirst { it.id == message.id }
    val pending = if (optimisticId != null) {
        messages.firstOrNull { it.id == optimisticId }
    } else if (existing == -1) {
        messages.firstOrNull { it.matchesOptimisticMessage(message) }
    } else {
        null
    }
    return when {
        existing >= 0 -> messages.map { if (it.id == message.id) message else it }.filterNot { it === pending }
        pending != null -> messages.map { if (it === pending) message else it }
        else -> messages + message
    }
}

internal fun mergeMessagePage(
    current: List<ChatMessage>,
    page: List<ChatMessage>,
    reconcileOptimistic: Boolean = true,
): List<ChatMessage> {
    val currentById = current.associateBy { it.id }
    val newMessages = if (reconcileOptimistic) page.filterNot { it.id in currentById } else emptyList()
    val remaining = current.filterNot { pending ->
        newMessages.any { pending.matchesOptimisticMessage(it, fromHistory = true) }
    }
    return (page.map { currentById[it.id] ?: it } + remaining)
        .distinctBy { it.id }
        .sortedWith(compareBy<ChatMessage> { it.isOptimisticMessage }.thenBy { it.createdAt })
}

private fun ChatMessage.matchesOptimisticMessage(message: ChatMessage, fromHistory: Boolean = false): Boolean {
    if (!isOptimisticMessage || message.isOptimisticMessage || message.role != "user" ||
        threadId != message.threadId || text != message.text
    ) return false
    val attachments = meta?.attachments.orEmpty().map { it.id.ifBlank { it.path } }
    val received = message.meta?.attachments.orEmpty().map { it.id.ifBlank { it.path } }
    if (attachments != received) return false
    if (!fromHistory) return true

    // The sidecar echoes the message but not clientMsgId. History may contain the same text.
    val elapsed = runCatching { Duration.between(Instant.parse(createdAt), Instant.parse(message.createdAt)) }
        .getOrNull() ?: return false
    return elapsed.abs() <= Duration.ofMinutes(1)
}
