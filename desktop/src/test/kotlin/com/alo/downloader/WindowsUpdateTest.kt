package com.alo.downloader

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.alo.downloader.data.settings.SettingsRepository
import com.alo.downloader.update.AppUpdateProblem
import com.alo.downloader.update.AppUpdateState
import com.alo.downloader.update.AppUpdater
import com.alo.downloader.update.WindowsPackages
import com.alo.downloader.update.sha256
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetSocketAddress

/** The updater against a server on this computer. The real installer is in tools/test-installer.py. */
class WindowsUpdateTest {
    @get:Rule val folder = TemporaryFolder()
    private val files = mutableMapOf<String, ByteArray>()
    private val ranges = mutableListOf<String?>()
    private var cutAfter: Int? = null
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { exchange ->
            val body = files.getValue(exchange.requestURI.path)
            val range = exchange.requestHeaders.getFirst("Range")
            if (exchange.requestURI.path == "/msi") ranges += range
            val from = range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
            exchange.sendResponseHeaders(if (range == null) 200 else 206, (body.size - from).toLong())
            val end = cutAfter?.takeIf { exchange.requestURI.path == "/msi" }?.let { minOf(body.size, from + it) } ?: body.size
            runCatching { exchange.responseBody.apply { write(body, from, end - from); flush() } }
            exchange.close()
        }
        start()
    }
    private val base = "http://127.0.0.1:${server.address.port}"
    private val name = "ALO-windows-v0.1.0-beta.2-x64.msi"
    private val updates get() = File(folder.root, "updates")

    @After fun stop() = server.stop(0)

    private fun updater() = AppUpdater(
        OkHttpClient(),
        SettingsRepository(PreferenceDataStoreFactory.create { File(folder.root, "${System.nanoTime()}.preferences_pb") }),
        WindowsPackages(updates, "$base/feed", "0.1.0-beta.1", isPortable = false),
    )

    private fun publish(msi: ByteArray, sum: String = File(folder.root, "published").apply { writeBytes(msi) }.sha256()) {
        files["/msi"] = msi
        files["/sums"] = "$sum  $name\n".toByteArray()
        files["/feed"] = """[{"tag_name":"windows-v0.1.0-beta.2","assets":[
            {"name":"$name","size":${msi.size},"browser_download_url":"$base/msi"},
            {"name":"SHA256SUMS.txt","browser_download_url":"$base/sums"}]}]""".toByteArray()
    }

    private val msi = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte()) + ByteArray(300_000) { (it % 251).toByte() }

    @Test
    fun `goes on where a download broke off, and is ready after a restart`() = runBlocking {
        publish(msi)
        cutAfter = 100_000
        val updater = updater()
        val release = (updater.check() as AppUpdateState.Available).release
        assertEquals(AppUpdateProblem.NETWORK, updater.download(release))
        val part = File(updates, "$name.part").length()
        assertTrue("$part", part in 1..100_000)
        cutAfter = null
        assertNull(updater.download(release))
        assertEquals(listOf(null, "bytes=$part-"), ranges)
        assertEquals(AppUpdateState.Ready(release, File(updates, name)), updater.state.value)
        files.clear()
        val restarted = updater().check() as AppUpdateState.Ready
        assertEquals("windows-v0.1.0-beta.2", restarted.release.tag)
    }

    @Test
    fun `refuses a wrong checksum and a file that is no installer`() = runBlocking {
        publish(msi, sum = "0".repeat(64))
        val updater = updater()
        assertEquals(AppUpdateProblem.DAMAGED, updater.download((updater.check() as AppUpdateState.Available).release))
        publish(ByteArray(10))
        val other = updater()
        assertEquals(AppUpdateProblem.DAMAGED, other.download((other.check() as AppUpdateState.Available).release))
        assertEquals(emptyList<String>(), updates.list()!!.toList())
    }
}
