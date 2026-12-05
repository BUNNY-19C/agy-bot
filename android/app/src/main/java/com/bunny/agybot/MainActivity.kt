package com.bunny.agybot

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.IntentCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.bunny.agybot.state.ChatUiState
import com.bunny.agybot.state.ChatViewModel
import com.bunny.agybot.state.ChatViewModelFactory
import com.bunny.agybot.ui.AgyAppRoot
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_SHARED_FILE_BYTES = 8 * 1024 * 1024

class MainActivity : ComponentActivity() {
    private val viewModel by lazy {
        ViewModelProvider(this, ChatViewModelFactory(this))[ChatViewModel::class.java]
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val chat = viewModel
        if (savedInstanceState == null) handleShare(intent)
        setContent { AgyAppRoot(chat) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShare(intent)
    }

    private fun handleShare(intent: Intent) {
        if (intent.action != Intent.ACTION_SEND) return
        val chat = viewModel
        intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.let(chat::ingestSharedText)
        val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) ?: return
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) {
            chat.showSharedFileError("无法读取分享的文件")
            return
        }
        val resolver = applicationContext.contentResolver
        val mimeType = intent.type
        chat.viewModelScope.launch {
            try {
                val attachment = withContext(Dispatchers.IO) { resolver.readSharedAttachment(uri, mimeType) }
                while (!chat.uiState.value.canAttachSharedFile) {
                    chat.uiState.first { it.canAttachSharedFile }
                }
                chat.attachFile(attachment.name, attachment.mimeType, attachment.bytes)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                chat.showSharedFileError(e.message ?: "无法读取分享的文件")
            }
        }
    }
}

private data class SharedAttachment(val name: String, val mimeType: String, val bytes: ByteArray)

private val ChatUiState.canAttachSharedFile: Boolean
    get() = activeConversation != null && !isUploadingAttachment && !isSending

private fun ContentResolver.readSharedAttachment(uri: Uri, intentMime: String?): SharedAttachment {
    val name = runCatching {
        query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (column >= 0 && cursor.moveToFirst()) cursor.getString(column) else null
        }
    }.getOrNull()?.takeIf(String::isNotBlank) ?: "attachment"
    val mime = getType(uri) ?: intentMime?.takeUnless { '*' in it } ?: "application/octet-stream"
    val stream = openInputStream(uri) ?: throw IOException("无法读取分享的文件")
    val bytes = stream.use { input ->
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = input.read(buffer)
            if (count == -1) break
            if (output.size() + count > MAX_SHARED_FILE_BYTES) throw IOException("分享的文件不能超过 8 MB")
            output.write(buffer, 0, count)
        }
        output.toByteArray()
    }
    return SharedAttachment(name, mime, bytes)
}
