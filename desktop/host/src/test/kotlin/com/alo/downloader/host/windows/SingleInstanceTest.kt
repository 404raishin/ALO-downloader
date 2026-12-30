package com.alo.downloader.host.windows

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class SingleInstanceTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun `a second start hands over its arguments, also after a crash of an earlier ALO`() {
        File(folder.root, "running.txt").writeText("1\nold\n1")
        val got = LinkedBlockingQueue<List<String>>()
        val first = SingleInstance.claim(folder.root, emptyList()) { got += it }
        assertNotNull(first)
        // A lock blocks other processes only, so the second start is one.
        assertEquals("handed over", start("https://example.com/视频?a=1&b=\"2\"", "x y"))
        assertEquals(listOf("https://example.com/视频?a=1&b=\"2\"", "x y"), got.poll(5, TimeUnit.SECONDS))
        first!!.close()
        assertEquals("first", start())
    }

    @Test
    fun `stays the only one when nobody keeps the result`() {
        val got = LinkedBlockingQueue<List<String>>()
        SingleInstance.claim(folder.root, emptyList()) { got += it }
        repeat(5) { System.gc(); Thread.sleep(100) }
        assertEquals("handed over", start("x"))
        assertEquals(listOf("x"), got.poll(5, TimeUnit.SECONDS))
    }

    @Test
    fun `nobody without the secret gets through`() {
        val got = LinkedBlockingQueue<List<String>>()
        SingleInstance.claim(folder.root, emptyList()) { got += it }!!.use {
            val port = File(folder.root, "running.txt").readLines()[0].toInt()
            Socket(InetAddress.getLoopbackAddress(), port).use { socket ->
                socket.getOutputStream().write("guess\n[\"https://evil.example\"]".toByteArray())
                socket.shutdownOutput()
                assertEquals(0, socket.getInputStream().readBytes().size)
            }
            assertNull(got.poll(300, TimeUnit.MILLISECONDS))
        }
    }

    private fun start(vararg arguments: String): String {
        // Through a file: the console's code page would change the Chinese.
        val list = File(folder.root, "arguments").apply { writeText(arguments.joinToString("\n")) }
        val java = File(System.getProperty("java.home"), "bin/java").path
        val process = ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), SecondStart::class.java.name, folder.root.path, list.path)
            .redirectError(ProcessBuilder.Redirect.INHERIT).start()
        return process.inputStream.bufferedReader().readLines().last()
    }
}

object SecondStart {
    @JvmStatic
    fun main(args: Array<String>) {
        val claimed = SingleInstance.claim(File(args[0]), File(args[1]).readLines()) { }
        println(if (claimed == null) "handed over" else "first")
    }
}
