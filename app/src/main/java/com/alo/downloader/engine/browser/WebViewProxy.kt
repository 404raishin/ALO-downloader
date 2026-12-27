package com.alo.downloader.engine.browser

import android.util.Log
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.alo.downloader.core.net.ProxyAddress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executor
import kotlin.coroutines.resume

/**
 * Sends every WebView of this process through the proxy setting. Android keeps it per process, so
 * the app and the background browser each set their own. Where WebView cannot do it (old versions,
 * a proxy with a login) pages load directly.
 */
object WebViewProxy {
    private const val TAG = "WebViewProxy"
    private const val TIMEOUT_MS = 3_000L

    /** The rule in force; null means direct. Main thread only. */
    private var active: String? = null

    /** Returns once WebView uses [proxy], so a page loaded next does. */
    suspend fun set(proxy: String?) = withContext(Dispatchers.Main) {
        val rule = ProxyAddress.parse(proxy)?.webViewRule
        // Even asking what WebView supports loads it, which is slow: not without a proxy.
        if (rule == active) return@withContext
        try {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) return@withContext
            withTimeoutOrNull(TIMEOUT_MS) {
                suspendCancellableCoroutine { cont ->
                    val direct = Executor { it.run() }
                    val done = Runnable { if (cont.isActive) cont.resume(Unit) }
                    if (rule == null) {
                        ProxyController.getInstance().clearProxyOverride(direct, done)
                    } else {
                        val config = ProxyConfig.Builder().addProxyRule(rule).build()
                        ProxyController.getInstance().setProxyOverride(config, direct, done)
                    }
                }
            }
            active = rule
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "WebView did not take the proxy", e)
        }
    }
}
