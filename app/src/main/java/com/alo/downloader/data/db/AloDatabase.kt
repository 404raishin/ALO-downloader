package com.alo.downloader.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [DownloadTaskEntity::class, DownloadedFileEntity::class, CommandTemplateEntity::class],
    version = 2,
    exportSchema = true,
)
abstract class AloDatabase : RoomDatabase() {
    abstract fun taskDao(): TaskDao
    abstract fun fileDao(): FileDao
    abstract fun templateDao(): TemplateDao

    companion object {
        /** Version 2 keeps the full error output of failed tasks. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tasks ADD COLUMN errorLog TEXT")
            }
        }
    }
}
