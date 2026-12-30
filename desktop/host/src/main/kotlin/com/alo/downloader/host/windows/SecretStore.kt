package com.alo.downloader.host.windows

import com.alo.downloader.host.AppLog
import com.sun.jna.platform.win32.Crypt32Util
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

interface SecretCipher {
    fun seal(plain: ByteArray): ByteArray

    /** @throws Exception when it was sealed by another user or computer, or is damaged. */
    fun open(sealed: ByteArray): ByteArray

    companion object {
        /** Windows' own protection (DPAPI): only this Windows user can open it. Null elsewhere. */
        fun ofThisUser(): SecretCipher? = if (onWindows) Dpapi else null
    }
}

private object Dpapi : SecretCipher {
    private const val CRYPTPROTECT_UI_FORBIDDEN = 1

    override fun seal(plain: ByteArray): ByteArray = Crypt32Util.cryptProtectData(plain, CRYPTPROTECT_UI_FORBIDDEN)

    override fun open(sealed: ByteArray): ByteArray = Crypt32Util.cryptUnprotectData(sealed, CRYPTPROTECT_UI_FORBIDDEN)
}

/** Named secrets in one sealed file. */
class SecretStore(private val file: File, private val cipher: SecretCipher) {
    private var values: Map<String, String>? = null
    private var unreadable = false

    /** The saved secrets exist but cannot be opened. They are kept, also when new ones are saved. */
    val isUnreadable: Boolean
        @Synchronized get() {
            load()
            return unreadable
        }

    @Synchronized
    fun get(name: String): String? = load()[name]

    /** Saves all [changes] or none; null removes. @throws IOException when they could not be saved. */
    @Synchronized
    fun edit(changes: Map<String, String?>) {
        val next = load().toMutableMap()
        for ((name, value) in changes) if (value == null) next -= name else next[name] = value
        if (next == values) return
        write(next)
        values = next
    }

    private fun load(): Map<String, String> = values ?: read().also { values = it }

    private fun read(): Map<String, String> {
        if (!file.exists()) return emptyMap()
        return try {
            Json.decodeFromString(FORMAT, String(cipher.open(file.readBytes())))
        } catch (e: Exception) {
            AppLog.write('E', "SecretStore", "Cannot open ${file.name}; it is kept", e)
            unreadable = true
            emptyMap()
        }
    }

    private fun write(next: Map<String, String>) {
        val sealed = try {
            cipher.seal(Json.encodeToString(FORMAT, next).toByteArray())
        } catch (e: Exception) {
            throw IOException("cannot protect the saved logins", e)
        }
        val folder = file.absoluteFile.parentFile.apply { mkdirs() }
        // Only now, so a Windows that opens it again at the next start loses nothing.
        if (unreadable) {
            move(file, File(folder, "${file.name}.unreadable-${System.currentTimeMillis()}"))
            unreadable = false
        }
        val temp = File(folder, file.name + ".tmp")
        FileOutputStream(temp).use {
            it.write(sealed)
            it.fd.sync()
        }
        move(temp, file)
    }

    /** A virus scanner may hold a new file for a moment. */
    private fun move(from: File, to: File) {
        repeat(MOVE_TRIES - 1) {
            try {
                Files.move(from.toPath(), to.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
                return
            } catch (_: AccessDeniedException) {
                Thread.sleep(50)
            }
        }
        Files.move(from.toPath(), to.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    }

    private companion object {
        const val MOVE_TRIES = 10
        val FORMAT = MapSerializer(String.serializer(), String.serializer())
    }
}
