package com.alo.downloader.host.browser

import com.alo.downloader.core.cookie.CookieEntry
import com.sun.jna.Platform
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeNotNull
import org.junit.rules.ExternalResource
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.Executors

/** A browser and a small website for it; skips the test where no browser is installed. */
class BrowserTestRule : ExternalResource() {
    lateinit var executable: File
        private set

    /** Windows user names may hold anything. */
    val root: File by lazy { Files.createTempDirectory("ALO 浏览器 é ").toFile() }
    val profile by lazy { File(root, "hidden profile") }
    val loginProfile by lazy { File(root, "login") }

    val answers = mutableMapOf<String, (HttpExchange) -> Unit>()
    val asked: MutableList<Pair<String, Map<String, List<String>>>> = java.util.Collections.synchronizedList(mutableListOf())
    private lateinit var server: HttpServer
    private val before = ownBrowsers()

    val port: Int get() = server.address.port
    val site: String get() = "http://127.0.0.1:$port"

    /** For the browser another site than [site], so its frames run apart. */
    val otherSite: String get() = "http://localhost:$port"

    fun hidden(idleMs: Long = 30_000) = HiddenBrowser(profile, idleMs, ARGS) { executable }

    fun page(path: String, html: String, status: Int = 200, vararg headers: Pair<String, String>) {
        answers[path] = { it.answer(status, html, "text/html; charset=utf-8", *headers) }
    }

    /** Serves the repository's testdata/[name] as /testdata/[name]. */
    fun fixture(name: String): String {
        val folder = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "testdata") }.first { it.isDirectory }
        val type = if (name.endsWith(".html")) "text/html" else "application/octet-stream"
        answers["/testdata/$name"] = { exchange ->
            exchange.responseHeaders.add("Content-Type", type)
            val bytes = File(folder, name).readBytes()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        return "$site/testdata/$name"
    }

    override fun before() {
        val found = BrowserFinder.find()
        assumeNotNull(found)
        executable = found!!
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/") { exchange ->
            asked += exchange.requestURI.toString() to exchange.requestHeaders.toMap()
            val answer = answers[exchange.requestURI.path]
            if (answer != null) answer(exchange) else exchange.answer(404, "nothing here", "text/plain")
        }
        server.start()
    }

    override fun after() {
        if (!::server.isInitialized) return
        server.stop(0)
        // Every test closes what it opened; the helper processes follow a moment later.
        val end = System.currentTimeMillis() + 10_000
        while (ownBrowsers().size > before.size && System.currentTimeMillis() < end) Thread.sleep(100)
        val left = ownBrowsers() - before
        check(left.isEmpty()) { "browser processes left: ${left.map { it.pid() to it.info().command().orElse("?") }}" }
        // Windows frees the files a moment after the processes.
        while (!root.deleteRecursively()) {
            check(System.currentTimeMillis() < end) { "still in use: ${root.walkBottomUp().firstOrNull { it.isFile }}" }
            Thread.sleep(200)
        }
    }

    /** The hidden browser's process, once it runs. */
    fun browserPid(): Long? = File(profile, "alo-process.txt").takeIf { it.isFile }?.readText()?.substringBefore(' ')?.toLongOrNull()

    /** Everything below this test's own process, so the computer's other browsers do not count. */
    private fun ownBrowsers(): Set<ProcessHandle> = ProcessHandle.current().descendants().toList().toSet()

    companion object {
        /** A window needs a desktop, which a Linux test computer lacks. */
        val WINDOW_ARGS get() = if (Platform.isWindows()) emptyList() else ARGS + "--headless=new"

        /** A computer of the CI has root as its user, whom Chromium only lets in without its sandbox. */
        val ARGS = if (!Platform.isWindows() && System.getProperty("user.name") == "root") listOf("--no-sandbox") else emptyList()

        fun HttpExchange.answer(status: Int, body: String, type: String, vararg headers: Pair<String, String>) {
            responseHeaders.add("Content-Type", type)
            headers.forEach { (name, value) -> responseHeaders.add(name, value) }
            val bytes = body.toByteArray()
            sendResponseHeaders(status, bytes.size.toLong())
            responseBody.use { it.write(bytes) }
        }

        /** Edge gets cookies of its own from Microsoft's start page. */
        suspend fun BrowserInstance.testCookies() = cookies().filter { it.domain.endsWith(".example") || it.domain.endsWith("example.com") || it.domain == "127.0.0.1" }

        suspend fun until(what: String, timeoutMs: Long = 10_000, condition: suspend () -> Boolean) {
            try {
                withTimeout(timeoutMs) { while (!condition()) delay(50) }
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                throw AssertionError("never happened: $what")
            }
        }

        fun cookie(domain: String, name: String, value: String, expiresIn: Long = 3_600, httpOnly: Boolean = false, path: String = "/") = CookieEntry(
            domain = domain, includeSubdomains = domain.startsWith("."), path = path, secure = true,
            expiresAt = if (expiresIn == 0L) 0 else System.currentTimeMillis() / 1000 + expiresIn, name = name, value = value, httpOnly = httpOnly,
        )
    }
}
