package com.alo.downloader.e2e

import com.alo.downloader.core.model.DownloadStatus
import com.alo.downloader.data.settings.SettingKeys
import com.alo.downloader.host.python.PythonTools
import com.alo.downloader.ui.common.AppUpdateViewModel
import com.alo.downloader.ui.settings.EnginesViewModel
import com.alo.downloader.update.AppUpdateState
import com.alo.downloader.update.sha256
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** ALO's and the engines' updates from made-up releases at GitHub's and PyPI's addresses. */
class UpdatesTest : EndToEnd() {
    /** The bundled package again, with another version number. */
    private fun repack(name: String, version: String, versionFile: String): ByteArray {
        val target = File(Shared.media, "$name-$version.zip")
        val python = PythonTools.find()!!.python.path
        val folder = File(web.run(python, "-I", "-X", "utf8", "-c", "import $name, os; print(os.path.dirname($name.__file__))").trim())
        ZipOutputStream(target.outputStream()).use { zip ->
            folder.walk().filter { it.isFile && "__pycache__" !in it.path && it.nameWithoutExtension != "version" }.forEach {
                zip.putNextEntry(ZipEntry("$name/" + it.relativeTo(folder).invariantSeparatorsPath))
                it.inputStream().use { input -> input.copyTo(zip) }
            }
            zip.putNextEntry(ZipEntry("$name/version.py"))
            zip.write(versionFile.toByteArray())
        }
        return target.readBytes()
    }

    private fun sum(bytes: ByteArray) = File(Shared.media, "sum").apply { writeBytes(bytes) }.sha256()

    private fun publishYtDlp(version: String) {
        val app = repack("yt_dlp", version, "__version__ = _pkg_version = '$version'\nRELEASE_GIT_HEAD = VARIANT = UPDATE_HINT = None\nCHANNEL = 'stable'\nORIGIN = 'yt-dlp/yt-dlp'\n")
        web.file("github.com/yt-dlp/yt-dlp", app)
        web.file("github.com/yt-dlp/sums", "${sum(app)}  yt-dlp\n".toByteArray())
        web.file(
            "api.github.com/repos/yt-dlp/yt-dlp/releases/latest",
            """{"tag_name":"$version","assets":[{"name":"yt-dlp","size":${app.size},"browser_download_url":"https://github.com/yt-dlp/yt-dlp"},
               {"name":"SHA2-256SUMS","browser_download_url":"https://github.com/yt-dlp/sums"}]}""".toByteArray(), type = "application/json",
        )
    }

    private fun publishGalleryDl(version: String) {
        val wheel = repack("gallery_dl", version, "__version__ = '$version'\n__variant__ = None\n")
        val name = "gallery_dl-$version-py3-none-any.whl"
        web.file("files.pythonhosted.org/$name", wheel)
        web.file(
            "pypi.org/pypi/gallery-dl/json",
            """{"info":{"version":"$version"},"urls":[{"packagetype":"bdist_wheel","filename":"$name","url":"https://files.pythonhosted.org/$name",
               "digests":{"sha256":"${sum(wheel)}"}}]}""".toByteArray(), type = "application/json",
        )
    }

    @Test
    fun `engines update, work, and go back to the bundled ones`(): Unit = runBlocking {
        val engines = screen<EnginesViewModel>()
        val before = engines.state.first { it.versions != null }.versions!!
        publishYtDlp("2099.01.01")
        publishGalleryDl("99.0")
        engines.updateYtDlp().join()
        assertTrue(engines.state.value.message, "2099.01.01" in engines.state.value.message.orEmpty())
        engines.updateGalleryDl().join()
        assertTrue(engines.state.value.message, "99.0" in engines.state.value.message.orEmpty())
        assertEquals("2099.01.01", app.ytDlp().version())
        download(web.file("${web.SITE}/updated.mp4", Shared.clip))
        web.file("${web.SITE}/updated.png", Shared.picture(640, 640))
        download("http://${web.SITE}/updated.png")
        engines.resetYtDlp().join()
        engines.resetGalleryDl().join()
        val after = screen<EnginesViewModel>().state.first { it.versions != null }.versions!!
        assertEquals(before.ytDlp to before.galleryDl, after.ytDlp to after.galleryDl)
    }

    @Test
    fun `a failure updates the engines once and tries again`(): Unit = runBlocking {
        set(SettingKeys.autoUpdateEngines, true)
        set(SettingKeys.pickMediaItems, false)
        publishYtDlp("2099.02.02")
        publishGalleryDl("99.2")
        val failed = finished(queue(web.page("${web.SITE}/empty.html", "nothing here")).single(), DownloadStatus.FAILED, seconds = 180)
        assertEquals("2099.02.02", app.ytDlp().version())
        assertTrue(failed.attempts, failed.attempts!!.split("→").size >= 4)
        assertEquals(1, web.asked("api.github.com/repos/yt-dlp/yt-dlp/releases/latest").size)
        finished(queue(web.page("${web.SITE}/empty2.html", "nothing here")).single(), DownloadStatus.FAILED)
        assertEquals(1, web.asked("api.github.com/repos/yt-dlp/yt-dlp/releases/latest").size)
        screen<EnginesViewModel>().run { resetYtDlp().join(); resetGalleryDl().join() }
    }

    private val feed = "api.github.com/repos/404raishin/ALO-downloader/releases"
    private val msi = "ALO-windows-v99.0.0-x64.msi"

    private fun publishAlo(bytesPerSecond: Int? = null, sum: String? = null) {
        val file = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte()) + ByteArray(600_000) { (it % 251).toByte() }
        web.file("github.com/alo/$msi", file, bytesPerSecond)
        web.file("github.com/alo/sums", "${sum ?: sum(file)}  $msi\n".toByteArray())
        web.file(
            feed,
            """[{"tag_name":"v98.0.0","assets":[]},{"tag_name":"windows-v99.0.0","prerelease":true,"assets":[
               {"name":"$msi","size":${file.size},"browser_download_url":"https://github.com/alo/$msi"},
               {"name":"SHA256SUMS.txt","browser_download_url":"https://github.com/alo/sums"}]}]""".toByteArray(), type = "application/json",
        )
    }

    /** Everything the card goes through; the installation itself is in tools/test-installer.py. */
    @Test
    fun `a new ALO is found, downloaded, cancelled, refused when damaged, and ready`(): Unit = runBlocking {
        val card = screen<AppUpdateViewModel>()
        card.check().join()
        assertEquals(AppUpdateState.CheckFailed, card.state.value)
        web.file(feed, "[]".toByteArray())
        card.check().join()
        assertEquals(AppUpdateState.UpToDate, card.state.value)

        publishAlo(bytesPerSecond = 200_000)
        card.check().join()
        val release = (card.state.value as AppUpdateState.Available).release
        assertEquals("99.0.0", release.version)
        assertTrue(card.onHome.first { it })
        card.download(release).join()
        until("it shows percents") { ((card.state.value as? AppUpdateState.Downloading)?.percent ?: 0) > 10 }
        card.cancel(release)
        until("it is offered again") { card.state.value == AppUpdateState.Available(release) }

        publishAlo(sum = "0".repeat(64))
        card.download(release).join()
        until("it is refused") { (card.state.value as? AppUpdateState.Available)?.problem != null }

        publishAlo()
        card.download(release).join()
        until("it is ready") { card.state.value is AppUpdateState.Ready }
        assertTrue((card.state.value as AppUpdateState.Ready).file.isFile)
        card.dismiss(release)
        assertTrue(!card.onHome.first { !it })
    }
}
