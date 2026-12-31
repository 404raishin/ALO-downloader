package com.alo.downloader.ui.accounts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alo.downloader.core.login.LoginPageRules
import com.alo.downloader.core.login.LoginProblem
import com.alo.downloader.core.login.SiteAddress
import com.alo.downloader.data.cookie.DesktopLoginBrowser
import com.alo.downloader.engine.browser.BrowserProcess
import com.alo.downloader.host.browser.BrowserException
import com.alo.downloader.host.browser.LoginWindow
import com.alo.downloader.host.browser.PlainWindow
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject

data class LoginWindowState(
    val phase: Phase = Phase.STARTING,
    /** Where the window is now. */
    val url: String? = null,
    val loading: Boolean = true,
    val problem: Pair<LoginProblem, String>? = null,
    /** Why the window did not open. */
    val error: String = "",
    /** Every host the window was on, also in windows the site opened. */
    val hosts: Set<String> = emptySet(),
    /** Goes up each time the window's cookies were read. */
    val looks: Int = 0,
    /** ALO cannot see into the window; it reads the login after the window closed. */
    val plain: Boolean = false,
) {
    enum class Phase { STARTING, OPEN, CLOSED, MISSING, FAILED }
}

/** Opens the login window and follows it until the user closes it or leaves the screen. */
@HiltViewModel
class LoginWindowViewModel @Inject constructor(private val browser: DesktopLoginBrowser) : ViewModel() {
    private val _state = MutableStateFlow(LoginWindowState())
    val state: StateFlow<LoginWindowState> = _state.asStateFlow()

    private var window: LoginWindow? = null
    private var plain: PlainWindow? = null
    private var following: Job? = null

    /** [open], unless a window is followed already. */
    fun start(url: String, watch: Boolean) {
        if (following == null) open(url, watch)
    }

    /**
     * [watch] for a website of the user's choice: its login may live in cookies that are gone once
     * the window closes. A known platform's do not, and some refuse a window a program watches.
     */
    fun open(url: String, watch: Boolean) {
        following?.cancel()
        following = viewModelScope.launch {
            _state.update { LoginWindowState(hosts = it.hosts) }
            try {
                if (watch || browser.proxyWantsLogin()) follow(browser.open(), url) else await(browser.openPlain(url))
            } catch (e: IOException) {
                val phase = if (BrowserProcess.supported) LoginWindowState.Phase.FAILED else LoginWindowState.Phase.MISSING
                _state.update { it.copy(phase = phase, loading = false, error = e.message.orEmpty()) }
            }
        }
    }

    private suspend fun await(opened: PlainWindow) {
        plain = opened
        _state.update { it.copy(phase = LoginWindowState.Phase.OPEN, loading = false, looks = 1, plain = true) }
        try {
            while (opened.open) delay(LOOK_MS)
        } finally {
            browser.closeLater(opened)
            plain = null
        }
        readClosed()
    }

    private suspend fun follow(opened: LoginWindow, url: String) {
        window = opened
        _state.update { it.copy(phase = LoginWindowState.Phase.OPEN, looks = 1) }
        val hosts = viewModelScope.launch {
            opened.browser.pages.collect { pages ->
                _state.update { state -> state.copy(hosts = state.hosts + pages.values.mapNotNull { SiteAddress.hostOf(it.url) }.filter { it.isNotEmpty() }) }
            }
        }
        try {
            opened.page.open(url)
            while (opened.open) {
                delay(LOOK_MS)
                browser.sync()
                val page = opened.page
                _state.update { it.copy(url = page.url, loading = !page.loaded, problem = problem(opened), looks = it.looks + 1) }
            }
        } finally {
            browser.closeLater(opened)
            hosts.cancel()
            window = null
        }
        readClosed()
    }

    private suspend fun readClosed() {
        _state.update { it.copy(loading = true) }
        browser.syncClosed()
        _state.update { it.copy(phase = LoginWindowState.Phase.CLOSED, loading = false, problem = null, looks = it.looks + 1) }
    }

    private fun problem(window: LoginWindow): Pair<LoginProblem, String>? {
        val page = window.page
        page.error?.takeIf { it != "net::ERR_ABORTED" }?.let { return LoginProblem.NETWORK to it }
        return LoginPageRules.problemForStatus(page.status)?.let { it to page.status.toString() }
    }

    fun go(url: String) {
        val open = window
        if (open != null) open.page.open(url) else open(url, watch = true)
    }

    fun reload() {
        window?.page?.reload()
    }

    /** Closes a plain window for the user. */
    fun finish() {
        viewModelScope.launch { plain?.close() }
    }

    fun show() {
        plain?.bringToFront()
        viewModelScope.launch {
            try {
                window?.bringToFront()
            } catch (e: BrowserException) {
                // It was closed just now; following it says so.
            }
        }
    }

    private companion object {
        const val LOOK_MS = 1_000L
    }
}
