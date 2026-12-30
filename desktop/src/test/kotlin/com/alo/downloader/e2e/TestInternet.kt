package com.alo.downloader.e2e

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.security.KeyStore
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Made-up websites under real names, for a computer of the CI only: this computer's hosts file sends
 * the names to a server here, whose certificates Windows and Java are told to trust. So ALO asks
 * "instagram.com" as always and no real site is contacted.
 */
object TestInternet {
    class Seen(val host: String, val path: String, val method: String, val headers: Map<String, String>) {
        override fun toString() = "$method $host$path"
    }

    private class Stored(val type: String, val bytes: ByteArray, val bytesPerSecond: Int?)

    const val SITE = "alo-test.example"
    const val CDN = "scontent.cdninstagram.com"
    private val NAMES = listOf(
        SITE, "second.example", "www.instagram.com", "instagram.com", CDN, "www.threads.com", "threads.com",
        "t.me", "cdn4.telesco.pe", "api.github.com", "github.com", "pypi.org", "files.pythonhosted.org",
    )
    private val HOSTS = File(System.getenv("SystemRoot") ?: "/", "System32/drivers/etc/hosts")
    private const val MARK = " # ALO test"
    private const val PASSWORD = "alo-test"

    private val files = ConcurrentHashMap<String, Stored>()
    private val answers = ConcurrentHashMap<String, (HttpExchange) -> Unit>()
    val seen: MutableList<Seen> = Collections.synchronizedList(mutableListOf())

    /** The slow files being sent now, one entry for each transfer, and the most different ones there were since [clear]. */
    private val now = mutableListOf<Stored>()
    val most = AtomicInteger()

    val testdata: File = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "testdata") }.first { it.isDirectory }

    /** Before anything in this process uses the network. */
    fun start(folder: File) {
        val (keys, trusted) = certificates(folder)
        System.setProperty("javax.net.ssl.trustStore", trusted.path)
        System.setProperty("javax.net.ssl.trustStorePassword", PASSWORD)
        val context = SSLContext.getInstance("TLS")
        context.init(KeyManagerFactory.getInstance("PKIX").apply { init(keys, PASSWORD.toCharArray()) }.keyManagers, null, null)
        val plain = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 80), 0)
        val sealed = HttpsServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 443), 0)
        sealed.httpsConfigurator = HttpsConfigurator(context)
        for (server in listOf(plain, sealed)) {
            server.executor = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
            server.createContext("/", ::answer)
            server.start()
        }
        val own = HOSTS.readLines().filterNot { it.endsWith(MARK) }
        HOSTS.writeText((own + NAMES.map { "127.0.0.1 $it$MARK" }).joinToString("\r\n") + "\r\n")
        Runtime.getRuntime().addShutdownHook(Thread { HOSTS.writeText(own.joinToString("\r\n") + "\r\n") })
        run("ipconfig", "/flushdns")
    }

    /** The server's keys, and the file with the authorities Java trusts anyway plus the made-up one. */
    private fun certificates(folder: File): Pair<KeyStore, File> {
        folder.mkdirs()
        fun keytool(store: String, vararg args: String) = run(
            File(System.getProperty("java.home"), "bin/keytool").path, *args,
            "-keystore", File(folder, store).path, "-storepass", PASSWORD, "-storetype", "PKCS12",
        )
        fun file(name: String) = File(folder, name).path
        keytool("root.p12", "-genkeypair", "-alias", "root", "-keyalg", "RSA", "-dname", "CN=ALO test authority (not for real use)", "-ext", "bc:c", "-ext", "ku:c=keyCertSign", "-validity", "2")
        keytool("root.p12", "-exportcert", "-alias", "root", "-file", file("root.cer"))
        keytool("site.p12", "-genkeypair", "-alias", "site", "-keyalg", "RSA", "-dname", "CN=ALO test site", "-validity", "2")
        keytool("site.p12", "-certreq", "-alias", "site", "-file", file("site.csr"))
        val names = NAMES.joinToString(",") { "dns:$it" }
        keytool("root.p12", "-gencert", "-alias", "root", "-infile", file("site.csr"), "-outfile", file("site.cer"), "-ext", "san=$names", "-ext", "eku=serverAuth", "-validity", "2")
        keytool("site.p12", "-importcert", "-noprompt", "-alias", "root", "-file", file("root.cer"))
        keytool("site.p12", "-importcert", "-noprompt", "-alias", "site", "-file", file("site.cer"))
        run("certutil", "-f", "-addstore", "Root", file("root.cer"))
        val site = store(File(folder, "site.p12"))
        val usual = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(null as KeyStore?) }
        val trusted = KeyStore.getInstance("PKCS12").apply { load(null, null) }
        (usual.trustManagers.first() as X509TrustManager).acceptedIssuers.forEachIndexed { i, it -> trusted.setCertificateEntry("usual-$i", it) }
        trusted.setCertificateEntry("alo-test", site.getCertificate("root"))
        val target = File(folder, "trusted.p12")
        target.outputStream().use { trusted.store(it, PASSWORD.toCharArray()) }
        return site to target
    }

    private fun store(file: File) = KeyStore.getInstance("PKCS12").apply { file.inputStream().use { load(it, PASSWORD.toCharArray()) } }

    fun run(vararg command: String): String {
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor() == 0) { "${command.toList()}: $output" }
        return output
    }

    fun clear() {
        files.clear()
        answers.clear()
        seen.clear()
        most.set(0)
        testdata.walk().filter { it.isFile }.forEach { file("$SITE/" + it.relativeTo(testdata).invariantSeparatorsPath, it.readBytes()) }
    }

    /** Puts a file at [address], "host/path"; [bytesPerSecond] makes it slow. Returns its http address. */
    fun file(address: String, bytes: ByteArray, bytesPerSecond: Int? = null, type: String = type(address)): String {
        files[address] = Stored(type, bytes, bytesPerSecond)
        answers.remove(address)
        return "http://$address"
    }

    fun page(address: String, body: String, head: String = "") =
        file(address, "<!DOCTYPE html><html><head><meta charset=\"utf-8\">$head</head><body>$body</body></html>".toByteArray(), type = "text/html; charset=utf-8")

    fun answer(address: String, handler: (HttpExchange) -> Unit) {
        answers[address] = handler
    }

    fun asked(address: String): List<Seen> = synchronized(seen) { seen.filter { it.host + it.path == address } }

    private fun answer(exchange: HttpExchange) {
        val host = exchange.requestHeaders.getFirst("Host").orEmpty().substringBefore(':')
        val path = URLDecoder.decode(exchange.requestURI.rawPath, "UTF-8")
        seen += Seen(host, path, exchange.requestMethod, exchange.requestHeaders.entries.associate { it.key.lowercase() to it.value.joinToString("; ") })
        val own = answers[host + path]
        val file = files[host + path]
        // Whoever cancels a download hangs up.
        runCatching {
            when {
                own != null -> own(exchange)
                file != null -> send(exchange, file)
                else -> exchange.sendResponseHeaders(404, -1)
            }
        }
        exchange.close()
    }

    private fun send(exchange: HttpExchange, file: Stored) {
        val size = file.bytes.size
        val range = exchange.requestHeaders.getFirst("Range")?.let { Regex("""bytes=(\d+)-(\d*)""").find(it) }?.groupValues
        val from = range?.get(1)?.toInt() ?: 0
        val to = range?.get(2)?.toIntOrNull()?.coerceAtMost(size - 1) ?: (size - 1)
        exchange.responseHeaders.add("Content-Type", file.type)
        exchange.responseHeaders.add("Accept-Ranges", "bytes")
        if (from >= size) return exchange.sendResponseHeaders(416, -1)
        if (range != null) exchange.responseHeaders.add("Content-Range", "bytes $from-$to/$size")
        val head = exchange.requestMethod == "HEAD"
        exchange.sendResponseHeaders(if (range != null) 206 else 200, if (head) -1 else (to - from + 1).toLong())
        if (head) return
        if (file.bytesPerSecond != null) synchronized(now) { now += file; most.accumulateAndGet(now.distinct().size, ::maxOf) }
        try {
            val step = file.bytesPerSecond?.div(20) ?: size
            var at = from
            while (at <= to) {
                val n = minOf(step, to - at + 1)
                exchange.responseBody.write(file.bytes, at, n)
                exchange.responseBody.flush()
                at += n
                if (file.bytesPerSecond != null) Thread.sleep(50)
            }
        } finally {
            if (file.bytesPerSecond != null) synchronized(now) { now -= file }
        }
    }

    private fun type(address: String) = when (address.substringAfterLast('.').lowercase()) {
        "html" -> "text/html; charset=utf-8"
        "mp4" -> "video/mp4"
        "m3u8" -> "application/vnd.apple.mpegurl"
        "png" -> "image/png"
        "jpg" -> "image/jpeg"
        "vtt" -> "text/vtt"
        "json" -> "application/json"
        else -> "application/octet-stream"
    }

    fun HttpExchange.reply(status: Int, body: String, type: String = "text/html; charset=utf-8", vararg headers: Pair<String, String>) {
        responseHeaders.add("Content-Type", type)
        headers.forEach { (name, value) -> responseHeaders.add(name, value) }
        val bytes = body.toByteArray()
        sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isNotEmpty()) responseBody.write(bytes)
    }
}
