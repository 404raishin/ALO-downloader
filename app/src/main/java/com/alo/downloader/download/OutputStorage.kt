package com.alo.downloader.download

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import com.alo.downloader.R
import com.alo.downloader.core.model.Platform
import com.alo.downloader.core.util.FileNames
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Moves finished files out of the private work directory into user visible storage:
 * `Download/ALO/<Platform>/` through MediaStore (Android 10+), the legacy public directory
 * (Android 7–9), or a folder the user picked with the Storage Access Framework.
 */
@Singleton
class OutputStorage @Inject constructor(@ApplicationContext private val context: Context) {

    fun folderFor(platform: Platform, perPlatform: Boolean): String =
        if (perPlatform) "$ROOT/${platform.folderName}" else ROOT

    suspend fun publish(
        files: List<File>,
        platform: Platform,
        perPlatform: Boolean,
        treeUri: String?,
        workDir: File,
        /** Gets each file as it is saved, so they are not lost when a later one fails. */
        onStored: suspend (StoredFile) -> Unit = {},
    ): List<StoredFile> = withContext(Dispatchers.IO) {
        files.map { file ->
            // Keep sub folders created by the engine (playlists, gallery albums).
            val subDir = file.parentFile?.relativeTo(workDir)?.invariantSeparatorsPath
                ?.takeIf { it.isNotEmpty() && it != "." }
                ?.split('/')?.joinToString("/") { FileNames.sanitize(it, 80) }
            when {
                treeUri != null -> publishToTree(file, treeUri.toUri(), platform, perPlatform, subDir)
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> publishMediaStore(file, platform, perPlatform, subDir)
                else -> publishLegacy(file, platform, perPlatform, subDir)
            }.also { onStored(it) }
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun publishMediaStore(file: File, platform: Platform, perPlatform: Boolean, subDir: String?): StoredFile {
        val name = FileNames.sanitize(file.name)
        val mime = FileNames.mimeType(name)
        val relative = listOfNotNull(Environment.DIRECTORY_DOWNLOADS, folderFor(platform, perPlatform), subDir)
            .joinToString("/") + "/"
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relative)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        // One at a time, so a row another task is still writing is never taken for a leftover.
        val uri = synchronized(inFlight) {
            removeStaleLeftovers(collection, relative, name)
            val inserted = resolver.insert(collection, values) ?: throw IOException(cannotSave(name))
            inFlight += inserted
            inserted
        }
        try {
            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
                ?: throw IOException(cannotSave(name))
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        } finally {
            inFlight -= uri
        }
        val size = file.length()
        file.delete()
        // MediaStore picks "name (1).ext" when the name is taken; report the name it really used.
        val savedName = resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: name
        return StoredFile(uri.toString(), savedName, mime, size, relative.trimEnd('/'))
    }

    /** MediaStore rows this process is writing right now (never treated as leftovers). */
    private val inFlight: MutableSet<Uri> = java.util.Collections.synchronizedSet(mutableSetOf())

    /**
     * MediaStore gives a new file "name (1).ext" when a row with the same name already sits in
     * the folder, even an invisible one. A download that was interrupted while copying (app
     * killed, phone restarted) leaves such a row behind, still marked pending, and every later
     * download of that video then got " (1)". This deletes ALO's own pending rows with the same
     * name, unless this process is writing them right now. Files the user can see, or put in the
     * trash, are left alone: a name taken by one of those is a real duplicate.
     */
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun removeStaleLeftovers(collection: Uri, relative: String, name: String) {
        val resolver = context.contentResolver
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.IS_PENDING,
            MediaStore.MediaColumns.OWNER_PACKAGE_NAME,
        )
        val selection = "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME}=?"
        val selectionArgs = arrayOf(relative, name)
        val cursor = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val args = android.os.Bundle().apply {
                    putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
                    putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, selectionArgs)
                    putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
                }
                resolver.query(collection, projection, args, null)
            } else {
                @Suppress("DEPRECATION")
                resolver.query(MediaStore.setIncludePending(collection), projection, selection, selectionArgs, null)
            }
        }.getOrNull() ?: return
        val stale = mutableListOf<Uri>()
        cursor.use { c ->
            while (c.moveToNext()) {
                val pending = c.getInt(1) == 1
                val owner = c.getString(2)
                val rowUri = android.content.ContentUris.withAppendedId(collection, c.getLong(0))
                if (pending && owner == context.packageName && rowUri !in inFlight) stale += rowUri
            }
        }
        stale.forEach { row ->
            val deleted = runCatching { resolver.delete(row, null, null) }.getOrDefault(0)
            Log.i(TAG, "removed an unfinished earlier copy of $name ($deleted row)")
        }
    }

    @Suppress("DEPRECATION")
    private fun publishLegacy(file: File, platform: Platform, perPlatform: Boolean, subDir: String?): StoredFile {
        val base = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val dir = File(base, listOfNotNull(folderFor(platform, perPlatform), subDir).joinToString("/")).apply { mkdirs() }
        val target = uniqueFile(dir, FileNames.sanitize(file.name))
        if (!file.renameTo(target)) {
            file.copyTo(target, overwrite = false)
            file.delete()
        }
        val mime = FileNames.mimeType(target.name)
        MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), arrayOf(mime), null)
        return StoredFile(
            Uri.fromFile(target).toString(), target.name, mime, target.length(),
            "${Environment.DIRECTORY_DOWNLOADS}/${target.parentFile?.relativeTo(base)?.path ?: ROOT}",
        )
    }

    private fun publishToTree(file: File, tree: Uri, platform: Platform, perPlatform: Boolean, subDir: String?): StoredFile {
        var dir = DocumentFile.fromTreeUri(context, tree) ?: throw IOException(context.getString(R.string.storage_folder_gone))
        val segments = buildList {
            if (perPlatform) add(platform.folderName)
            subDir?.split('/')?.let { addAll(it) }
        }
        for (segment in segments) {
            dir = dir.findFile(segment)?.takeIf { it.isDirectory } ?: dir.createDirectory(segment)
                ?: throw IOException(context.getString(R.string.storage_cannot_create_folder, segment))
        }
        val name = FileNames.sanitize(file.name)
        val mime = FileNames.mimeType(name)
        val doc = dir.createFile(mime, name) ?: throw IOException(cannotSave(name))
        try {
            context.contentResolver.openOutputStream(doc.uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
                ?: throw IOException(cannotSave(name))
        } catch (e: Exception) {
            // Do not leave half a file in the user's folder.
            runCatching { doc.delete() }
            throw e
        }
        val size = file.length()
        file.delete()
        return StoredFile(doc.uri.toString(), doc.name ?: name, mime, size, dir.name.orEmpty())
    }

    private fun cannotSave(name: String) = context.getString(R.string.storage_cannot_save, name)

    private fun uniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        var i = 1
        val base = name.substringBeforeLast('.')
        val ext = name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
        while (candidate.exists()) candidate = File(dir, "$base ($i)$ext").also { i++ }
        return candidate
    }

    /** Private scratch space for one task; partial files survive pause/resume. */
    fun workDir(taskId: String): File =
        File(context.getExternalFilesDir(null) ?: context.filesDir, "work/$taskId")

    fun exists(address: String): Boolean = runCatching {
        val uri = address.toUri()
        if (uri.scheme == "file") File(uri.path!!).exists()
        else context.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
    }.getOrDefault(false)

    fun delete(address: String): Boolean = runCatching {
        val uri = address.toUri()
        when {
            // A folder the user chose: document addresses refuse ContentResolver.delete.
            DocumentsContract.isDocumentUri(context, uri) -> DocumentsContract.deleteDocument(context.contentResolver, uri)
            uri.scheme == "file" -> File(uri.path!!).delete()
            else -> context.contentResolver.delete(uri, null, null) > 0
        }
    }.onFailure { Log.w(TAG, "could not delete a file", it) }.getOrDefault(false)

    fun workDirs(): List<File> = workDir("x").parentFile?.listFiles()?.filter { it.isDirectory }.orEmpty()

    fun archiveFile(name: String): File = File(context.filesDir, "archive/$name").apply { parentFile?.mkdirs() }

    fun clearArchives() {
        File(context.filesDir, "archive").deleteRecursively()
    }

    companion object {
        private const val TAG = "OutputStorage"
        const val ROOT = "ALO"
    }
}
