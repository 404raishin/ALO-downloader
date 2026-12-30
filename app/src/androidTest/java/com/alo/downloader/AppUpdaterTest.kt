package com.alo.downloader

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.alo.downloader.data.settings.SettingsRepository
import com.alo.downloader.data.settings.settingsStore
import com.alo.downloader.update.ApkPackages
import com.alo.downloader.update.AppUpdateConfig
import com.alo.downloader.update.AppUpdateProblem
import com.alo.downloader.update.AppUpdateState
import com.alo.downloader.update.AppUpdater
import com.alo.downloader.update.sha256
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/** The updater against a server on the device. The real update is in tools/update-test.py. */
@RunWith(AndroidJUnit4::class)
class AppUpdaterTest {
    private val server = Server()
    private val dir = File(Fixtures.context.filesDir, "updates")
    private val name = "ALO-v0.1.0-beta.23-x-release.apk"

    @Before
    fun clean() { dir.deleteRecursively() }

    @After
    fun stop() { server.close(); dir.deleteRecursively() }

    private fun updater(installed: String = "0.1.0-beta.22") = AppUpdater(
        OkHttpClient(),
        SettingsRepository(Fixtures.context.settingsStore),
        ApkPackages(Fixtures.context, AppUpdateConfig("${server.base}/feed", installed, "x")),
    )

    private fun publish(apk: ByteArray, sha: String? = null) {
        val file = File(Fixtures.context.cacheDir, "published").apply { writeBytes(apk) }
        server.files["/apk"] = apk
        server.files["/sums"] = "${sha ?: file.sha256()}  $name\n".toByteArray()
        server.files["/feed"] = """[{"tag_name":"v0.1.0-beta.23","assets":[
            {"name":"$name","size":${apk.size},"browser_download_url":"${server.base}/apk"},
            {"name":"SHA256SUMS.txt","browser_download_url":"${server.base}/sums"}]}]""".toByteArray()
    }

    private suspend fun AppUpdater.found() = (check() as AppUpdateState.Available).release

    @Test
    fun findsANewVersionAndOnlyANewOne() = runBlocking {
        publish(ByteArray(10))
        assertEquals("0.1.0-beta.23", updater().found().version)
        assertEquals(AppUpdateState.UpToDate, updater("0.1.0-beta.23").check())
    }

    @Test
    fun aFailedCheckSaysSoAndKeepsWhatIsKnown() = runBlocking {
        val updater = updater()
        assertEquals(AppUpdateState.CheckFailed, updater.check())
        publish(ByteArray(10))
        val known = updater.check()
        assertTrue("$known", known is AppUpdateState.Available)
        server.close()
        assertEquals(known, updater.check())
    }

    @Test
    fun aBrokenDownloadGoesOnWhereItStopped() = runBlocking {
        val apk = ByteArray(300_000) { (it % 251).toByte() }
        publish(apk)
        server.cutAfter = 100_000
        val updater = updater()
        val release = updater.found()
        assertEquals(AppUpdateProblem.NETWORK, updater.download(release))
        assertEquals(AppUpdateState.Available(release, AppUpdateProblem.NETWORK), updater.state.value)
        val part = File(dir, "$name.part").length()
        assertTrue("$part", part in 1..100_000)
        server.cutAfter = null
        // Complete and with the right checksum, so it is only refused for not being an APK.
        assertEquals(AppUpdateProblem.DAMAGED, updater.download(release))
        assertEquals(listOf(null, "bytes=$part-"), server.ranges)
        assertFalse(File(dir, "$name.part").exists())
    }

    @Test
    fun refusesAWrongChecksumAndAnotherApp() = runBlocking {
        publish(ByteArray(10), sha = "0".repeat(64))
        val updater = updater()
        assertEquals(AppUpdateProblem.DAMAGED, updater.download(updater.found()))
        // A real APK, but of the test app.
        publish(File(InstrumentationRegistry.getInstrumentation().context.packageCodePath).readBytes())
        val other = updater()
        assertEquals(AppUpdateProblem.DAMAGED, other.download(other.found()))
        assertNull(dir.listFiles()?.firstOrNull())
    }

    @Test
    fun aFinishedDownloadIsStillThereAfterARestartWithoutNetwork() = runBlocking {
        val file = File(dir.apply { mkdirs() }, name).apply { writeBytes(ByteArray(10)) }
        File(dir, "ALO-v0.1.0-beta.21-x-release.apk").writeBytes(ByteArray(10))
        server.close()
        val updater = updater()
        val state = updater.check()
        assertTrue("$state", state is AppUpdateState.Ready && state.file == file && state.release.version == "0.1.0-beta.23")
    }

    /** Just enough HTTP: GET, Range, and a connection that breaks off after [cutAfter] bytes. */
    private class Server : AutoCloseable {
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val base = "http://127.0.0.1:${socket.localPort}"
        val files = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
        val ranges: MutableList<String?> = java.util.Collections.synchronizedList(mutableListOf())
        @Volatile var cutAfter: Int? = null

        init {
            thread(isDaemon = true) {
                while (true) {
                    val client = try { socket.accept() } catch (e: java.io.IOException) { break }
                    runCatching { client.use(::answer) }
                }
            }
        }

        private fun answer(client: Socket) {
            val lines = client.getInputStream().bufferedReader().let { r -> generateSequence { r.readLine()?.ifEmpty { null } }.toList() }
            val path = lines.first().split(' ')[1]
            val out = client.getOutputStream()
            val body = files[path] ?: return out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            val range = lines.firstOrNull { it.startsWith("Range:", ignoreCase = true) }?.substringAfter(':')?.trim()
            if (path == "/apk") ranges += range
            val from = range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
            val status = if (range == null) "200 OK" else "206 Partial Content"
            out.write("HTTP/1.1 $status\r\nContent-Length: ${body.size - from}\r\nConnection: close\r\n\r\n".toByteArray())
            val end = if (path == "/apk") cutAfter?.let { minOf(body.size, from + it) } ?: body.size else body.size
            out.write(body, from, end - from)
            out.flush()
        }

        override fun close() = socket.close()
    }
}
