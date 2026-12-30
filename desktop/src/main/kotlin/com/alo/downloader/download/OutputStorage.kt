package com.alo.downloader.download

import com.alo.downloader.core.model.Platform
import com.alo.downloader.platform.AppDirs
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

// Placeholder until the Windows version of this class is written.
@Singleton
class OutputStorage @Inject constructor(private val dirs: AppDirs) {
    fun folderFor(platform: Platform, perPlatform: Boolean): String = if (perPlatform) "$ROOT/${platform.folderName}" else ROOT

    suspend fun publish(
        files: List<File>,
        platform: Platform,
        perPlatform: Boolean,
        treeUri: String?,
        workDir: File,
        onStored: suspend (StoredFile) -> Unit = {},
    ): List<StoredFile> = throw IOException("not available")

    fun workDir(taskId: String): File = File(dirs.data, "work/$taskId")

    fun workDirs(): List<File> = workDir("x").parentFile?.listFiles()?.filter { it.isDirectory }.orEmpty()

    fun exists(address: String): Boolean = false

    fun delete(address: String): Boolean = false

    fun archiveFile(name: String): File = File(dirs.data, "archive/$name").apply { parentFile?.mkdirs() }

    fun clearArchives() {
        File(dirs.data, "archive").deleteRecursively()
    }

    companion object {
        const val ROOT = "ALO"
    }
}
