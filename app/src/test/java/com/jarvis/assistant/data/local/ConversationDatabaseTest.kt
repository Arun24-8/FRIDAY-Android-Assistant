package com.jarvis.assistant.data.local

import android.content.Context
import androidx.room.Room
import com.jarvis.assistant.data.repository.ConversationRepository
import com.jarvis.assistant.data.repository.ConversationRetentionPolicy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ConversationDatabaseTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    @After
    fun cleanDatabaseFiles() {
        context.deleteDatabase(LEGACY_DATABASE)
    }

    @Test
    fun migrationPreservesLegacyMessagesInTapAndSpeakHistory() = runBlocking {
        val legacy = context.openOrCreateDatabase(LEGACY_DATABASE, Context.MODE_PRIVATE, null)
        legacy.execSQL(
            """
            CREATE TABLE conversation_messages (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                text TEXT NOT NULL,
                sender TEXT NOT NULL,
                timestamp INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        legacy.execSQL(
            "INSERT INTO conversation_messages (text, sender, timestamp) VALUES " +
                "('old question', 'USER', 1000), ('old answer', 'ASSISTANT', 2000)",
        )
        legacy.version = 1
        legacy.close()

        val database = Room.databaseBuilder(
            context,
            JarvisDatabase::class.java,
            LEGACY_DATABASE,
        ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4).build()

        try {
            val dao = database.conversationDao()
            val tapMessages = dao.observeActiveMessages("TAP_AND_SPEAK").first()
            val wakeMessages = dao.observeActiveMessages("WAKE_WORD").first()
            val history = dao.observeConversations("TAP_AND_SPEAK").first()

            assertEquals(listOf("old question", "old answer"), tapMessages.map { it.text })
            assertTrue(wakeMessages.isEmpty())
            assertEquals(1, history.size)
            assertEquals(1000L, history.single().createdAt)
            assertEquals(2000L, history.single().lastActivity)
        } finally {
            database.close()
        }
    }

    @Test
    fun historiesStaySeparateAndNewChatRetainsPreviousSession() = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(context, JarvisDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        try {
            val dao = database.conversationDao()
            dao.addMessage("TAP_AND_SPEAK", "tap question", "USER", 1000)
            dao.addMessage("TAP_AND_SPEAK", "tap answer", "ASSISTANT", 1100)
            dao.addMessage("WAKE_WORD", "wake question", "USER", 1200)

            val storedTypes = database.openHelper.readableDatabase
                .query("SELECT type FROM conversations ORDER BY id")
                .use { cursor ->
                    buildList {
                        while (cursor.moveToNext()) add(cursor.getString(0))
                    }
                }
            assertEquals(listOf("TAP_AND_SPEAK", "WAKE_WORD"), storedTypes)

            val oldTapSession = dao.observeConversations("TAP_AND_SPEAK").first().single()
            val wakeSession = dao.observeConversations("WAKE_WORD").first().single()
            assertEquals(listOf("tap question", "tap answer"), dao
                .observeConversationMessages(oldTapSession.id).first().map { it.text })
            assertEquals(listOf("wake question"), dao
                .observeConversationMessages(wakeSession.id).first().map { it.text })

            dao.startNewConversation("TAP_AND_SPEAK", 2000)
            assertTrue(dao.observeActiveMessages("TAP_AND_SPEAK").first().isEmpty())
            assertEquals(
                listOf("tap question", "tap answer"),
                dao.observeConversationMessages(oldTapSession.id).first().map { it.text },
            )
            dao.addMessage("TAP_AND_SPEAK", "new session question", "USER", 2100)

            val tapHistory = dao.observeConversations("TAP_AND_SPEAK").first()
            assertEquals(2, tapHistory.size)
            assertEquals(
                listOf("new session question"),
                dao.observeActiveMessages("TAP_AND_SPEAK").first().map { it.text },
            )
            assertEquals(
                listOf("wake question"),
                dao.observeActiveMessages("WAKE_WORD").first().map { it.text },
            )
        } finally {
            database.close()
        }
    }

    @Test
    fun cleanupUsesLastActivityAndDoesNotDeleteAtTheSevenDayBoundary() = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(context, JarvisDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        try {
            val dao = database.conversationDao()
            val repository = ConversationRepository(dao)
            val now = 100L * DAY_MILLIS
            val cutoff = ConversationRetentionPolicy.cutoff(now)

            dao.addMessage("TAP_AND_SPEAK", "expired", "USER", cutoff - 1)
            dao.startNewConversation("TAP_AND_SPEAK", cutoff)
            dao.addMessage("TAP_AND_SPEAK", "at boundary", "USER", cutoff)
            dao.startNewConversation("TAP_AND_SPEAK", now - 20 * DAY_MILLIS)
            dao.addMessage("TAP_AND_SPEAK", "recent activity", "USER", now - DAY_MILLIS)

            val beforeCleanup = dao.observeConversations("TAP_AND_SPEAK").first()
            val expiredId = beforeCleanup.single { it.lastActivity == cutoff - 1 }.id
            val boundaryId = beforeCleanup.single { it.lastActivity == cutoff }.id
            val recentlyActiveId = beforeCleanup.single {
                it.createdAt == now - 20 * DAY_MILLIS
            }.id

            assertEquals(1, repository.deleteExpiredConversations(now))
            val afterCleanup = dao.observeConversations("TAP_AND_SPEAK").first()
            assertEquals(setOf(boundaryId, recentlyActiveId), afterCleanup.map { it.id }.toSet())
            assertTrue(dao.observeConversationMessages(expiredId).first().isEmpty())
            assertEquals(
                listOf("at boundary"),
                dao.observeConversationMessages(boundaryId).first().map { it.text },
            )
            assertEquals(
                listOf("recent activity"),
                dao.observeConversationMessages(recentlyActiveId).first().map { it.text },
            )
        } finally {
            database.close()
        }
    }

    @Test
    fun deletingOneConversationAndOneHistoryLeavesOtherTypeUntouched() = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(context, JarvisDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        try {
            val dao = database.conversationDao()
            val repository = ConversationRepository(dao)
            repository.addMessage("tap message", com.jarvis.assistant.model.MessageSender.USER,
                com.jarvis.assistant.model.ConversationType.TAP_AND_SPEAK)
            repository.addMessage("wake message", com.jarvis.assistant.model.MessageSender.USER,
                com.jarvis.assistant.model.ConversationType.WAKE_WORD)
            val tapId = dao.observeConversations("TAP_AND_SPEAK").first().single().id
            val wakeId = dao.observeConversations("WAKE_WORD").first().single().id

            assertEquals(1, repository.deleteConversation(tapId))
            assertTrue(dao.observeConversationMessages(tapId).first().isEmpty())
            assertEquals(
                listOf("wake message"),
                dao.observeConversationMessages(wakeId).first().map { it.text },
            )
            assertEquals(1, repository.clearHistory(com.jarvis.assistant.model.ConversationType.WAKE_WORD))
            assertTrue(dao.observeConversationMessages(wakeId).first().isEmpty())
        } finally {
            database.close()
        }
    }

    @Test
    fun recentConversationsAreLimitedSortedAndKeepTheirHistoryType() = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(context, JarvisDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        try {
            val dao = database.conversationDao()
            val repository = ConversationRepository(dao)
            dao.addMessage("TAP_AND_SPEAK", "old tap topic", "USER", 100)
            dao.startNewConversation("WAKE_WORD", 200)
            dao.addMessage("WAKE_WORD", "wake word topic", "USER", 210)
            dao.startNewConversation("TAP_AND_SPEAK", 300)
            dao.addMessage(
                "TAP_AND_SPEAK",
                "A substantially longer question title that should be shortened in the recents row",
                "USER",
                310,
            )
            dao.startNewConversation("WAKE_WORD", 400)
            dao.addMessage("WAKE_WORD", "most recent wake topic", "USER", 410)

            val recent = repository.observeRecentConversations(limit = 3).first()

            assertEquals(3, recent.size)
            assertEquals(
                listOf(
                    com.jarvis.assistant.model.ConversationType.WAKE_WORD,
                    com.jarvis.assistant.model.ConversationType.TAP_AND_SPEAK,
                    com.jarvis.assistant.model.ConversationType.WAKE_WORD,
                ),
                recent.map { it.type },
            )
            assertEquals(
                listOf("most recent wake topic", "A substantially longer question title tha…", "wake word topic"),
                recent.map { it.title },
            )
            assertEquals(listOf(410L, 310L, 210L), recent.map { it.lastActivity })
        } finally {
            database.close()
        }
    }

    private companion object {
        const val LEGACY_DATABASE = "legacy-conversations-test.db"
        const val DAY_MILLIS = 24 * 60 * 60 * 1000L
    }
}
