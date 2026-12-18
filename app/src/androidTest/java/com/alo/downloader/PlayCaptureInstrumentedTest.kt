package com.alo.downloader

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.alo.downloader.core.engine.PlayCapture
import com.alo.downloader.di.AppEntryPoint
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.URL

/**
 * "Play to find qualities" on a page whose player only asks for its quality list once the video
 * plays (`testdata/alo-test-play-page.html`). The hidden browser must start the video, see the
 * HLS master request, and yt-dlp must read both qualities (360p and 2160p) from it.
 */
@RunWith(AndroidJUnit4::class)
class PlayCaptureInstrumentedTest {
    private val graph = EntryPointAccessors.fromApplication(Fixtures.context, AppEntryPoint::class.java)
    private val pageUrl get() = "${Fixtures.base}/alo-test-play-page.html"
    private val masterUrl get() = "${Fixtures.base}/alo-test-hls/master.m3u8"

    @Test
    fun hiddenBrowserPlaysThePageAndFindsTheQualityList() = runBlocking {
        // raw.githubusercontent.com serves .html as plain text, so hand the page to the
        // browser as HTML with its real address as the base.
        val html = withContext(Dispatchers.IO) { URL(pageUrl).readText() }
        val result = graph.manifestSniffer().sniff(pageUrl, html = html, timeoutMs = 20_000, settleMs = 1_000)
        assertTrue("no manifest seen: ${result.manifests}", masterUrl in result.manifests)
        assertEquals(listOf(masterUrl), PlayCapture.candidates(result.manifests))

        val info = graph.mediaInfoFetcher()
            .fetch(masterUrl, Fixtures.quietOptions(), PlayCapture.headerArgs(pageUrl), cookieUrl = pageUrl)
            .getOrThrow()
        val heights = PlayCapture.heights(info)
        assertEquals(listOf(360, 2160), heights)
        assertTrue(PlayCapture.shouldUse(listOf(480), heights))
    }
}
