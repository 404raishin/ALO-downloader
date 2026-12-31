package com.alo.downloader.di

import com.alo.downloader.core.model.DownloadStatus
import com.alo.downloader.data.db.DownloadTaskEntity
import com.alo.downloader.data.db.DownloadedFileEntity
import com.alo.downloader.data.settings.SettingKeys
import com.alo.downloader.data.settings.SettingsRepository
import com.alo.downloader.platform.AppDirs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DataModuleTest {
    @get:Rule val tmp = TemporaryFolder()

    private val dirs by lazy { AppDirs(data = File(tmp.root, "data 中文"), cache = File(tmp.root, "cache")) }

    @Test
    fun `downloads are still there after closing the database`() = runBlocking {
        val task = DownloadTaskEntity(
            id = "a", url = "https://example.com/v", platform = "generic", optionsJson = "{}",
            status = DownloadStatus.SCHEDULED, scheduledAt = 5,
        )
        val first = DataModule.database(dirs)
        first.taskDao().insert(task)
        first.fileDao().insertAll(
            listOf(DownloadedFileEntity(taskId = "a", uri = "file:///C:/a.mp4", displayName = "a.mp4", mimeType = "video/mp4", sizeBytes = 1, platform = "generic")),
        )
        first.close()

        val second = DataModule.database(dirs)
        assertEquals(listOf(task), second.taskDao().withStatus(listOf(DownloadStatus.SCHEDULED)))
        assertEquals("a.mp4", second.taskDao().observeUnfinished().first().single().files.single().displayName)
        second.taskDao().delete("a")
        assertTrue("files go with their task", second.fileDao().forTask("a").isEmpty())
        second.close()
    }

    @Test
    fun `settings are written to a file`() = runBlocking {
        val settings = SettingsRepository(DataModule.settings(dirs))
        assertEquals(2, settings.current().maxConcurrent)
        settings.set(SettingKeys.maxConcurrent, 5)
        assertEquals(5, settings.current().maxConcurrent)
        assertTrue(File(dirs.data, "settings.preferences_pb").length() > 0)
    }
}
