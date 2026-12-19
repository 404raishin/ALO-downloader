package com.alo.downloader

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.alo.downloader.core.engine.EngineResult
import com.alo.downloader.core.engine.FallbackRunner
import com.alo.downloader.core.engine.Impersonation
import com.alo.downloader.core.engine.YtDlpArgs
import com.alo.downloader.core.media.MediaInfoParser
import com.alo.downloader.core.model.AudioFormat
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.engine.gallerydl.GalleryDlEngine
import com.alo.downloader.engine.gallerydl.GalleryDlRuntime
import com.alo.downloader.engine.ytdlp.YtDlpEngine
import com.alo.downloader.engine.ytdlp.YtDlpRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Runs the real engines (Chaquopy Python with yt-dlp and gallery-dl, ffmpeg, aria2c, QuickJS) on the device. */
@RunWith(AndroidJUnit4::class)
class EngineInstrumentedTest {
    private val ytRuntime = YtDlpRuntime(Fixtures.context)
    private val ytDlp = YtDlpEngine(ytRuntime)
    private val gdlRuntime = GalleryDlRuntime(Fixtures.context)
    private val galleryDl = GalleryDlEngine(gdlRuntime)

    private fun EngineResult.success(): EngineResult.Success = when (this) {
        is EngineResult.Success -> this
        is EngineResult.Failure -> throw AssertionError("expected success, got $error")
    }

    @Test
    fun ytDlpRuntimeStarts() = runBlocking {
        assertTrue("init failed: ${ytRuntime.initError}", ytRuntime.ensureReady())
        val version = ytRuntime.version()
        assertNotNull("yt-dlp did not report a version", version)
        assertTrue(version, version!!.matches(Regex("""\d{4}\.\d{2}\.\d{2}.*""")))
    }

    /** Both engines share the one embedded Python; gallery-dl starting first must not matter. */
    @Test
    fun ytDlpStillWorksAfterGalleryDlStarted() = runBlocking {
        assertNotNull(gdlRuntime.version())
        val result = ytDlp.download(Fixtures.job(Fixtures.clipUrl)) { }.success()
        assertEquals(1, result.files.size)
    }

    @Test
    fun ytDlpDownloadsDirectVideo() = runBlocking {
        val job = Fixtures.job(Fixtures.clipUrl)
        val result = ytDlp.download(job) { }.success()
        assertEquals(1, result.files.size)
        assertTrue(result.files.first().length() > 1000)
    }

    /**
     * Regression: on general websites yt-dlp's archive key came from the URL's file name, so two
     * different videos whose links share a name (here the clip and "clip?copy=2") counted as one
     * and the second was skipped as already downloaded. The same link twice is still skipped.
     */
    @Test
    fun ytDlpArchiveKeepsSameNamedLinksApart() = runBlocking {
        val archive = File(Fixtures.context.cacheDir, "archive-test-${System.nanoTime()}.txt")
        val options = Fixtures.quietOptions().copy(useArchive = true)
        fun job(url: String) = Fixtures.job(url, options).copy(archiveFile = archive)
        try {
            val first = ytDlp.download(job(Fixtures.clipUrl)) { }.success()
            assertEquals(1, first.files.size)
            val other = ytDlp.download(job(Fixtures.clipUrl + "?copy=2")) { }.success()
            assertFalse("a different link was skipped by the archive", other.alreadyDownloaded)
            assertEquals(1, other.files.size)
            val again = ytDlp.download(job(Fixtures.clipUrl)) { }.success()
            assertTrue("the same link was not recognised", again.alreadyDownloaded)
            assertEquals(2, archive.readLines().count { it.startsWith("generic-alo") })
        } finally {
            archive.delete()
        }
    }

    /** Regression: our aria2c arguments used to drop the library's CA bundle (errorCode=1 on HTTPS). */
    @Test
    fun ytDlpDownloadsOverHttpsWithAria2c() = runBlocking {
        val options = Fixtures.quietOptions().copy(useAria2c = true)
        val lines = mutableListOf<String>()
        val result = ytDlp.download(Fixtures.job(Fixtures.clipUrl, options)) { p -> p.line?.let(lines::add) }.success()
        assertEquals(1, result.files.size)
        // The engine retries without aria2c on failure; that retry must not have been needed.
        assertFalse(lines.joinToString("\n"), YtDlpEngine.RETRY_WITHOUT_ARIA2C in lines)
        assertNotNull("CA bundle path not found", ytRuntime.caCertificate)
    }

    @Test
    fun ytDlpExtractsAudioWithFfmpeg() = runBlocking {
        val options = Fixtures.quietOptions().copy(audioOnly = true, audioFormat = AudioFormat.MP3)
        val result = ytDlp.download(Fixtures.job(Fixtures.clipUrl, options)) { }.success()
        assertTrue(result.files.joinToString { it.name }, result.files.any { it.name.endsWith(".mp3") })
    }

    /** YouTube needs the EJS challenge scripts and a working QuickJS binary. */
    @Test
    fun ytDlpHasYoutubeChallengeSolver() = runBlocking {
        assertTrue("init failed: ${ytRuntime.initError}", ytRuntime.ensureReady())
        assertEquals(null, ytRuntime.selfCheck())
    }

    @Test
    fun ytDlpReadsMediaInfo() = runBlocking {
        assertTrue(ytRuntime.ensureReady())
        val response = ytRuntime.execute(YtDlpArgs.infoArgs(Fixtures.quietOptions()) + Fixtures.clipUrl, collectOut = true)
        assertEquals(response.err, 0, response.exitCode)
        val info = MediaInfoParser.parse(response.out)
        assertNotNull(response.out, info)
        assertEquals("alo-test-clip", info!!.title)
    }

    @Test
    fun ytDlpReportsBadOptions() = runBlocking {
        assertTrue(ytRuntime.ensureReady())
        val response = ytRuntime.execute(listOf("--alo-invalid-flag", Fixtures.clipUrl))
        assertEquals(2, response.exitCode)
        assertTrue(response.err, "no such option" in response.err)
    }

    /** Downloads run at the same time on different threads; each keeps its own output. */
    @Test
    fun ytDlpRunsDownloadsInParallel() = runBlocking {
        val jobs = List(3) { Fixtures.job(Fixtures.clipUrl) }
        val lines = jobs.map { java.util.Collections.synchronizedList(mutableListOf<String>()) }
        val results = jobs.mapIndexed { i, job ->
            async(Dispatchers.IO) { ytDlp.download(job) { p -> p.line?.let(lines[i]::add) } }
        }.awaitAll()
        results.forEachIndexed { i, result ->
            assertEquals(1, result.success().files.size)
            // Every destination line printed for this job names this job's own directory.
            val destinations = lines[i].filter { "Destination:" in it }
            assertTrue(lines[i].joinToString("\n"), destinations.isNotEmpty())
            assertTrue(destinations.joinToString("\n"), destinations.all { jobs[i].workDir.absolutePath in it })
        }
    }

    @Test
    fun ytDlpCancelStopsDownload() = runBlocking {
        val job = Fixtures.job(Fixtures.clipUrl, Fixtures.quietOptions().copy(rateLimit = "1K"))
        val started = kotlinx.coroutines.CompletableDeferred<Unit>()
        val start = System.currentTimeMillis()
        launch(Dispatchers.Default) {
            withTimeout(120_000) { started.await() }
            ytDlp.cancel(job.taskId)
        }
        val result = withTimeout(120_000) {
            ytDlp.download(job) { p -> if (p.line?.startsWith("[download]") == true) started.complete(Unit) }
        }
        assertTrue(result.toString(), result is EngineResult.Failure)
        assertEquals(FailureReason.CANCELED, (result as EngineResult.Failure).error.reason)
        // The 14 KiB clip takes ~14 s at 1 KiB/s; cancelling must not wait for it.
        assertTrue("took ${System.currentTimeMillis() - start} ms", System.currentTimeMillis() - start < 12_000)
    }

    /** In-app updates: the newest zipapp in the update directory wins; a broken one is dropped. */
    @Test
    fun ytDlpLoadsUpdatesAndFallsBack() = runBlocking {
        assertTrue(ytRuntime.ensureReady())
        val bundled = ytRuntime.version()
        val dir = ytRuntime.updateDir
        val fake = File(dir, "yt-dlp-2099.01.01.zip")
        try {
            ZipOutputStream(fake.outputStream()).use { zip ->
                fun put(name: String, text: String) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(text.toByteArray())
                    zip.closeEntry()
                }
                put("yt_dlp/__init__.py", "class YoutubeDL:\n    pass\n\ndef main(argv=None):\n    raise SystemExit(0)\n")
                put("yt_dlp/utils.py", "class Popen:\n    pass\n\nclass DownloadCancelled(Exception):\n    pass\n")
                put("yt_dlp/version.py", "__version__ = '2099.01.01'\n")
            }
            assertEquals("2099.01.01", ytRuntime.version())
            assertEquals(fake.absolutePath, ytRuntime.loadedFrom())

            val broken = File(dir, "yt-dlp-2099.02.02.zip")
            broken.writeText("#!/usr/bin/env python3\nnot a zip")
            broken.setLastModified(fake.lastModified() + 10_000)
            assertEquals("2099.01.01", ytRuntime.version())
            assertFalse("broken update was kept", broken.exists())
        } finally {
            dir.listFiles()?.forEach { it.delete() }
        }
        assertEquals(bundled, ytRuntime.version())
        assertEquals("bundled", ytRuntime.loadedFrom())
    }

    /**
     * Browser impersonation: arm64 builds bundle curl_cffi, and yt-dlp must then list its
     * Chrome targets as available. Builds without it (the x86_64 emulator's) skip this.
     */
    @Test
    fun ytDlpListsImpersonateTargetsWhenCurlCffiIsBundled() = runBlocking {
        assumeTrue("curl_cffi is not bundled in this ${Build.SUPPORTED_ABIS.first()} build", BuildConfig.CURL_CFFI_BUNDLED)
        assertTrue("init failed: ${ytRuntime.initError}", ytRuntime.ensureReady())
        assertNotNull("curl_cffi is bundled but does not import", ytRuntime.curlCffiVersion())
        val targets = ytRuntime.impersonateTargets()
        assertTrue(targets.toString(), targets.any { it.available && it.source == "curl_cffi" && it.client == Impersonation.TARGET })
        assertTrue(ytRuntime.canImpersonate())
    }

    /** Without curl_cffi yt-dlp offers no target, so a blocked download is not retried as a browser. */
    @Test
    fun ytDlpHasNoImpersonationWithoutCurlCffi() = runBlocking {
        assumeFalse("this build bundles curl_cffi", BuildConfig.CURL_CFFI_BUNDLED)
        assertTrue("init failed: ${ytRuntime.initError}", ytRuntime.ensureReady())
        assertNull(ytRuntime.curlCffiVersion())
        val targets = ytRuntime.impersonateTargets()
        // yt-dlp still names the targets curl_cffi would bring, marked unavailable.
        assertTrue(targets.toString(), targets.any { it.client == Impersonation.TARGET && !it.available })
        assertTrue(targets.toString(), targets.none { it.available })
        assertFalse(ytRuntime.canImpersonate())
    }

    @Test
    fun galleryDlStartsAndReportsVersion() {
        assertNotNull("python failed: ${gdlRuntime.initError}", gdlRuntime.version())
    }

    @Test
    fun galleryDlDownloadsDirectImage() = runBlocking {
        val result = galleryDl.download(Fixtures.job(Fixtures.imageUrl)) { }.success()
        assertEquals(1, result.files.size)
        assertTrue(result.files.first().name.endsWith(".png"))
    }

    @Test
    fun galleryDlReportsUnsupportedUrl() = runBlocking {
        // No extractor for the site: gallery-dl retries with its generic extractor, which finds
        // no pictures on example.com, so the task ends as "no media" (the page scan is then offered).
        val result = galleryDl.download(Fixtures.job("https://example.com/")) { }
        assertTrue(result is EngineResult.Failure)
        val error = (result as EngineResult.Failure).error
        assertEquals(FailureReason.NO_MEDIA, error.reason)
        assertTrue(error.log, error.log.contains(GalleryDlEngine.GENERIC_LINE))
        assertTrue(com.alo.downloader.core.picker.PageMedia.offerAfterFailure(com.alo.downloader.core.model.Platform.GENERIC, error.reason))
    }

    @Test
    fun fallbackReachesSecondEngine() = runBlocking {
        // A gallery-dl-only template with an invalid flag makes the first engine fail;
        // yt-dlp ignores gallery-dl arguments and must take over.
        val options = Fixtures.quietOptions().copy(
            customArgs = listOf("--alo-invalid-flag"),
            customArgsEngine = EngineType.GALLERY_DL,
        )
        val outcome = FallbackRunner.run(
            engines = listOf(galleryDl, ytDlp),
            jobFor = { Fixtures.job(Fixtures.clipUrl, options) },
            listener = { },
        )
        assertTrue(outcome.attempts.toString(), outcome.result is EngineResult.Success)
        assertEquals(listOf("gallery-dl ✗", "yt-dlp ✓"), outcome.attempts)
    }
}
