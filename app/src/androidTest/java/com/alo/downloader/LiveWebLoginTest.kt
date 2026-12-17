package com.alo.downloader

import android.graphics.Bitmap
import android.util.Log
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.alo.downloader.core.model.Platform
import com.alo.downloader.ui.accounts.LoginWebView
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Opens the real login pages in the same WebView setup as the login screen and logs what the
 * page actually contains (title, visible text, input fields, errors), under `ALO-LIVE`.
 * Diagnoses a login page that shows up blank. Only runs with `liveSites=true`.
 */
@RunWith(AndroidJUnit4::class)
class LiveWebLoginTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Before
    fun onlyWhenAsked() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveSites") == "true")
    }

    private fun probe(name: String, url: String, rewriteUserAgent: Boolean = true) {
        val notes = Collections.synchronizedList(mutableListOf<String>())
        var webView: WebView? = null
        val finished = CountDownLatch(1)
        instrumentation.runOnMainSync {
            val wv = WebView(Fixtures.context)
            LoginWebView.configure(wv, rewriteUserAgent)
            wv.measure(
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2000, View.MeasureSpec.EXACTLY),
            )
            wv.layout(0, 0, 1080, 2000)
            notes += "ua=" + wv.settings.userAgentString
            wv.webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                    if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR) notes += "console: " + m.message().take(200)
                    return true
                }
            }
            wv.webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    notes += "start $url"
                }
                override fun onPageFinished(view: WebView?, url: String?) {
                    notes += "finished $url"
                    finished.countDown()
                }
                override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                    if (request?.isForMainFrame == true) notes += "error ${error?.errorCode} ${error?.description}"
                }
                override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, response: WebResourceResponse?) {
                    if (request?.isForMainFrame == true) notes += "http ${response?.statusCode} ${request.url}"
                }
            }
            wv.loadUrl(url)
            webView = wv
        }
        finished.await(45, TimeUnit.SECONDS)
        Thread.sleep(10_000) // let the page's scripts render
        val dom = CountDownLatch(1)
        var summary = "no answer"
        instrumentation.runOnMainSync {
            webView!!.evaluateJavascript(
                """(function(){var b=document.body;return JSON.stringify({url:location.href,title:document.title,
                   text:b?b.innerText.length:-1,html:document.documentElement.outerHTML.length,
                   inputs:document.querySelectorAll('input').length,
                   start:b?b.innerText.replace(/\s+/g,' ').slice(0,160):''})})()""",
            ) { summary = it; dom.countDown() }
        }
        dom.await(10, TimeUnit.SECONDS)
        instrumentation.runOnMainSync { webView?.destroy() }
        Log.i(TAG, "##### LOGIN $name | $summary")
        notes.take(25).forEach { Log.i(TAG, "##### LOGIN $name |   $it") }
    }

    @Test fun instagram() = probe("instagram", Platform.INSTAGRAM.loginUrl!!)
    @Test fun instagramStockUserAgent() = probe("instagram-stock-ua", Platform.INSTAGRAM.loginUrl!!, rewriteUserAgent = false)
    @Test fun x() = probe("x", Platform.X.loginUrl!!)
    @Test fun facebook() = probe("facebook", Platform.FACEBOOK.loginUrl!!)

    companion object {
        private const val TAG = "ALO-LIVE"
    }
}
