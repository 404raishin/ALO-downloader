package com.alo.downloader.telegram

import dev.g000sha256.tdl.TdlClient
import dev.g000sha256.tdl.TdlResult
import dev.g000sha256.tdl.dto.AddedProxy
import dev.g000sha256.tdl.dto.AuthorizationState
import dev.g000sha256.tdl.dto.AuthorizationStateClosed
import dev.g000sha256.tdl.dto.AuthorizationStateReady
import dev.g000sha256.tdl.dto.AuthorizationStateWaitCode
import dev.g000sha256.tdl.dto.AuthorizationStateWaitOtherDeviceConfirmation
import dev.g000sha256.tdl.dto.AuthorizationStateWaitPassword
import dev.g000sha256.tdl.dto.AuthorizationStateWaitPhoneNumber
import dev.g000sha256.tdl.dto.AuthorizationStateWaitTdlibParameters
import dev.g000sha256.tdl.dto.File as TdFile
import dev.g000sha256.tdl.dto.Message
import dev.g000sha256.tdl.dto.MessageAnimation
import dev.g000sha256.tdl.dto.MessageAudio
import dev.g000sha256.tdl.dto.MessageDocument
import dev.g000sha256.tdl.dto.MessagePhoto
import dev.g000sha256.tdl.dto.MessageVideo
import dev.g000sha256.tdl.dto.MessageVideoNote
import dev.g000sha256.tdl.dto.MessageVoiceNote
import dev.g000sha256.tdl.dto.Proxy
import dev.g000sha256.tdl.dto.ProxyTypeHttp
import dev.g000sha256.tdl.dto.ProxyTypeSocks5
import dev.g000sha256.tdl.dto.ResendCodeReasonUserRequest
import android.util.Log
import com.alo.downloader.core.net.ProxyAddress
import com.alo.downloader.core.telegram.TelegramArchive
import com.alo.downloader.core.telegram.TelegramLink
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** Where the TDLib login flow currently is, independent of TDLib's own classes. */
sealed interface TelegramAuth {
    data object NotConfigured : TelegramAuth
    data object Starting : TelegramAuth
    data object WaitPhone : TelegramAuth
    data class WaitCode(
        val phone: String?,
        /** When Telegram accepts a request for another code. Also tells a newly sent code from the last one. */
        val resendAtMillis: Long,
    ) : TelegramAuth
    data class WaitPassword(val hint: String?) : TelegramAuth
    data class WaitOtherDevice(val link: String) : TelegramAuth
    data object Ready : TelegramAuth
    data class Unsupported(val state: String) : TelegramAuth
    data object Closed : TelegramAuth
    /** TDLib refused to start or a background step failed; the message says why. */
    data class Failed(val message: String) : TelegramAuth
}

class TelegramException(val code: Int, message: String) : Exception(message)

/** A downloadable file inside a Telegram message. */
data class TelegramMedia(val fileId: Int, val fileName: String, val size: Long, val archiveKey: String)

/**
 * Thin coroutine wrapper around one TDLib client: login flow, resolving message links and
 * downloading message media. The user supplies their own API id/hash from my.telegram.org.
 */
class TdlibSession(
    private val databaseDir: File,
    private val encryptionKey: ByteArray,
    private val apiId: Int,
    private val apiHash: String,
    private val deviceModel: String,
    private val systemVersion: String,
    private val appVersion: String,
    private val language: String,
    proxy: Flow<ProxyAddress?>,
) {
    // An error in a background step must never reach the thread's uncaught-exception
    // handler: on Android that kills the whole app. Show it on the login screen instead.
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e ->
            Log.w(TAG, "TDLib background step failed", e)
            _auth.value = TelegramAuth.Failed(e.message ?: e.toString())
        },
    )
    private val client: TdlClient = TdlClient.create()
    private val parametersSent = AtomicBoolean(false)
    private val _auth = MutableStateFlow<TelegramAuth>(TelegramAuth.Starting)
    val auth: StateFlow<TelegramAuth> = _auth.asStateFlow()

    init {
        scope.launch { proxy.collect { applyProxy(it) } }
        scope.launch {
            client.authorizationStateUpdates.collect { update -> onState(update.authorizationState) }
        }
        scope.launch {
            // Updates only start flowing after the first request.
            client.getAuthorizationState().getOrNull()?.let { onState(it) }
        }
    }

    private suspend fun applyProxy(proxy: ProxyAddress?) {
        if (setProxy(proxy) is TdlResult.Success) return
        // Sent before the login state is known so nothing connects directly first; ask again
        // in case TDLib wanted its parameters before anything else.
        auth.first { it !is TelegramAuth.Starting }
        val result = setProxy(proxy)
        if (result is TdlResult.Failure) Log.w(TAG, "TDLib did not take the proxy: ${result.code} ${result.message}")
    }

    /** TDLib keeps its proxies between runs, so the ones no longer set are removed, logins included. */
    private suspend fun setProxy(proxy: ProxyAddress?): TdlResult<*> {
        val login = proxy?.username.orEmpty()
        val password = proxy?.password.orEmpty()
        val type = when (proxy?.type) {
            ProxyAddress.Type.HTTP, ProxyAddress.Type.HTTPS -> ProxyTypeHttp(login, password, false)
            ProxyAddress.Type.SOCKS5 -> ProxyTypeSocks5(login, password)
            // TDLib has no SOCKS4.
            ProxyAddress.Type.SOCKS4, null -> null
        }
        val result = if (proxy != null && type != null) client.addProxy(Proxy(proxy.host, proxy.port, type), true) else client.disableProxy()
        val current = ((result as? TdlResult.Success)?.result as? AddedProxy)?.id
        if (result is TdlResult.Success) {
            client.getProxies().getOrNull()?.proxies?.filter { it.id != current }?.forEach { client.removeProxy(it.id) }
        }
        return result
    }

    private suspend fun onState(state: AuthorizationState) {
        if (state is AuthorizationStateWaitTdlibParameters) {
            // This state arrives twice at start-up: as the answer to getAuthorizationState()
            // and as an update. TDLib rejects a second setTdlibParameters, and that error
            // used to be thrown on a background thread, which crashed the app right after
            // the API keys were saved. Send the parameters once and ignore the repeat.
            if (!parametersSent.compareAndSet(false, true)) return
            val result = client.setTdlibParameters(
                false,
                databaseDir.absolutePath,
                File(databaseDir, "files").absolutePath,
                encryptionKey,
                true,
                true,
                true,
                false,
                apiId,
                apiHash,
                language,
                deviceModel,
                systemVersion,
                appVersion,
            )
            if (result is TdlResult.Failure) {
                _auth.value = TelegramAuth.Failed("${result.code} ${result.message}")
            }
            return
        }
        _auth.value = when (state) {
            is AuthorizationStateWaitPhoneNumber -> TelegramAuth.WaitPhone
            is AuthorizationStateWaitCode -> TelegramAuth.WaitCode(
                phone = state.codeInfo.phoneNumber,
                resendAtMillis = System.currentTimeMillis() + state.codeInfo.timeout * 1000L,
            )
            is AuthorizationStateWaitPassword -> TelegramAuth.WaitPassword(state.passwordHint.takeIf { it.isNotBlank() })
            is AuthorizationStateWaitOtherDeviceConfirmation -> TelegramAuth.WaitOtherDevice(state.link)
            is AuthorizationStateReady -> TelegramAuth.Ready
            is AuthorizationStateClosed -> TelegramAuth.Closed
            else -> TelegramAuth.Unsupported(state::class.simpleName ?: "unknown")
        }
    }

    /** Also starts over with another number while TDLib waits for the code or the password. */
    suspend fun sendPhone(phone: String) {
        client.setAuthenticationPhoneNumber(phone, null).getOrThrow()
    }

    suspend fun resendCode() {
        client.resendAuthenticationCode(ResendCodeReasonUserRequest()).getOrThrow()
    }

    suspend fun sendCode(code: String) {
        client.checkAuthenticationCode(code).getOrThrow()
    }

    suspend fun sendPassword(password: String) {
        client.checkAuthenticationPassword(password).getOrThrow()
    }

    /**
     * Ends this client and waits until TDLib has let go of its database folder. Every step has
     * a time limit: logging out waits for the network, so offline only the local side ends.
     */
    suspend fun close(logOut: Boolean = false) {
        if (logOut) {
            runCatching {
                withTimeoutOrNull(LOG_OUT_TIMEOUT_MS) { if (client.logOut() is TdlResult.Success) awaitClosed() }
            }
        }
        if (auth.value !is TelegramAuth.Closed) {
            runCatching {
                withTimeoutOrNull(CLOSE_TIMEOUT_MS) {
                    client.close()
                    awaitClosed()
                }
            }
        }
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }

    private suspend fun awaitClosed() {
        auth.first { it is TelegramAuth.Closed }
    }

    /** Waits while TDLib is still starting; false as soon as it needs a login (or times out). */
    suspend fun awaitReady(timeoutMs: Long = 15_000): Boolean =
        withTimeoutOrNull(timeoutMs) { auth.filter { it !is TelegramAuth.Starting }.first() } is TelegramAuth.Ready

    /** Resolves a t.me link to its message (and the rest of its album, unless the link says `?single`). */
    suspend fun messagesForLink(url: String): List<Message> {
        val info = client.getMessageLinkInfo(url).getOrThrow()
        val message = info.message ?: throw TelegramException(404, "Message not found or not accessible")
        if (message.mediaAlbumId == 0L || TelegramLink.parse(url)?.single == true) return listOf(message)
        val around = client.getChatHistory(message.chatId, message.id, -10, 20, false).getOrNull()?.messages.orEmpty().filterNotNull()
        val album = around.filter { it.mediaAlbumId == message.mediaAlbumId }.sortedBy { it.id }
        return album.ifEmpty { listOf(message) }
    }

    suspend fun publicMessage(username: String, messageId: Long): Message {
        val chat = client.searchPublicChat(username).getOrThrow()
        // TDLib message ids are server ids shifted by 20 bits.
        return client.getMessage(chat.id, messageId shl 20).getOrThrow()
    }

    suspend fun chatIdForUsername(username: String): Long = client.searchPublicChat(username).getOrThrow().id

    /** Chat id behind an invite link, or null when the user is not a member yet. */
    suspend fun chatIdForInvite(link: String): Long? =
        client.checkChatInviteLink(link).getOrThrow().chatId.takeIf { it != 0L }

    /** Newest messages with downloadable media in a chat, newest first. */
    suspend fun recentMediaMessages(chatId: Long, limit: Int): List<Message> {
        val found = mutableListOf<Message>()
        var from = 0L
        for (page in 0 until MAX_HISTORY_PAGES) {
            val batch = client.getChatHistory(chatId, from, 0, HISTORY_PAGE, false).getOrThrow()
                .messages.filterNotNull()
            if (batch.isEmpty()) break
            found += batch.filter { mediaOf(it).isNotEmpty() }
            if (found.size >= limit) break
            from = batch.last().id
        }
        return found.take(limit)
    }

    fun mediaOf(message: Message): List<TelegramMedia> {
        val base = "telegram_${message.chatId}_${message.id shr 20}"
        val key = TelegramArchive.accountKey(message.chatId, message.id shr 20)
        fun media(file: TdFile, name: String) =
            TelegramMedia(file.id, name, file.size.takeIf { it > 0 } ?: file.expectedSize, key)
        return when (val c = message.content) {
            is MessageVideo -> listOf(media(c.video.video, c.video.fileName.ifBlank { "$base.mp4" }))
            is MessagePhoto -> listOfNotNull(c.photo.sizes.maxByOrNull { it.width * it.height }?.let { media(it.photo, "$base.jpg") })
            is MessageDocument -> listOf(media(c.document.document, c.document.fileName.ifBlank { base }))
            is MessageAudio -> listOf(media(c.audio.audio, c.audio.fileName.ifBlank { "$base.mp3" }))
            is MessageAnimation -> listOf(media(c.animation.animation, c.animation.fileName.ifBlank { "$base.mp4" }))
            is MessageVoiceNote -> listOf(media(c.voiceNote.voice, "$base.ogg"))
            is MessageVideoNote -> listOf(media(c.videoNote.video, "$base.mp4"))
            else -> emptyList()
        }
    }

    /**
     * Downloads a file through TDLib and reports progress as (bytes done, total bytes).
     * Returns the local path of the finished file inside TDLib's cache.
     */
    suspend fun download(fileId: Int, onProgress: (Long, Long) -> Unit): File {
        val progressJob = scope.launch {
            client.fileUpdates.filter { it.file.id == fileId }.collect { u ->
                val total = u.file.size.takeIf { it > 0 } ?: u.file.expectedSize
                onProgress(u.file.local.downloadedSize, total)
            }
        }
        try {
            // Priority 32 is TDLib's highest (1 is its lowest), so our files go ahead of
            // anything TDLib fetches in the background, like chat photos and previews.
            val file = client.downloadFile(fileId, DOWNLOAD_PRIORITY, 0, 0, true).getOrThrow()
            if (!file.local.isDownloadingCompleted) throw TelegramException(500, "Download incomplete")
            return File(file.local.path)
        } finally {
            progressJob.cancel()
        }
    }

    /** Drops a file from TDLib's cache once ALO has its own copy, so videos are not stored twice. */
    suspend fun forgetCached(fileId: Int) {
        client.deleteFile(fileId)
    }

    suspend fun cancelDownload(fileId: Int) {
        client.cancelDownloadFile(fileId, false)
    }

    private fun <T> TdlResult<T>.getOrThrow(): T = when (this) {
        is TdlResult.Success -> result
        is TdlResult.Failure -> throw TelegramException(code, message)
    }

    private fun <T> TdlResult<T>.getOrNull(): T? = (this as? TdlResult.Success)?.result

    private companion object {
        const val TAG = "AloTelegram"
        const val LOG_OUT_TIMEOUT_MS = 10_000L
        const val CLOSE_TIMEOUT_MS = 5_000L
        const val HISTORY_PAGE = 50
        const val MAX_HISTORY_PAGES = 40
        const val DOWNLOAD_PRIORITY = 32
    }
}
