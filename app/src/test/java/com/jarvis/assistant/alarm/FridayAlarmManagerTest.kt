package com.jarvis.assistant.alarm

import android.content.Context
import androidx.room.Room
import com.jarvis.assistant.data.local.JarvisDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * "Delete all alarms" must only ever remove alarms FRIDAY created.
 *
 * Android offers no API to list the Clock app's alarms, so the guarantee comes from this
 * registry: only recorded rows can be matched, and a row is only marked deleted after an
 * accepted dismiss request.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FridayAlarmManagerTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    private fun database(): JarvisDatabase =
        Room.inMemoryDatabaseBuilder(context, JarvisDatabase::class.java)
            .allowMainThreadQueries()
            .build()

    @Test
    fun `recorded alarms are listed once each and duplicates are grouped`() = runBlocking {
        val db = database()
        try {
            val manager = FridayAlarmManager(context, db.fridayAlarmDao()) { 1_000L }
            manager.recordCreated(8, 0)
            manager.recordCreated(9, 30)
            manager.recordCreated(8, 0)

            val matches = manager.activeMatches()
            assertEquals(2, matches.size)
            assertEquals(2, matches.first { it.hour == 8 }.count)
            assertEquals(1, matches.first { it.hour == 9 }.count)
        } finally {
            db.close()
        }
    }

    @Test
    fun `findExact identifies every alarm at a time so the caller can ask`() = runBlocking {
        val db = database()
        try {
            val manager = FridayAlarmManager(context, db.fridayAlarmDao()) { 1_000L }
            manager.recordCreated(8, 0)
            manager.recordCreated(8, 0)
            manager.recordCreated(9, 30)

            assertEquals(2, manager.findExact(8, 0).size)
            assertEquals(1, manager.findExact(9, 30).size)
            assertTrue(manager.findExact(7, 0).isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun `a deleted alarm is no longer active and cannot match`() = runBlocking {
        val db = database()
        try {
            val manager = FridayAlarmManager(context, db.fridayAlarmDao()) { 1_000L }
            val id = manager.recordCreated(8, 0)
            db.fridayAlarmDao().markDeleted(id, 2_000L)

            assertTrue(manager.activeAlarms().isEmpty())
            assertTrue(manager.findExact(8, 0).isEmpty())
            assertTrue(manager.activeMatches().isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun `an empty registry deletes nothing`() = runBlocking {
        val db = database()
        try {
            val manager = FridayAlarmManager(context, db.fridayAlarmDao()) { 1_000L }
            val result = manager.deleteAll(
                org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).get(),
            )
            assertEquals(0, result.attempted)
            assertEquals(0, result.deleted)
            assertTrue(result.complete)
        } finally {
            db.close()
        }
    }
}
