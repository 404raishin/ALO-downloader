package com.alo.downloader.download

import com.alo.downloader.R
import com.alo.downloader.core.model.Platform
import com.alo.downloader.core.util.FileNames
import com.alo.downloader.core.util.toFileUri
import com.alo.downloader.host.windows.FilePlacer
import com.alo.downloader.platform.AppDirs
import com.alo.downloader.platform.AppStrings
import com.alo.downloader.platform.SaveFolders
import com.alo.downloader.platform.fileAt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Moves finished files out of ALO's work folder to where the user wants them: `ALO\<Platform>` in
 * Windows' Downloads folder, or the folder picked in the settings.
 */
@Singleton
class OutputStorage @Inject constructor(
    private val dirs: AppDirs,
    private val folders: SaveFolders,
    private val strings: AppStrings,
) {
    private val placer = FilePlacer(File(dirs.data, "copying"))

    fun folderFor(platform: Platform, perPlatform: Boolean): String = if (perPlatform) "$ROOT/${platform.folderName}" else ROOT

    suspend fun publish(
        files: List<File>,
        platform: Platform,
        perPlatform: Boolean,
        treeUri: String?,
        workDir: File,
        /** Gets each file as it is saved, so they are not lost when a later one fails. */
        onStored: suspend (StoredFile) -> Unit = {},
    ): List<StoredFile> = withContext(Dispatchers.IO) {
        val root = if (treeUri == null) folders.downloads().also { it.mkdirs() }
        else fileAt(treeUri) ?: throw IOException(strings.get(R.string.storage_folder_gone))
        files.map { file ->
            val segments = buildList {
                if (treeUri == null) add(ROOT)
                if (perPlatform) add(platform.folderName)
                // Keep sub folders created by the engine (playlists, gallery albums).
                file.parentFile?.relativeTo(workDir)?.invariantSeparatorsPath?.split('/')
                    ?.filterTo(this) { it.isNotEmpty() && it != "." }
            }
            save(file, root, segments).also { onStored(it) }
        }
    }

    private fun save(file: File, root: File, segments: List<String>): StoredFile {
        val placed = try {
            placer.place(file, root, segments)
        } catch (e: FilePlacer.FolderGone) {
            throw IOException(strings.get(R.string.storage_folder_gone), e)
        } catch (e: FilePlacer.CannotCreate) {
            throw IOException(strings.get(R.string.storage_cannot_create_folder, e.segment), e)
        } catch (e: FilePlacer.NoSpace) {
            throw IOException(strings.get(R.string.storage_no_space, e.folder.path), e)
        } catch (e: FilePlacer.CannotSave) {
            throw IOException(strings.get(R.string.storage_cannot_save, e.name), e)
        }
        return StoredFile(placed.toFileUri(), placed.name, FileNames.mimeType(placed.name), placed.length(), placed.parent)
    }

    /** Private scratch space for one task; partial files survive pause/resume. */
    fun workDir(taskId: String): File = File(dirs.data, "work/$taskId")

    fun workDirs(): List<File> = workDir("x").parentFile?.listFiles()?.filter { it.isDirectory }.orEmpty()

    fun exists(address: String): Boolean = fileAt(address)?.exists() == true

    fun delete(address: String): Boolean = fileAt(address)?.delete() == true

    fun archiveFile(name: String): File = File(dirs.data, "archive/$name").apply { parentFile?.mkdirs() }

    fun clearArchives() {
        File(dirs.data, "archive").deleteRecursively()
    }

    companion object {
        const val ROOT = "ALO"
    }
}
