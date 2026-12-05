package com.bunny.agybot

import com.bunny.agybot.data.cache.CachedSnapshot
import com.bunny.agybot.data.cache.LocalSnapshotStore
import com.bunny.agybot.data.model.AcpModelOption
import com.bunny.agybot.data.model.ChatMessage
import com.bunny.agybot.data.model.Conversation
import com.bunny.agybot.data.model.Entity
import com.bunny.agybot.data.model.MessageAttachment
import com.bunny.agybot.data.model.MessageMeta
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalSnapshotStoreTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun roundTripsSnapshotAndBoundsMessageHistory() = runTest {
        val file = File(temp.root, "agy_snapshot_v1.json")
        val store = LocalSnapshotStore(file)
        assertNull(store.load())
        val conversations = (10..19).map { day ->
            Conversation("conv_$day", "chief", lastActivityAt = "2026-12-${day}T00:00:00Z")
        }
        val meta = MessageMeta(attachments = listOf(MessageAttachment(id = "upload", name = "photo.png")))
        val messages = conversations.associate { conversation ->
            val id = conversation.id
            id to ((1..52).map { ChatMessage(id = "msg_$it", threadId = id, text = "你好", meta = meta) } +
                ChatMessage(id = "optimistic_pending", threadId = id, text = "Pending"))
        }
        val snapshot = CachedSnapshot(
            entities = listOf(Entity("chief", name = "首席")),
            conversations = conversations,
            acpModels = listOf(AcpModelOption("pro", "Pro")),
            activeConversationId = "conv_10",
            messagesByThread = messages,
            serverScope = "scope-1",
        )
        store.save(snapshot)
        val loaded = checkNotNull(store.load())
        assertEquals(snapshot.copy(messagesByThread = emptyMap()), loaded.copy(messagesByThread = emptyMap()))
        assertEquals(setOf("conv_10") + (13..19).map { "conv_$it" }, loaded.messagesByThread.keys)
        loaded.messagesByThread.forEach { (id, cached) ->
            assertEquals(messages.getValue(id).subList(2, 52), cached)
        }
        store.save(loaded.copy(activeConversationId = "conv_19"))
        assertEquals("conv_19", store.load()?.activeConversationId)
        assertEquals(listOf(file.name), temp.root.list()?.toList())
    }

    @Test
    fun ignoresCorruptOrUnavailableFiles() = runTest {
        val corrupt = temp.newFile().apply { writeText("invalid") }
        assertNull(LocalSnapshotStore(corrupt).load())
        val missing = LocalSnapshotStore(File(temp.root, "missing/snapshot.json"))
        missing.save(CachedSnapshot())
        assertNull(missing.load())
    }
}
