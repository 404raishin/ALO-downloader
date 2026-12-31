package com.alo.downloader.host.windows

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread

class SecretStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val file get() = File(folder.root, "deep/logins.bin")

    private class Xor(private val key: Int, var broken: Boolean = false) : SecretCipher {
        override fun seal(plain: ByteArray) = if (broken) throw IllegalStateException("no") else flip(plain) + key.toByte()
        override fun open(sealed: ByteArray) =
            if (sealed.isEmpty() || sealed.last() != key.toByte()) throw IllegalStateException("wrong key") else flip(sealed.copyOf(sealed.size - 1))
        private fun flip(bytes: ByteArray) = ByteArray(bytes.size) { (bytes[it].toInt() xor key).toByte() }
    }

    @Test
    fun `keeps values over a restart, sealed`() {
        SecretStore(file, Xor(7)).edit(mapOf("a" to "密码 1", "b" to "2"))
        val again = SecretStore(file, Xor(7))
        assertEquals("密码 1", again.get("a"))
        again.edit(mapOf("b" to null))
        assertNull(SecretStore(file, Xor(7)).get("b"))
        assertFalse(file.readText().contains("密码"))
        assertEquals(listOf(file.name), file.parentFile.list()!!.toList())
    }

    @Test
    fun `an unreadable file is kept, and only set aside when something new is saved`() {
        SecretStore(file, Xor(7)).edit(mapOf("a" to "1"))
        val before = file.readBytes()
        val other = SecretStore(file, Xor(9))
        assertNull(other.get("a"))
        assertArrayEquals(before, file.readBytes())
        assertEquals("1", SecretStore(file, Xor(7)).get("a"))

        other.edit(mapOf("a" to "new"))
        assertEquals("new", SecretStore(file, Xor(9)).get("a"))
        val aside = file.parentFile.listFiles()!!.single { "unreadable" in it.name }
        assertArrayEquals(before, aside.readBytes())
    }

    @Test
    fun `a file that cannot be read just now is neither forgotten nor replaced`() {
        SecretStore(file, Xor(7)).edit(mapOf("a" to "1"))
        val away = File(folder.root, "away")
        file.renameTo(away)
        file.mkdir()
        val store = SecretStore(file, Xor(7))
        assertNull(store.get("a"))
        assertThrows(IOException::class.java) { store.edit(mapOf("b" to "2")) }
        file.delete()
        away.renameTo(file)
        assertEquals("1", store.get("a"))
        store.edit(mapOf("b" to "2"))
        assertEquals("1", SecretStore(file, Xor(7)).get("a"))
        assertEquals(listOf(file.name), file.parentFile.list()!!.toList())
    }

    @Test
    fun `a crash while writing leaves the old values`() {
        SecretStore(file, Xor(7)).edit(mapOf("a" to "1"))
        File(file.parentFile, file.name + ".tmp").writeBytes(ByteArray(3))
        val store = SecretStore(file, Xor(7))
        assertEquals("1", store.get("a"))
        store.edit(mapOf("a" to "2"))
        assertEquals("2", SecretStore(file, Xor(7)).get("a"))
    }

    @Test
    fun `says when it could not save, and does not pretend it did`() {
        val cipher = Xor(7)
        val store = SecretStore(file, cipher)
        store.edit(mapOf("a" to "1"))
        cipher.broken = true
        assertThrows(IOException::class.java) { store.edit(mapOf("a" to "2")) }
        assertEquals("1", store.get("a"))
    }

    @Test
    fun `many threads lose nothing`() {
        val store = SecretStore(file, Xor(7))
        (1..8).map { t -> thread { repeat(20) { store.edit(mapOf("$t-$it" to "x")) } } }.forEach { it.join() }
        val again = SecretStore(file, Xor(7))
        for (t in 1..8) for (i in 0 until 20) assertEquals("x", again.get("$t-$i"))
    }
}
