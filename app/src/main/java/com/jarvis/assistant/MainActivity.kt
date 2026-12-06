package com.jarvis.assistant

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.room.Room
import com.jarvis.assistant.data.local.JarvisDatabase
import com.jarvis.assistant.data.repository.ConversationRepository
import com.jarvis.assistant.data.repository.LocalResponseProvider
import com.jarvis.assistant.ui.screens.HomeScreen
import com.jarvis.assistant.ui.theme.JarvisTheme
import com.jarvis.assistant.ui.viewmodel.JarvisViewModel
import com.jarvis.assistant.ui.viewmodel.JarvisViewModelFactory

class MainActivity : ComponentActivity() {
    private val database by lazy {
        Room.databaseBuilder(applicationContext, JarvisDatabase::class.java, "jarvis.db")
            .build()
    }

    private val viewModel: JarvisViewModel by viewModels {
        JarvisViewModelFactory(
            context = applicationContext,
            repository = ConversationRepository(database.conversationDao()),
            responseProvider = LocalResponseProvider(),
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            JarvisTheme {
                HomeScreen(viewModel)
            }
        }
    }
}
