package com.alo.downloader.core.engine

import com.alo.downloader.core.model.FailureReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImpersonationTest {
    /** `yt-dlp --list-impersonate-targets` with curl_cffi 0.17 installed (shortened). */
    private val withCurlCffi = """
        [info] Available impersonate targets
        Client          OS           Source
        --------------------------------------
        Chrome-133      Macos-15     curl_cffi
        Safari-18.4     Ios-18.4     curl_cffi
        Chrome-131      Android-14   curl_cffi
        Tor-14.5        Macos-14     curl_cffi
        Edge-101        Windows-10   curl_cffi
        Firefox-155     Windows-10   curl_cffi
    """.trimIndent()

    /** The same command without curl_cffi: only the targets it could offer, marked unavailable. */
    private val withoutCurlCffi = """
        [info] Available impersonate targets
        Client    OS   Source
        --------------------------------------------
        Tor       -    curl_cffi>=0.11 (unavailable)
        Edge      -    curl_cffi (unavailable)
        Firefox   -    curl_cffi>=0.10 (unavailable)
        Safari    -    curl_cffi (unavailable)
        Chrome    -    curl_cffi (unavailable)
    """.trimIndent()

    @Test
    fun `reads available targets`() {
        val targets = Impersonation.parseTargets(withCurlCffi)
        assertEquals(6, targets.size)
        assertEquals(ImpersonateTarget("chrome", "131", "android-14", "curl_cffi", available = true), targets[2])
        assertTrue(targets.all { it.available && it.source == "curl_cffi" })
        assertTrue(Impersonation.canImpersonate(targets))
    }

    @Test
    fun `reads unavailable targets`() {
        val targets = Impersonation.parseTargets(withoutCurlCffi)
        assertEquals(5, targets.size)
        assertEquals(ImpersonateTarget("tor", "", "", "curl_cffi", available = false), targets[0])
        assertTrue(targets.none { it.available })
        assertFalse(Impersonation.canImpersonate(targets))
    }

    @Test
    fun `ignores colour codes and other output`() {
        val coloured = withoutCurlCffi.replace("Chrome    -    curl_cffi (unavailable)", "\u001B[2mChrome\u001B[0m    \u001B[2m-\u001B[0m    \u001B[2mcurl_cffi (unavailable)\u001B[0m")
        assertFalse(Impersonation.parseTargets(coloured).last().available)
        assertEquals("chrome", Impersonation.parseTargets(coloured).last().client)
        assertTrue(Impersonation.parseTargets("ERROR: no such option").isEmpty())
        assertTrue(Impersonation.parseTargets("").isEmpty())
    }

    @Test
    fun `retries a cloudflare challenge on the generic extractor as a browser`() {
        val out = "ERROR: [generic] Got HTTP Error 403 caused by Cloudflare anti-bot challenge; try again with  --extractor-args \"generic:impersonate\""
        assertEquals(FailureReason.SITE_BLOCKED, ErrorClassifier.classify(out))
        assertEquals(
            listOf("--impersonate", "chrome", "--extractor-args", "generic:impersonate"),
            Impersonation.retryArgs(out),
        )
    }

    @Test
    fun `retries when yt-dlp found no impersonate target`() {
        val out = """
            WARNING: [vimeo] The extractor specified to use impersonation for this download, but no impersonate target is available. If you encounter errors, then see  https://github.com/yt-dlp/yt-dlp#impersonation  for information on installing the required dependencies
            ERROR: [vimeo] 76979871: Unable to download webpage: HTTP Error 403: Forbidden (caused by <HTTPError 403: Forbidden>)
        """.trimIndent()
        assertEquals(FailureReason.SITE_BLOCKED, ErrorClassifier.classify(out))
        assertEquals(listOf("--impersonate", "chrome"), Impersonation.retryArgs(out))
    }

    @Test
    fun `does not retry other failures`() {
        assertNull(Impersonation.retryArgs("ERROR: [youtube] abc: Private video. Sign in if you've been granted access to this video"))
        assertNull(Impersonation.retryArgs("ERROR: [vimeo] 1: Unable to download webpage: HTTP Error 403: Forbidden"))
        assertNull(Impersonation.retryArgs("ERROR: [generic] Unable to download webpage: HTTP Error 404: Not Found"))
        assertNull(Impersonation.retryArgs("ERROR: Unsupported URL: https://example.com/"))
        assertNull(Impersonation.retryArgs(""))
    }

    @Test
    fun `does not retry when the first attempt already impersonated`() {
        val out = "ERROR: [generic] Got HTTP Error 403 caused by Cloudflare anti-bot challenge"
        assertNull(Impersonation.retryArgs(out, listOf("-f", "b", "--impersonate", "chrome")))
        assertNull(Impersonation.retryArgs(out, listOf("--impersonate=safari")))
        assertNull(Impersonation.retryArgs(out, listOf("--extractor-args", "generic:impersonate")))
        assertEquals(listOf("--impersonate", "chrome"), Impersonation.retryArgs(out, listOf("-f", "b")))
    }
}
