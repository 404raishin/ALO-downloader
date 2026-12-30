package com.alo.downloader.engine.browser

import com.alo.downloader.engine.instagram.InstagramListWork
import com.alo.downloader.engine.instagram.InstagramPageWork
import com.alo.downloader.engine.instagram.SocialPage
import com.alo.downloader.engine.page.PageScanRaw
import com.alo.downloader.engine.page.PageScanWork
import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.util.Log
import android.webkit.CookieManager
import com.alo.downloader.BuildConfig
import com.alo.downloader.engine.browser.BackgroundBrowserProtocol as P
import com.alo.downloader.engine.ytdlp.PageSniffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Runs ALO's background browser in its own process (`:browser`, see [BrowserProcess]). The app
 * binds to it for each job through [BackgroundBrowserClient]; each request first loads the
 * user's login cookies it carries, then runs one operation from [BackgroundBrowserProtocol].
 *
 * Nothing else of ALO starts in this process: `AloApp` skips its start-up work here.
 */
class BackgroundBrowserService : Service() {
    private val scope = MainScope()

    /** Requests running now; cookies are only cleared when no other page is open. */
    private var running = 0

    /** Open profile pages by session, kept until nobody is bound any more. */
    private val lists = mutableMapOf<String, InstagramListWork>()

    private val handler = object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            if (msg.what != P.MSG_REQUEST) return
            val replyTo = msg.replyTo ?: return
            // The message is recycled after this call; keep a copy of its data.
            val request = Bundle(msg.data)
            scope.launch { handle(request, replyTo) }
        }
    }

    private val messenger = Messenger(handler)

    override fun onBind(intent: Intent): IBinder = messenger.binder

    override fun onDestroy() {
        scope.cancel()
        lists.values.forEach { it.close() }
        lists.clear()
        super.onDestroy()
    }

    private suspend fun handle(request: Bundle, replyTo: Messenger) {
        val op = request.getString(P.KEY_OP).orEmpty()
        running++
        val reply = try {
            WebViewProxy.set(request.getString(P.KEY_PROXY))
            // An open page has newer cookies than the saved ones; do not turn those back.
            if (lists.isEmpty()) {
                WebViewCookies.load(request.getString(P.KEY_COOKIES), clearFirst = running == 1)
            }
            Message.obtain(null, P.MSG_RESULT).apply { data = perform(op, request, replyTo) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.w(TAG, "$op failed", e)
            Message.obtain(null, P.MSG_ERROR).apply {
                data = Bundle().apply { putString(P.KEY_ERROR, "${e.javaClass.simpleName}: ${e.message}") }
            }
        } finally {
            running--
        }
        runCatching { replyTo.send(reply) }.onFailure { Log.w(TAG, "app went away before the answer", it) }
    }

    private suspend fun perform(op: String, request: Bundle, replyTo: Messenger): Bundle = when (op) {
        P.OP_SNIFF -> {
            val result = PageSniffer { WebViewPage(this, it) }.sniff(
                pageUrl = requireNotNull(request.getString(P.KEY_PAGE_URL)) { "no page address" },
                html = request.getString(P.KEY_HTML),
                timeoutMs = request.getLong(P.KEY_TIMEOUT_MS, 25_000),
                settleMs = request.getLong(P.KEY_SETTLE_MS, 4_000),
                // Hand each list over at once: if this process dies before the end, the app
                // still has what was found.
                onManifest = { url ->
                    progress(replyTo, Bundle().apply { putString(P.KEY_MANIFEST, url) })
                },
            )
            Bundle().apply {
                putStringArrayList(P.KEY_MANIFESTS, ArrayList(result.manifests))
                putString(P.KEY_TITLE, result.pageTitle)
            }
        }
        P.OP_SCAN -> {
            fun bundle(raw: PageScanRaw) = Bundle().apply {
                putString(P.KEY_SCAN_JSON, raw.script)
                putStringArrayList(P.KEY_NETWORK, ArrayList(raw.network))
            }
            val raw = PageScanWork { WebViewPage(this, it) }.run(
                pageUrl = requireNotNull(request.getString(P.KEY_PAGE_URL)) { "no page address" },
                html = request.getString(P.KEY_HTML),
                timeoutMs = request.getLong(P.KEY_TIMEOUT_MS, 25_000),
                // Hand over what was found so far: if this process dies, the app keeps it.
                onProgress = { progress(replyTo, bundle(it)) },
            )
            bundle(raw)
        }
        P.OP_INSTAGRAM -> {
            val raw = InstagramPageWork { SocialPage(this, it) }.run(
                url = requireNotNull(request.getString(P.KEY_PAGE_URL)) { "no page address" },
                html = request.getString(P.KEY_HTML),
                timeoutMs = request.getLong(P.KEY_TIMEOUT_MS, 30_000),
            )
            Bundle().apply {
                putString(P.KEY_SCRIPT_JSON, raw.script)
                putInt(P.KEY_HTTP_STATUS, raw.pageStatus)
                putBoolean(P.KEY_SESSION_ALIVE, raw.sessionAlive)
                putBoolean(P.KEY_HAD_LOGIN, raw.hadLogin)
                putString(P.KEY_PAGE_URL, raw.finalUrl)
            }
        }

        P.OP_LIST -> {
            val session = requireNotNull(request.getString(P.KEY_SESSION)) { "no session" }
            val url = requireNotNull(request.getString(P.KEY_PAGE_URL)) { "no page address" }
            // One at a time: an older page left open is of no use to anyone.
            lists.keys.filter { it != session }.forEach { lists.remove(it)?.close() }
            val end = lists.getOrPut(session) { InstagramListWork(url, request.getString(P.KEY_HTML)) { SocialPage(this, it) } }.load(
                max = request.getInt(P.KEY_MAX, 50),
                known = request.getStringArrayList(P.KEY_KNOWN).orEmpty(),
                timeoutMs = request.getLong(P.KEY_TIMEOUT_MS, 120_000),
                onPart = { progress(replyTo, Bundle().apply { putString(P.KEY_SCRIPT_JSON, it) }) },
            )
            // Do not go on in a page the site refused; the next round opens it again.
            if (end.reason != null) lists.remove(session)?.close()
            Bundle().apply {
                putBoolean(P.KEY_MORE, end.more)
                putString(P.KEY_REASON, end.reason?.name)
                putString(P.KEY_ERROR, end.message)
            }
        }
        P.OP_LIST_STOP -> {
            lists[request.getString(P.KEY_SESSION)]?.stop()
            Bundle()
        }
        P.OP_LIST_CLOSE -> {
            lists.remove(request.getString(P.KEY_SESSION))?.close()
            Bundle()
        }
        P.OP_DEBUG_READ_COOKIES -> {
            check(BuildConfig.DEBUG) { "debug builds only" }
            Bundle().apply {
                putString(P.KEY_COOKIE_HEADER, CookieManager.getInstance().getCookie(request.getString(P.KEY_PAGE_URL)))
                putInt(P.KEY_PID, Process.myPid())
            }
        }
        P.OP_DEBUG_CRASH -> {
            check(BuildConfig.DEBUG) { "debug builds only" }
            Log.w(TAG, "test asked the browser process to die")
            Process.killProcess(Process.myPid())
            Bundle()
        }
        else -> throw IllegalArgumentException("unknown operation '$op'")
    }

    private fun progress(replyTo: Messenger, data: Bundle) {
        runCatching { replyTo.send(Message.obtain(null, P.MSG_PROGRESS).apply { this.data = data }) }
    }

    private companion object {
        const val TAG = "BackgroundBrowser"
    }
}
