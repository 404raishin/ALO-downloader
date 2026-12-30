package com.alo.downloader.host.python

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Collections
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/** A website on this computer: the files of [folder] and what [add] puts there. */
class TestSite(private val folder: File) : AutoCloseable {
    data class Request(val path: String, val range: String?, val agent: String?)

    private class Page(val type: String, val bytes: ByteArray, val bytesPerSecond: Int?)

    private val pages = Collections.synchronizedMap(mutableMapOf<String, Page>())
    private val pool = Executors.newCachedThreadPool()
    val requests: MutableList<Request> = Collections.synchronizedList(mutableListOf())
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        executor = pool
        createContext("/") { exchange ->
            val path = URLDecoder.decode(exchange.requestURI.rawPath, "UTF-8").removePrefix("/")
            val range = exchange.requestHeaders.getFirst("Range")
            requests += Request(path, range, exchange.requestHeaders.getFirst("User-Agent"))
            val page = pages[path] ?: File(folder, path).takeIf { it.isFile }?.let { Page(type(path), it.readBytes(), null) }
            runCatching {
                if (page == null) return@runCatching exchange.sendResponseHeaders(404, -1)
                val size = page.bytes.size
                val (from, to) = range?.let { Regex("""bytes=(\d+)-(\d*)""").find(it) }
                    ?.let { it.groupValues[1].toInt() to (it.groupValues[2].toIntOrNull() ?: (size - 1)) } ?: (0 to size - 1)
                exchange.responseHeaders.add("Content-Type", page.type)
                exchange.responseHeaders.add("Accept-Ranges", "bytes")
                if (range != null) exchange.responseHeaders.add("Content-Range", "bytes $from-$to/$size")
                val head = exchange.requestMethod == "HEAD"
                exchange.sendResponseHeaders(if (range != null) 206 else 200, if (head) -1 else (to - from + 1).toLong())
                if (head) return@runCatching
                val step = page.bytesPerSecond?.div(20) ?: size
                var at = from
                while (at <= to) {
                    val n = minOf(step, to - at + 1)
                    exchange.responseBody.write(page.bytes, at, n)
                    exchange.responseBody.flush()
                    at += n
                    if (page.bytesPerSecond != null) Thread.sleep(50)
                }
            }
            exchange.close()
        }
        start()
    }

    fun url(path: String) = "http://127.0.0.1:${server.address.port}/" +
        path.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }

    fun add(path: String, bytes: ByteArray, bytesPerSecond: Int? = null): String {
        pages[path] = Page(type(path), bytes, bytesPerSecond)
        return url(path)
    }

    fun html(path: String, head: String = "", body: String = "") =
        add(path, "<!DOCTYPE html><html><head><meta charset=\"utf-8\">$head</head><body>$body</body></html>".toByteArray())

    private fun type(path: String) = when (path.substringAfterLast('.').lowercase()) {
        "html" -> "text/html; charset=utf-8"
        "mp4" -> "video/mp4"
        "m3u8" -> "application/vnd.apple.mpegurl"
        "png" -> "image/png"
        "vtt" -> "text/vtt"
        else -> "application/octet-stream"
    }

    override fun close() {
        server.stop(0)
        pool.shutdownNow()
    }
}

/** An HTTP proxy that answers every request itself and remembers the addresses asked for. */
class TestProxy(private val answer: ByteArray) : AutoCloseable {
    private val socket = ServerSocket(0)
    val addresses: MutableList<String> = Collections.synchronizedList(mutableListOf())
    val url = "http://127.0.0.1:${socket.localPort}"

    init {
        thread(isDaemon = true) {
            runCatching {
                while (true) socket.accept().use { client ->
                    val head = generateSequence(client.getInputStream().bufferedReader()::readLine).takeWhile { it.isNotEmpty() }.toList()
                    addresses += head.first().split(' ')[1]
                    client.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Type: video/mp4\r\nContent-Length: ${answer.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        if (!head.first().startsWith("HEAD")) write(answer)
                        flush()
                    }
                }
            }
        }
    }

    override fun close() = socket.close()
}
