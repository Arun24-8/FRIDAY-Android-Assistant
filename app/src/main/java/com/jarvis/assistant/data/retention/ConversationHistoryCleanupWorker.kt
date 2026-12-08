package com.jarvis.assistant.data.retention

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.jarvis.assistant.data.local.JarvisDatabaseFactory
import com.jarvis.assistant.data.repository.ConversationRepository
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

class ConversationHistoryCleanupWorker(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val database = JarvisDatabaseFactory.create(applicationContext)
        return try {
            ConversationRepository(database.conversationDao())
                .deleteExpiredConversations(System.currentTimeMillis())
            Result.success()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.e(TAG, "Conversation retention cleanup failed; WorkManager will retry.", error)
            Result.retry()
        } finally {
            database.close()
        }
    }

    companion object {
        private const val TAG = "FridayHistoryCleanup"
        private const val UNIQUE_WORK_NAME = "friday_conversation_retention_cleanup"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<ConversationHistoryCleanupWorker>(
                24,
                TimeUnit.HOURS,
            ).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }
    }
}
