package com.bunny.agybot

import com.bunny.agybot.data.model.ChatMessage
import com.bunny.agybot.data.model.MessageAttachment
import com.bunny.agybot.data.model.MessageMeta
import com.bunny.agybot.data.network.AgyJsonParser
import com.bunny.agybot.data.network.AgySseEvent
import com.bunny.agybot.state.mergeMessagePage
import com.bunny.agybot.state.reconcileMessage
import org.junit.Assert.assertEquals
import org.junit.Test

class MessageReconciliationTest {
    private val optimistic = ChatMessage(
        id = "optimistic_client",
        threadId = "conv_1",
        role = "user",
        text = "Hello",
        createdAt = "2026-12-05T10:00:00Z",
    )
    private val old = optimistic.copy(id = "msg_old", createdAt = "2026-12-05T09:00:00Z")
    private val real = (AgyJsonParser.parseSseEvent(
        "message_added",
        """{"threadId":"conv_1","message":{"id":"msg_new","role":"user","text":"Hello","createdAt":"2026-12-05T10:00:01Z"}}""",
    ) as AgySseEvent.MessageAdded).message

    @Test
    fun replacesOptimisticBubbleAndDeduplicatesSseAndPostResponse() {
        val updated = reconcileMessage(listOf(old, optimistic), real)
        assertEquals(listOf(old, real), updated)
        assertEquals(updated, reconcileMessage(updated, real, optimistic.id))
        assertEquals(updated, reconcileMessage(updated, real))
    }

    @Test
    fun firstPageReconcilesPendingMessageAndKeepsUnmatchedDrafts() {
        val withAttachment = optimistic.copy(meta = MessageMeta(attachments = listOf(MessageAttachment(id = "upload"))))
        assertEquals(listOf(old, real), mergeMessagePage(listOf(old, optimistic), listOf(old, real)))
        assertEquals(listOf(old, optimistic), mergeMessagePage(listOf(optimistic), listOf(old)))
        assertEquals(listOf(old, real, withAttachment), mergeMessagePage(listOf(old, withAttachment), listOf(real)))
        assertEquals(listOf(old, optimistic), reconcileMessage(listOf(old, optimistic), old))
    }

    @Test
    fun exactPostResponseReconcilesEvenWithClockSkew() {
        val skewed = real.copy(createdAt = "2026-12-05T10:05:00Z")
        val pending = mergeMessagePage(listOf(old, optimistic), listOf(old, skewed))
        assertEquals(listOf(old, skewed), reconcileMessage(pending, skewed, optimistic.id))
        assertEquals(listOf(old, skewed), reconcileMessage(listOf(old, optimistic), skewed))
    }
}
