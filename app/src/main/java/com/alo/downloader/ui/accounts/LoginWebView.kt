package com.alo.downloader.ui.accounts

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebSettings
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
        webView.settings.javaScriptCanOpenWindowsAutomatically = true
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)
    }

    /** Goes back to the WebView's own user agent, for sites that dislike the rewritten one. */
    fun useStockUserAgent(webView: WebView) {
        webView.settings.userAgentString = WebSettings.getDefaultUserAgent(webView.context)
    }

    /** Reports visible text length and input count, as "text,inputs". */
    const val BLANK_CHECK_JS =
        "(function(){var b=document.body;return (b?b.innerText.trim().length:0)+','+document.querySelectorAll('input').length})()"
}
