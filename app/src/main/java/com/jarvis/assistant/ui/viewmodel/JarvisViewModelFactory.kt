package com.jarvis.assistant.ui.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.jarvis.assistant.command.CommandProcessor
import com.jarvis.assistant.data.repository.ConversationRepository
import com.jarvis.assistant.search.WebSearchClient
import com.jarvis.assistant.reminder.ReminderManager

class JarvisViewModelFactory(
    private val context: Context,
    private val repository: ConversationRepository,
    private val commandProcessor: CommandProcessor,
    private val webSearchClient: WebSearchClient,
    private val reminderManager: ReminderManager,
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (!modelClass.isAssignableFrom(JarvisViewModel::class.java)) {
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
        @Suppress("UNCHECKED_CAST")
        return JarvisViewModel(
            context,
            repository,
            commandProcessor,
            webSearchClient,
            reminderManager,
        ) as T
    }
}
