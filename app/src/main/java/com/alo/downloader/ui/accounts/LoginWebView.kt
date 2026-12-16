package com.alo.downloader.ui.accounts

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebView

/** Settings for the built-in login browser, shared by the login screen and its tests. */
object LoginWebView {
    @SuppressLint("SetJavaScriptEnabled")
    fun configure(webView: WebView, rewriteUserAgent: Boolean = true) {
        with(webView.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            if (rewriteUserAgent) {
                // Some sign-in pages refuse embedded browsers that announce themselves.
                userAgentString = userAgentString
                    .replace("; wv", "")
                    .replace(Regex("""Version/\d+\.\d+ """), "")
            }
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)
    }
}
