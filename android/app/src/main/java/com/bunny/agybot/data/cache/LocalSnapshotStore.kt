package com.bunny.agybot.data.cache

import android.content.Context
import com.bunny.agybot.data.model.AcpModelOption
import com.bunny.agybot.data.model.ChatMessage
import com.bunny.agybot.data.model.Conversation
import com.bunny.agybot.data.model.Entity
import com.bunny.agybot.data.model.isOptimisticMessage
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class CachedSnapshot(
    val entities: List<Entity> = emptyList(),
    val conversations: List<Conversation> = emptyList(),
    val acpModels: List<AcpModelOption> = emptyList(),
    val activeConversationId: String = "chief",
    val messagesByThread: Map<String, List<ChatMessage>> = emptyMap(),
    val serverScope: String? = null,
) {
    private fun latestMessages(conversationId: String): List<ChatMessage> =
        messagesByThread[conversationId].orEmpty().filterNot { it.isOptimisticMessage }.takeLast(50)

    internal fun bounded(): CachedSnapshot {
        val messages = conversations.asSequence()
            .filter { messagesByThread[it.id].orEmpty().any { message -> !message.isOptimisticMessage } }
            .sortedWith(
                compareByDescending<Conversation> { it.id == activeConversationId }.thenByDescending {
                    maxOf(it.lastActivityAt, it.createdAt, messagesByThread[it.id]?.lastOrNull()?.createdAt.orEmpty())
                },
            )
            .take(8)
            .associate { it.id to latestMessages(it.id) }
        return copy(messagesByThread = messages)
    }
}

class LocalSnapshotStore internal constructor(private val file: File) {
    constructor(context: Context) : this(File(context.filesDir, "agy_snapshot_v1.json"))

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun load(): CachedSnapshot? = withContext(Dispatchers.IO) {
        runCatching { json.decodeFromString<CachedSnapshot>(file.readText()) }.getOrNull()
    }

    suspend fun save(snapshot: CachedSnapshot) {
        withContext(Dispatchers.IO) {
            runCatching {
                val temporary = Files.createTempFile(file.toPath().parent, file.name, ".tmp")
                try {
                    Files.write(temporary, json.encodeToString(snapshot.bounded()).toByteArray(Charsets.UTF_8))
                    Files.move(temporary, file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
                } finally {
                    Files.deleteIfExists(temporary)
                }
            }
        }
    }
}
