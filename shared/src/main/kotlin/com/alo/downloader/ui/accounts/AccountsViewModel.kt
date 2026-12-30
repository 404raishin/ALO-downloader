package com.alo.downloader.ui.accounts

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alo.downloader.R
import com.alo.downloader.core.login.SiteAddress
import com.alo.downloader.core.model.Platform
import com.alo.downloader.core.router.PlatformResolver
import com.alo.downloader.data.cookie.AccountStatus
import com.alo.downloader.data.cookie.CaptureResult
import com.alo.downloader.data.cookie.CookieRepository
import com.alo.downloader.data.cookie.ImportResult
import com.alo.downloader.data.settings.SettingKeys
import com.alo.downloader.data.settings.SettingsRepository
import com.alo.downloader.download.DownloadManager
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@HiltViewModel
class AccountsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val cookies: CookieRepository,
    private val settings: SettingsRepository,
    private val downloadManager: DownloadManager,
) : ViewModel() {
    val accounts: StateFlow<List<AccountStatus>> = cookies.accounts
    val encryptionAvailable: Boolean get() = cookies.encryptionAvailable
    val instagramWarningShown: StateFlow<Boolean> = settings.settings.map { it.instagramWarningShown }
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    init {
        viewModelScope.launch { cookies.refreshStatus() }
    }

    fun import(uri: Uri, onDone: (Result<ImportResult>) -> Unit) {
        viewModelScope.launch {
            val result = runCatching {
                val text = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                } ?: error(context.getString(R.string.cookies_error_unreadable))
                val imported = try {
                    cookies.importCookies(text)
                } catch (e: IllegalArgumentException) {
                    error(context.getString(R.string.cookies_error_format))
                }
                imported.also { check(it.total > 0) { context.getString(R.string.cookies_error_none) } }
            }
            result.getOrNull()?.let { r ->
                r.perPlatform.keys.forEach { if (cookies.isLoggedIn(it)) downloadManager.resumeAfterLogin(it, r.sites) }
            }
            onDone(result)
        }
    }

    fun clear(platform: Platform) {
        viewModelScope.launch { cookies.clear(platform) }
    }

    fun capture(platform: Platform, onDone: (CaptureResult) -> Unit) {
        viewModelScope.launch {
            val result = cookies.captureFromWebView(platform)
            if (result == CaptureResult.LOGGED_IN) downloadManager.resumeAfterLogin(platform)
            onDone(result)
        }
    }

    fun webViewLogin(platform: Platform): Set<String> = cookies.webViewLogin(platform)

    fun isExpired(platform: Platform): Boolean = cookies.isExpired(platform)

    val sites = cookies.sites

    fun captureSite(hosts: Collection<String>, onDone: (Int) -> Unit) {
        viewModelScope.launch {
            val count = cookies.captureSite(hosts)
            if (count > 0) {
                val sites = hosts.map(SiteAddress::siteOf).toSet()
                sites.map(PlatformResolver::fromHost).distinct().forEach { downloadManager.resumeAfterLogin(it, sites) }
            }
            onDone(count)
        }
    }

    fun clearSite(site: String) {
        viewModelScope.launch { cookies.clearSite(site) }
    }

    fun markInstagramWarningShown() {
        viewModelScope.launch { settings.set(SettingKeys.instagramWarningShown, true) }
    }
}
