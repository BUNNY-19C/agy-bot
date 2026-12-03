package com.bunny.agybot

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
import com.bunny.agybot.state.ChatViewModel
import com.bunny.agybot.state.ChatViewModelFactory
import com.bunny.agybot.ui.AgyAppRoot

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val viewModel = ViewModelProvider(this, ChatViewModelFactory(this))[ChatViewModel::class.java]
        setContent { AgyAppRoot(viewModel) }
    }
}
