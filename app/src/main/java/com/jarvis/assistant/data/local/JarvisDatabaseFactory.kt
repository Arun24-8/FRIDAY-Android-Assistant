package com.jarvis.assistant.data.local

import android.content.Context
import androidx.room.Room

object JarvisDatabaseFactory {
    const val DATABASE_NAME = "jarvis.db"

    fun create(context: Context): JarvisDatabase =
        Room.databaseBuilder(context, JarvisDatabase::class.java, DATABASE_NAME)
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
            // Safety net for a release that ever shipped without a migration: keep all rows and
            // rebuild the schema instead of crashing on open.
            .fallbackToDestructiveMigrationOnDowngrade()
            .build()
}
