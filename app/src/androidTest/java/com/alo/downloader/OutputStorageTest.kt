package com.alo.downloader

import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.alo.downloader.core.model.Platform
import com.alo.downloader.download.OutputStorage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** File names in Download/ALO through MediaStore (Android 10+). */
@RunWith(AndroidJUnit4::class)
class OutputStorageTest {
    private val context = Fixtures.context
    private val storage = OutputStorage(context)
    private val collection get() = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    private fun workFile(name: String): File {
        val dir = File(context.cacheDir, "storage-test-${System.nanoTime()}").apply { mkdirs() }
        return File(dir, name).apply { writeBytes(ByteArray(2048) { it.toByte() }) }
    }

    private fun publish(file: File) = runBlocking {
        storage.publish(listOf(file), Platform.GENERIC, perPlatform = true, treeUri = null, workDir = file.parentFile!!).single()
    }

    /**
     * Regression: a save that was interrupted while copying leaves an invisible pending row, and
     * MediaStore then named the next download of the same video "name (1).mp4".
     */
    @Test
    fun leftoverFromAnInterruptedSaveDoesNotRenameTheNextOne() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        val name = "alo-storage-test-${System.nanoTime()}.mp4"
        val relative = "${Environment.DIRECTORY_DOWNLOADS}/${storage.folderFor(Platform.GENERIC, true)}/"
        val leftover = context.contentResolver.insert(
            collection,
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                put(MediaStore.MediaColumns.RELATIVE_PATH, relative)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            },
        )!!
        val stored = publish(workFile(name))
        try {
            assertEquals(name, stored.displayName)
        } finally {
            context.contentResolver.delete(stored.uri.toUri(), null, null)
            runCatching { context.contentResolver.delete(leftover, null, null) }
        }
    }

    /** A file the user can see is a real duplicate: the second copy gets a new name. */
    @Test
    fun realDuplicateStillGetsANewName() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        val name = "alo-storage-test-${System.nanoTime()}.mp4"
        val first = publish(workFile(name))
        val second = publish(workFile(name))
        try {
            assertEquals(name, first.displayName)
            assertNotEquals(name, second.displayName)
        } finally {
            context.contentResolver.delete(first.uri.toUri(), null, null)
            context.contentResolver.delete(second.uri.toUri(), null, null)
        }
    }
}
