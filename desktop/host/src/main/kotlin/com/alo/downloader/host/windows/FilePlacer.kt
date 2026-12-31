package com.alo.downloader.host.windows

import com.alo.downloader.core.util.FileNames
import com.alo.downloader.host.AppLog
import java.io.File
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.util.UUID

/** Moves finished files into the user's folders, also onto another drive, whole or not at all. */
class FilePlacer(private val journal: File) {
    /** The chosen folder was deleted, or its drive is not plugged in. */
    class FolderGone(val folder: File) : IOException("${folder.path} does not exist")
    class CannotCreate(val segment: String, cause: Throwable? = null) : IOException("cannot create $segment", cause)
    class NoSpace(val folder: File) : IOException("no space left on ${folder.path}")
    class CannotSave(val name: String, cause: Throwable? = null) : IOException("cannot save $name", cause)

    // Copies cut short when ALO was last closed or crashed.
    private val cleaned by lazy {
        journal.listFiles().orEmpty().forEach { note ->
            val copy = File(note.readText())
            if (copy.name.endsWith(PART) && (!copy.exists() || copy.delete())) note.delete()
        }
    }

    /** [root] has to exist: making it anew would hide that the user's drive is missing. */
    fun place(file: File, root: File, segments: List<String>): File {
        cleaned
        if (!root.isDirectory) throw FolderGone(root)
        val folder = segments.fold(root) { parent, segment ->
            val name = safeName(segment, SEGMENT_LENGTH)
            File(parent, name).also { if (!it.isDirectory && !it.mkdir() && !it.isDirectory) throw CannotCreate(name) }
        }
        val name = safeName(file.name, nameLength(folder))
        return try {
            if (sameDrive(file, folder)) moveUnique(file, folder, name) else copyUnique(file, folder, name)
        } catch (e: FileSystemException) {
            throw CannotSave(name, e)
        }
    }

    private fun sameDrive(file: File, folder: File) =
        runCatching { Files.getFileStore(file.toPath()) == Files.getFileStore(folder.toPath()) }.getOrDefault(false)

    private fun copyUnique(file: File, folder: File, name: String): File {
        if (folder.usableSpace in 1 until file.length()) throw NoSpace(folder)
        val id = UUID.randomUUID().toString()
        val copy = File(folder, id + PART)
        val note = File(journal.apply { mkdirs() }, id).apply { writeText(copy.absolutePath) }
        try {
            Files.copy(file.toPath(), copy.toPath())
            return moveUnique(copy, folder, name).also { file.delete() }
        } finally {
            // The drive may have been pulled out; then the note stays and the next start tidies up.
            if (copy.delete() || !copy.exists() && folder.isDirectory) note.delete()
        }
    }

    /** "name.ext", else "name (1).ext" and so on, as the phone names them. */
    private fun moveUnique(file: File, folder: File, name: String): File {
        val base = name.substringBeforeLast('.')
        val ext = name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
        var i = 0
        while (true) {
            val target = File(folder, if (i == 0) name else "$base ($i)$ext")
            i++
            if (target.exists()) continue
            try {
                whileBusy { synchronized(lock) { Files.move(file.toPath(), target.toPath()) } }
                return target
            } catch (_: FileAlreadyExistsException) {
                AppLog.write('D', "FilePlacer", "another download took ${target.name}")
            }
        }
    }

    companion object {
        private const val PART = ".alo-part"
        private const val SEGMENT_LENGTH = 80
        private const val MAX_PATH = 259
        private val lock = Any()
        private val devices = Regex("""(?i)(con|prn|aux|nul|conin\$|conout\$|com[0-9¹²³]|lpt[0-9¹²³])(\..*)?""")

        /** Java can write longer paths, but Explorer and most players cannot open them. */
        private fun nameLength(folder: File) = (MAX_PATH - folder.absolutePath.length - 1 - " (99)".length).coerceIn(40, 180)

        /** The phone's rules, and what only Windows forbids: device names, a space or dot at the end. */
        fun safeName(name: String, maxLength: Int): String {
            val clean = FileNames.sanitize(name, maxLength)
                // Cutting may have split an emoji.
                .replace(Regex("[\\ud800-\\udbff](?![\\udc00-\\udfff])|(?<![\\ud800-\\udbff])[\\udc00-\\udfff]"), "")
                .trimEnd(' ', '.').ifEmpty { "download" }
            return if (devices.matches(clean)) "_$clean" else clean
        }
    }
}
