package com.alo.downloader.engine.browser

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.util.Log
import com.alo.downloader.core.cookie.NetscapeCookies
import com.alo.downloader.data.settings.SettingsRepository
import com.alo.downloader.engine.browser.BackgroundBrowserProtocol as P
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.Closeable
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * The app's side of the background browser ([BackgroundBrowserService], in its own process).
 * Use it for anything that needs a hidden WebView, so a crash there never ends the app.
 *
 * Each [call] binds to the service (starting the process if needed), copies the user's login
 * cookies into it ([BrowserCookies]), runs one operation and unbinds.
 */
@Singleton
class BackgroundBrowserClient @Inject constructor(
    @ApplicationContext private val context: Context,
    private val cookies: BrowserCookies,
    private val settings: SettingsRepository,
) {
    /**
     * Runs [op] (one of [BackgroundBrowserProtocol]'s `OP_` names) with [args] and returns its
     * results. [cookiePageUrl] is the page whose live login cookies are added to the saved ones.
     * [timeoutMs] is the operation's own budget; starting the process gets [START_MARGIN_MS] more.
     *
     * [onProgress] gets each partial result ([BackgroundBrowserProtocol.MSG_PROGRESS]) on the main
     * thread as it arrives.
     *
     * Throws [BackgroundBrowserException] when the browser process dies, cannot start, reports an
     * error or does not answer in time. Callers should then go on without the browser, or with
     * what [onProgress] delivered.
     */
    suspend fun call(
        op: String,
        args: Bundle,
        cookiePageUrl: String?,
        timeoutMs: Long,
        onProgress: (Bundle) -> Unit = {},
    ): Bundle {
        val request = Bundle(args).apply {
            putString(P.KEY_OP, op)
            putString(P.KEY_COOKIES, runCatching { NetscapeCookies.serialize(cookies.collect(cookiePageUrl)) }.getOrNull())
            putString(P.KEY_PROXY, settings.current().activeProxy)
        }
        return try {
            withContext(Dispatchers.Main) { withTimeout(timeoutMs + START_MARGIN_MS) { send(request, onProgress) } }
        } catch (e: TimeoutCancellationException) {
            throw BackgroundBrowserException("background browser did not answer in time")
        }
    }

    /** Binds, sends [request], waits for the answer and unbinds. Main thread only. */
    private suspend fun send(request: Bundle, onProgress: (Bundle) -> Unit): Bundle = suspendCancellableCoroutine { cont ->
        val main = Handler(Looper.getMainLooper())
        var done = false
        var bound = false
        lateinit var connection: ServiceConnection

        fun finish(result: Result<Bundle>) {
            if (done) return
            done = true
            if (bound) runCatching { context.unbindService(connection) }
            bound = false
            if (cont.isActive) {
                result.fold({ cont.resume(it) }, { cont.resumeWithException(it) })
            }
        }

        fun gone(why: String) {
            Log.w(TAG, "background browser stopped: $why")
            finish(Result.failure(BackgroundBrowserException("background browser stopped: $why")))
        }

        val replies = object : Handler(Looper.getMainLooper()) {
            override fun handleMessage(msg: Message) {
                when (msg.what) {
                    P.MSG_PROGRESS -> if (!done) runCatching { onProgress(Bundle(msg.data)) }
                    P.MSG_RESULT -> finish(Result.success(Bundle(msg.data)))
                    P.MSG_ERROR -> finish(
                        Result.failure(BackgroundBrowserException(msg.data.getString(P.KEY_ERROR) ?: "error")),
                    )
                }
            }
        }

        connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                if (done) return
                runCatching { binder.linkToDeath({ main.post { gone("process died") } }, 0) }
                val msg = Message.obtain(null, P.MSG_REQUEST).apply {
                    data = request
                    replyTo = Messenger(replies)
                }
                runCatching { Messenger(binder).send(msg) }.onFailure { gone("could not send: ${it.message}") }
            }

            override fun onServiceDisconnected(name: ComponentName) = gone("process died")

            override fun onBindingDied(name: ComponentName) = gone("binding died")

            override fun onNullBinding(name: ComponentName) = gone("no binding")
        }

        // Unbind even when bindService says no, as Android asks.
        bound = true
        val started = runCatching {
            context.bindService(Intent(context, BackgroundBrowserService::class.java), connection, Context.BIND_AUTO_CREATE)
        }.getOrDefault(false)
        if (!started) gone("could not start")

        cont.invokeOnCancellation { main.post { finish(Result.failure(BackgroundBrowserException("cancelled"))) } }
    }

    /**
     * Keeps the service, and with it the pages it has open, alive between [call]s until the result
     * is closed. Android starts the process again if it dies meanwhile; its pages are gone then.
     */
    fun hold(): Closeable {
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) = Unit
            override fun onServiceDisconnected(name: ComponentName) = Unit
        }
        val main = Handler(Looper.getMainLooper())
        var open = true
        main.post {
            runCatching { context.bindService(Intent(context, BackgroundBrowserService::class.java), connection, Context.BIND_AUTO_CREATE) }
        }
        return Closeable {
            main.post {
                if (open) runCatching { context.unbindService(connection) }
                open = false
            }
        }
    }

    private companion object {
        const val TAG = "BackgroundBrowser"

        /** Time to start the browser process and load the cookies, on top of the operation's own. */
        const val START_MARGIN_MS = 20_000L
    }
}
