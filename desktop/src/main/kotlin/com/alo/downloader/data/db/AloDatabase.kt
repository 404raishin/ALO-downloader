package com.alo.downloader.data.db

import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import java.io.File

/** The phone's tables at the phone's version; Room has no Android-free way to share this class. */
@Database(
    entities = [DownloadTaskEntity::class, DownloadedFileEntity::class, CommandTemplateEntity::class],
    version = 2,
    exportSchema = false,
)
abstract class AloDatabase : RoomDatabase() {
    abstract fun taskDao(): TaskDao
    abstract fun fileDao(): FileDao
    abstract fun templateDao(): TemplateDao

    companion object {
        fun open(file: File): AloDatabase {
            file.parentFile?.mkdirs()
            return Room.databaseBuilder<AloDatabase>(file.absolutePath)
                .setDriver(BundledSQLiteDriver())
                .setQueryCoroutineContext(Dispatchers.IO)
                // No destructive fallback: a new version without a migration must fail in a test, not empty the library.
                .build()
        }
    }
}
