package com.alo.downloader.net

import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import java.io.DataInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** Requests to a host that does not exist, answered by small proxies on this machine. */
class HttpProxyTest {
    private val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
    private val logins = CopyOnWriteArrayList<String>()

    @After fun stop() = server.close()

    private fun serve(handle: (Socket) -> Unit) = thread(isDaemon = true) {
        while (!server.isClosed) runCatching { server.accept().use(handle) }
    }

    private fun DataInputStream.headers(): List<String> =
        generateSequence { @Suppress("DEPRECATION") readLine()?.takeIf { it.isNotEmpty() } }.toList()

    private fun Socket.answer(status: String, extra: String = "") =
        getOutputStream().run { write("HTTP/1.1 $status\r\n${extra}Content-Length: 2\r\nConnection: close\r\n\r\nok".toByteArray()); flush() }

    private fun get(proxy: String): Int =
        OkHttpClient().withProxy(proxy).newCall(Request.Builder().url("http://site.invalid/file").build()).execute().use { it.code }

    private fun serveHttp(user: String, password: String) = serve { socket ->
        val expected = "Basic " + Base64.getEncoder().encodeToString("$user:$password".toByteArray())
        val login = DataInputStream(socket.getInputStream()).headers()
            .firstOrNull { it.startsWith("Proxy-Authorization:", ignoreCase = true) }?.substringAfter(':')?.trim()
        login?.let { logins += it }
        if (login == expected) socket.answer("200 OK") else socket.answer("407 Login", "Proxy-Authenticate: Basic realm=\"p\"\r\n")
    }

    @Test
    fun `signs in to an http proxy`() {
        serveHttp("me@corp", "p:w")
        assertEquals(200, get("http://me%40corp:p:w@127.0.0.1:${server.localPort}"))
    }

    @Test
    fun `gives up when an http proxy refuses the login`() {
        serveHttp("me", "right")
        assertEquals(407, get("http://me:wrong@127.0.0.1:${server.localPort}"))
        assertEquals(1, logins.size)
    }

    @Test
    fun `signs in to a socks proxy, which looks the site up itself`() {
        serve { socket ->
            val input = DataInputStream(socket.getInputStream())
            val out = socket.getOutputStream()
            input.readByte(); input.skipBytes(input.readByte().toInt())
            out.write(byteArrayOf(5, 2)); out.flush()
            input.readByte()
            val user = ByteArray(input.readByte().toInt()).also(input::readFully).decodeToString()
            val password = ByteArray(input.readByte().toInt()).also(input::readFully).decodeToString()
            out.write(byteArrayOf(1, 0)); out.flush()
            input.skipBytes(4)
            val host = ByteArray(input.readByte().toInt()).also(input::readFully).decodeToString()
            input.skipBytes(2)
            logins += "$user:$password > $host"
            out.write(byteArrayOf(5, 0, 0, 1, 0, 0, 0, 0, 0, 0)); out.flush()
            input.headers()
            socket.answer("200 OK")
        }
        assertEquals(200, get("socks5://me:pw@127.0.0.1:${server.localPort}"))
        assertEquals(listOf("me:pw > site.invalid"), logins)
    }

    @Test
    fun `no proxy leaves the client as it is`() {
        val client = OkHttpClient()
        assertSame(client, client.withProxy(null))
        assertSame(client, client.withProxy(""))
    }
}
