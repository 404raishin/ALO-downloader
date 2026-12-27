package com.alo.downloader.telegram

import android.content.Context
import android.os.Build
import android.util.Base64
import com.alo.downloader.BuildConfig
import com.alo.downloader.core.net.ProxyAddress
import com.alo.downloader.data.cookie.CookieVault
import com.alo.downloader.data.settings.SettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.security.SecureRandom
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Owns the TDLib session. The user brings their own API id/hash (my.telegram.org), which
 * is kept in the encrypted vault together with the cookies.
 */
@Singleton
class TelegramRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val vault: CookieVault,
    private val settings: SettingsRepository,
) {
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e ->
            _auth.value = TelegramAuth.Failed(e.message ?: e.toString())
        },
    )
    private val mutex = Mutex()
    private var session: TdlibSession? = null
    // Copies the running session's login state into [auth]; cancelled before that session
    // is closed, so its "closing" states never replace the new session's state.
    private var sessionStateJob: Job? = null
    private val _auth = MutableStateFlow<TelegramAuth>(TelegramAuth.NotConfigured)
    val auth: StateFlow<TelegramAuth> = _auth.asStateFlow()

    val dataDir: File get() = File(context.filesDir, "tdlib")

    val apiId: String? get() = vault.getSecret(KEY_API_ID)
    val isConfigured: Boolean get() = !apiId.isNullOrBlank() && !vault.getSecret(KEY_API_HASH).isNullOrBlank()

    /** Starts TDLib if credentials exist; cheap when it is already running. */
    suspend fun ensureSession(): TdlibSession? = mutex.withLock {
        session?.let { return@withLock it }
        val id = vault.getSecret(KEY_API_ID)?.toIntOrNull() ?: return@withLock null
        val hash = vault.getSecret(KEY_API_HASH)?.takeIf { it.isNotBlank() } ?: return@withLock null
        val created = runCatching {
            TdlibSession(
                databaseDir = dataDir.apply { mkdirs() },
                encryptionKey = databaseKey(),
                apiId = id,
                apiHash = hash,
                deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}",
                systemVersion = "Android ${Build.VERSION.RELEASE}",
                appVersion = "ALO ${BuildConfig.VERSION_NAME}",
                language = Locale.getDefault().language.ifBlank { "en" },
                proxy = settings.proxy.map(ProxyAddress::parse),
            )
        }.getOrElse {
            _auth.value = TelegramAuth.Unsupported(it.message ?: "TDLib failed to start")
            return@withLock null
        }
        session = created
        sessionStateJob = scope.launch {
            created.auth.collectLatest { state ->
                _auth.value = state
                if (state is TelegramAuth.Closed) scope.launch { replaceEnded(created) }
            }
        }
        created
    }

    /** A closed TDLib client never works again (logged out from another device): start a new one. */
    private suspend fun replaceEnded(ended: TdlibSession) {
        mutex.withLock {
            if (session !== ended) return
            closeSession()
            _auth.value = TelegramAuth.Starting
        }
        ensureSession()
    }

    /** Random key for TDLib's local database, kept in the encrypted vault. */
    private fun databaseKey(): ByteArray {
        vault.getSecret(KEY_DB)?.let { return Base64.decode(it, Base64.NO_WRAP) }
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        vault.putSecret(KEY_DB, Base64.encodeToString(key, Base64.NO_WRAP))
        return key
    }

    suspend fun configure(apiId: String, apiHash: String) {
        endSession(logOut = false) {
            vault.putSecret(KEY_API_ID, apiId.trim())
            vault.putSecret(KEY_API_HASH, apiHash.trim())
            _auth.value = TelegramAuth.Starting
        }
        ensureSession()
    }

    suspend fun sendPhone(phone: String) = ensureSession()?.sendPhone(phone)
    suspend fun resendCode() = ensureSession()?.resendCode()
    suspend fun sendCode(code: String) = ensureSession()?.sendCode(code)
    suspend fun sendPassword(password: String) = ensureSession()?.sendPassword(password)

    /**
     * Starts TDLib in the background when Telegram is set up, so it has opened its database
     * and connected before the first download needs it.
     */
    fun warmUp() {
        if (isConfigured) scope.launch { ensureSession() }
    }

    /** Ready session or null when the user is not logged in. */
    suspend fun readySession(): TdlibSession? {
        if (!isConfigured) return null
        val s = ensureSession() ?: return null
        return if (s.awaitReady()) s else null
    }

    suspend fun logOut() {
        endSession(logOut = true) {
            dataDir.deleteRecursively()
            vault.putSecret(KEY_DB, null)
            _auth.value = if (isConfigured) TelegramAuth.Starting else TelegramAuth.NotConfigured
        }
        if (isConfigured) ensureSession()
    }

    /** Forgets API credentials and the local session. */
    suspend fun reset() {
        endSession(logOut = true) {
            dataDir.deleteRecursively()
            vault.putSecret(KEY_API_ID, null)
            vault.putSecret(KEY_API_HASH, null)
            vault.putSecret(KEY_DB, null)
            _auth.value = TelegramAuth.NotConfigured
        }
    }

    /**
     * Closes the session, then runs [cleanUp] before anyone can start a new one. Leaving the
     * screen must not stop this halfway, so it is not cancellable (close() is time-limited).
     */
    private suspend fun endSession(logOut: Boolean, cleanUp: () -> Unit) = withContext(NonCancellable + Dispatchers.IO) {
        mutex.withLock {
            closeSession(logOut)
            cleanUp()
        }
    }

    /** Call with [mutex] held. */
    private suspend fun closeSession(logOut: Boolean = false) {
        // First, so the ending session's states are not shown and do not start a new one.
        sessionStateJob?.cancel()
        sessionStateJob = null
        session?.close(logOut)
        session = null
    }

    private companion object {
        const val KEY_API_ID = "telegram.api_id"
        const val KEY_API_HASH = "telegram.api_hash"
        const val KEY_DB = "telegram.db_key"
    }
}
