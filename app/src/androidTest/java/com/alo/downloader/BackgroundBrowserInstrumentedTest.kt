package com.alo.downloader

import android.os.Build
import android.os.Bundle
import android.os.Process
import android.webkit.CookieManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.alo.downloader.di.AppEntryPoint
import com.alo.downloader.engine.browser.BackgroundBrowserException
import com.alo.downloader.engine.browser.BackgroundBrowserProtocol as P
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.coroutines.resume

/**
 * The background browser runs in its own process, gets the app's login cookies copied in before
 * each use, and dying does not take the app with it. No network needed.
 */
@RunWith(AndroidJUnit4::class)
class BackgroundBrowserInstrumentedTest {
    private val graph = EntryPointAccessors.fromApplication(Fixtures.context, AppEntryPoint::class.java)
    private val browser get() = graph.backgroundBrowser()
    private val pageUrl = "https://alo-handoff-test.example/watch"

    @Before
    fun needsAndroid9() = assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)

    @Test
    fun loginCookiesOfTheAppReachTheBackgroundBrowser() = runBlocking {
        setAppCookie("alo_probe=hello; Max-Age=600; Path=/")
        try {
            val out = readBrowserCookies()
            assertNotEquals("browser must run in its own process", Process.myPid(), out.getInt(P.KEY_PID))
            val header = out.getString(P.KEY_COOKIE_HEADER).orEmpty()
            assertTrue("login cookie not copied, browser has: '$header'", "alo_probe=hello" in header)

            // A login removed in the app is gone in the browser at its next use too.
            setAppCookie("alo_probe=; Max-Age=0; Path=/")
            val after = readBrowserCookies().getString(P.KEY_COOKIE_HEADER).orEmpty()
            assertTrue("removed cookie still in the browser: '$after'", "alo_probe=hello" !in after)
        } finally {
            setAppCookie("alo_probe=; Max-Age=0; Path=/")
        }
    }

    @Test
    fun appSurvivesWhenTheBackgroundBrowserDies() = runBlocking {
        try {
            browser.call(P.OP_DEBUG_CRASH, Bundle(), cookiePageUrl = null, timeoutMs = 10_000)
            fail("expected the call to report the browser's death")
        } catch (e: BackgroundBrowserException) {
            // Expected: the browser process is gone, this (the app's) process carries on.
        }
        // The next use starts a fresh browser process.
        val out = readBrowserCookies()
        assertNotEquals(Process.myPid(), out.getInt(P.KEY_PID))
    }

    private suspend fun readBrowserCookies(): Bundle =
        browser.call(
            P.OP_DEBUG_READ_COOKIES,
            Bundle().apply { putString(P.KEY_PAGE_URL, pageUrl) },
            cookiePageUrl = pageUrl,
            timeoutMs = 10_000,
        )

    private suspend fun setAppCookie(header: String) = withContext(Dispatchers.Main) {
        val manager = CookieManager.getInstance()
        suspendCancellableCoroutine { cont ->
            manager.setCookie(pageUrl, header) { if (cont.isActive) cont.resume(Unit) }
        }
        manager.flush()
    }
}
