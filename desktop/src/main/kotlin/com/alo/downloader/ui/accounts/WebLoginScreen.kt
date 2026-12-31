package com.alo.downloader.ui.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.alo.downloader.R
import com.alo.downloader.core.login.LoginPageRules
import com.alo.downloader.core.login.SiteAddress
import com.alo.downloader.core.model.Platform
import com.alo.downloader.data.cookie.CaptureResult
import com.alo.downloader.platform.LocalUiPlatform
import com.alo.downloader.ui.accounts.LoginWindowState.Phase
import com.alo.downloader.ui.common.IconAction
import com.alo.downloader.ui.common.LocalSideMargin
import com.alo.downloader.ui.common.WithScrollbar
import com.alo.downloader.ui.common.topBarInsets

/**
 * Logging in to a platform in a window of the installed browser. Once the user
 * closes it, the platform's cookies are copied into the encrypted vault and used for downloads.
 *
 * With [startUrl] it logs in to any website the user typed instead: it shows an address bar,
 * and Save keeps the cookies of the pages visited on that site.
 */
@Composable
fun WebLoginScreen(
    platform: Platform,
    onDone: () -> Unit,
    startUrl: String? = null,
    viewModel: AccountsViewModel = hiltViewModel(),
    login: LoginWindowViewModel = hiltViewModel(),
) {
    val ui = LocalUiPlatform.current
    val siteMode = startUrl != null
    val startHost = startUrl?.let(SiteAddress::hostOf).orEmpty()
    val site = SiteAddress.siteOf(startHost)
    val label = if (siteMode) site else platform.displayName
    val homeUrl = startUrl ?: platform.loginUrl ?: "about:blank"
    val state by login.state.collectAsStateWithLifecycle()
    var address by remember { mutableStateOf(startUrl.orEmpty()) }
    var detected by remember { mutableStateOf(false) }
    // A login the site refused is still in the browser when this opens; it only counts once it changes.
    var loginAtOpen by remember { mutableStateOf<Set<String>?>(null) }
    var saving by remember { mutableStateOf(false) }
    val warningShown by viewModel.instagramWarningShown.collectAsStateWithLifecycle()
    var showWarningDialog by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) { login.start(homeUrl, watch = siteMode) }
    LaunchedEffect(state.url) { if (siteMode) state.url?.takeIf { it.startsWith("http") }?.let { address = it } }
    LaunchedEffect(state.looks) {
        if (siteMode || state.looks == 0) return@LaunchedEffect
        val held = viewModel.webViewLogin(platform)
        val before = loginAtOpen ?: held.also { loginAtOpen = it }
        if (!detected && !LoginPageRules.stillSigningIn(state.url)) {
            detected = held.isNotEmpty() && (held != before || !viewModel.isExpired(platform))
        }
    }

    val save = {
        saving = true
        if (siteMode) {
            val hosts = state.hosts.filter { SiteAddress.sameSite(it, site) } + startHost
            viewModel.captureSite(hosts.distinct()) { count ->
                ui.toast(if (count > 0) ui.get(R.string.site_login_saved, count, site) else ui.get(R.string.site_login_nothing, site))
                onDone()
            }
        } else {
            viewModel.capture(platform) { result ->
                ui.toast(
                    when (result) {
                        CaptureResult.LOGGED_IN -> R.string.login_saved
                        CaptureResult.COOKIES_ONLY -> R.string.login_saved_partial
                        CaptureResult.KEPT_SAVED_LOGIN -> R.string.login_kept_saved
                        CaptureResult.NOTHING -> R.string.login_nothing_yet
                    },
                )
                onDone()
            }
        }
    }

    var saveOnceClosed by remember { mutableStateOf(false) }
    LaunchedEffect(state.phase, detected) {
        if (state.plain && state.phase == Phase.CLOSED && !saving && (detected || saveOnceClosed)) save()
    }

    LoginWindowPage(
        platform = platform,
        label = label,
        state = state,
        address = address.takeIf { siteMode },
        detected = detected,
        saving = saving,
        onClose = onDone,
        onSave = {
            if (state.plain && state.phase == Phase.OPEN) {
                saveOnceClosed = true
                login.finish()
            } else {
                save()
            }
        },
        onAddressChange = { address = it },
        onGo = login::go,
        onReload = login::reload,
        onShow = login::show,
        onOpenAgain = { login.open(homeUrl, watch = siteMode) },
        // The site's home page shows the login form when signed out.
        otherWay = if (siteMode) homeUrl else platform.domains.firstOrNull()?.let { "https://www.$it/" } ?: homeUrl,
    )

    if (platform == Platform.INSTAGRAM && !warningShown && showWarningDialog) {
        val understood = { showWarningDialog = false; viewModel.markInstagramWarningShown() }
        AlertDialog(
            onDismissRequest = understood,
            title = { Text(stringResource(R.string.instagram_warning_title)) },
            text = { Text(stringResource(R.string.instagram_warning)) },
            confirmButton = { TextButton(onClick = understood) { Text(stringResource(R.string.understood)) } },
        )
    }
}

/** [address] is null when the platform is fixed. */
@Composable
internal fun LoginWindowPage(
    platform: Platform,
    label: String,
    state: LoginWindowState,
    address: String?,
    detected: Boolean,
    saving: Boolean,
    onClose: () -> Unit,
    onSave: () -> Unit,
    onAddressChange: (String) -> Unit,
    onGo: (String) -> Unit,
    onReload: () -> Unit,
    onShow: () -> Unit,
    onOpenAgain: () -> Unit,
    otherWay: String,
) {
    var triedOtherWay by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.action_login_platform, label)) },
                windowInsets = topBarInsets(),
                navigationIcon = { IconAction(Icons.Outlined.Close, stringResource(R.string.close), onClose) },
                actions = {
                    IconAction(Icons.Outlined.Refresh, stringResource(R.string.reload), onReload, enabled = state.phase == Phase.OPEN && !state.plain)
                    TextButton(onClick = onSave, enabled = !saving && (state.phase == Phase.OPEN || state.phase == Phase.CLOSED)) { Text(stringResource(R.string.save)) }
                },
            )
        },
    ) { padding ->
        val scroll = rememberScrollState()
        WithScrollbar(scroll, Modifier.padding(padding)) { Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = LocalSideMargin.current)) {
            if (address != null) {
                AddressBar(
                    address = address,
                    onAddressChange = onAddressChange,
                    onGo = { SiteAddress.normalize(address)?.let(onGo) },
                )
            }
            if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (platform == Platform.INSTAGRAM) {
                LoginNote(stringResource(R.string.instagram_warning) + "\n\n" + stringResource(R.string.login_note_instagram_check), Modifier.padding(12.dp))
            }
            if (platform == Platform.YOUTUBE) LoginNote(stringResource(R.string.login_note_youtube), Modifier.padding(12.dp))
            state.problem?.let { (kind, detail) ->
                LoginProblemCard(
                    text = loginProblemText(kind, detail, label),
                    showImportHint = triedOtherWay,
                    onReload = onReload,
                    onOtherWay = {
                        triedOtherWay = true
                        onGo(otherWay)
                    },
                )
            }
            if (detected) {
                Button(onClick = onSave, enabled = !saving, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                    Text(stringResource(R.string.login_detected_save))
                }
            }
            Column(
                Modifier.fillMaxWidth().padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    when (state.phase) {
                        Phase.STARTING -> stringResource(R.string.login_window_starting)
                        Phase.OPEN -> stringResource(if (state.plain) R.string.login_window_plain else R.string.login_window_open)
                        Phase.CLOSED -> stringResource(R.string.login_window_closed)
                        Phase.MISSING -> stringResource(R.string.login_window_missing)
                        Phase.FAILED -> stringResource(R.string.login_window_failed, state.error)
                    },
                    style = MaterialTheme.typography.bodyLarge,
                )
                when (state.phase) {
                    Phase.STARTING -> Unit
                    Phase.OPEN -> FilledTonalButton(onClick = onShow) { Text(stringResource(R.string.login_window_show)) }
                    else -> FilledTonalButton(onClick = onOpenAgain, enabled = !saving) { Text(stringResource(R.string.login_window_again)) }
                }
            }
        } }
    }
}
