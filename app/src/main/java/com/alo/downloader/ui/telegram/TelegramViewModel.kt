package com.alo.downloader.ui.telegram

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alo.downloader.core.model.Platform
import com.alo.downloader.download.DownloadManager
import com.alo.downloader.telegram.TelegramAuth
import com.alo.downloader.telegram.TelegramRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Telegram's own words about a failed step; for a refused resend the screen adds what to do. */
data class TelegramError(val text: String, val resend: Boolean)

@HiltViewModel
class TelegramViewModel @Inject constructor(
    private val repository: TelegramRepository,
    private val downloads: DownloadManager,
) : ViewModel() {
    val auth: StateFlow<TelegramAuth> = repository.auth

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    private val _error = MutableStateFlow<TelegramError?>(null)
    val error: StateFlow<TelegramError?> = _error.asStateFlow()

    init {
        viewModelScope.launch { repository.ensureSession() }
        viewModelScope.launch {
            // Posts that failed for want of this login go on by themselves.
            auth.drop(1).filter { it == TelegramAuth.Ready }.collect { downloads.resumeAfterLogin(Platform.TELEGRAM) }
        }
    }

    fun configure(apiId: String, apiHash: String) = act { repository.configure(apiId, apiHash) }
    fun sendPhone(phone: String) = act { repository.sendPhone(phone.filter { it.isDigit() || it == '+' }) }
    fun resendCode() = act(resend = true) { repository.resendCode() }
    fun sendCode(code: String) = act { repository.sendCode(code.trim()) }
    fun sendPassword(password: String) = act { repository.sendPassword(password) }
    fun logOut() = act { repository.logOut() }
    fun reset() = act { repository.reset() }

    private fun act(resend: Boolean = false, block: suspend () -> Unit) {
        viewModelScope.launch {
            _busy.value = true
            _error.value = null
            runCatching { block() }.onFailure { _error.value = TelegramError(it.message ?: it.toString(), resend) }
            _busy.value = false
        }
    }
}
