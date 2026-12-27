package com.alo.downloader.ui.accounts

import android.webkit.RenderProcessGoneDetail
import android.annotation.TargetApi
import com.alo.downloader.data.cookie.CaptureResult
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceResponse
import android.webkit.WebResourceRequest
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.alo.downloader.R
import com.alo.downloader.core.login.LoginPageRules
import com.alo.downloader.core.login.LoginProblem
import com.alo.downloader.core.login.SiteAddress
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import com.alo.downloader.core.model.Platform
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width

/**
 * Built-in browser for logging in to a platform. Once the platform's session cookie shows
 * up, the cookies are copied into the encrypted vault and used for downloads.
 *
 * With [startUrl] it logs in to any website the user typed instead: it shows an address bar,
 * and Save keeps the cookies of the pages visited on that site.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebLoginScreen(
    platform: Platform,
    onDone: () -> Unit,
    startUrl: String? = null,
    viewModel: AccountsViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val siteMode = startUrl != null
    val startHost = startUrl?.let(SiteAddress::hostOf).orEmpty()
    val site = SiteAddress.siteOf(startHost)
    val label = if (siteMode) site else platform.displayName
    val homeUrl = startUrl ?: platform.loginUrl ?: "about:blank"
    // Google refuses sign-in inside apps on every site but its own.
    val guardDomains = if (siteMode) listOf(site) else platform.domains
    // Hosts of this site visited while logging in; Save keeps their cookies.
    val visitedHosts = remember { mutableSetOf<String>().apply { if (startHost.isNotEmpty()) add(startHost) } }
    var address by remember { mutableStateOf(startUrl.orEmpty()) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var loading by remember { mutableStateOf(true) }
    var detected by remember { mutableStateOf(false) }
    // A login the site refused is still in the browser when this opens; it only counts once it changes.
    val loginAtOpen = remember { if (siteMode) emptySet() else viewModel.webViewLogin(platform) }
    var saving by remember { mutableStateOf(false) }
    val checkLogin: (String?) -> Unit = { url ->
        if (!siteMode && !detected && !LoginPageRules.stillSigningIn(url)) {
            val login = viewModel.webViewLogin(platform)
            detected = login.isNotEmpty() && (login != loginAtOpen || !viewModel.isExpired(platform))
        }
    }
    val warningShown by viewModel.instagramWarningShown.collectAsStateWithLifecycle()
    var showWarningDialog by remember { mutableStateOf(true) }
    var problem by remember { mutableStateOf<Pair<LoginProblem, String>?>(null) }
    var pageToken by remember { mutableStateOf(0) }
    // The page a problem belongs to. WebView starts its own "Webpage not available" page
    // for the same address after an HTTP error, and that must not wipe the problem.
    var problemUrl by remember { mutableStateOf<String?>(null) }
    var triedOtherWay by remember { mutableStateOf(false) }

    val tryOtherWay = {
        webView?.let { wv ->
            problem = null
            problemUrl = null
            triedOtherWay = true
            // The other way: the WebView's own user agent and the site's home page,
            // which shows the login form when signed out.
            LoginWebView.useStockUserAgent(wv)
            wv.loadUrl(if (siteMode) homeUrl else platform.domains.firstOrNull()?.let { "https://www.$it/" } ?: homeUrl)
        }
        Unit
    }

    val save = if (siteMode) {
        {
            saving = true
            viewModel.captureSite(visitedHosts.toList()) { count ->
                Toast.makeText(
                    context,
                    if (count > 0) context.getString(R.string.site_login_saved, count, site)
                    else context.getString(R.string.site_login_nothing, site),
                    Toast.LENGTH_SHORT,
                ).show()
                onDone()
            }
        }
    } else {
        {
        saving = true
        viewModel.capture(platform) { result ->
            Toast.makeText(
                context,
                when (result) {
                    CaptureResult.LOGGED_IN -> R.string.login_saved
                    CaptureResult.COOKIES_ONLY -> R.string.login_saved_partial
                    CaptureResult.KEPT_SAVED_LOGIN -> R.string.login_kept_saved
                    CaptureResult.NOTHING -> R.string.login_nothing_yet
                },
                Toast.LENGTH_SHORT,
            ).show()
            onDone()
        }
        }
    }

    BackHandler {
        val wv = webView
        if (wv != null && wv.canGoBack()) wv.goBack() else onDone()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.action_login_platform, label)) },
                navigationIcon = {
                    IconButton(onClick = onDone) { Icon(Icons.Outlined.Close, stringResource(R.string.close)) }
                },
                actions = {
                    IconButton(onClick = { webView?.reload() }) { Icon(Icons.Outlined.Refresh, stringResource(R.string.reload)) }
                    TextButton(onClick = save, enabled = !saving) { Text(stringResource(R.string.save)) }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (siteMode) {
                AddressBar(
                    address = address,
                    onAddressChange = { address = it },
                    onGo = { SiteAddress.normalize(address)?.let { url -> webView?.loadUrl(url) } },
                )
            }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (platform == Platform.INSTAGRAM) {
                LoginNote(stringResource(R.string.instagram_warning) + "\n\n" + stringResource(R.string.login_note_instagram_check), Modifier.padding(12.dp))
            }
            if (platform == Platform.YOUTUBE) LoginNote(stringResource(R.string.login_note_youtube), Modifier.padding(12.dp))
            problem?.let { (kind, detail) ->
                LoginProblemCard(
                    text = when (kind) {
                        LoginProblem.RATE_LIMITED -> stringResource(R.string.login_problem_rate_limited, label)
                        LoginProblem.BLOCKED -> stringResource(R.string.login_problem_blocked, label, detail.toIntOrNull() ?: 0)
                        LoginProblem.SERVER_ERROR -> stringResource(R.string.login_problem_server, label, detail.toIntOrNull() ?: 0)
                        LoginProblem.HTTP_ERROR -> stringResource(R.string.login_problem_http, label, detail.toIntOrNull() ?: 0)
                        LoginProblem.NETWORK -> stringResource(R.string.login_problem_network, detail)
                        LoginProblem.BLANK -> stringResource(R.string.login_problem_blank)
                        LoginProblem.GOOGLE_SIGN_IN -> stringResource(R.string.login_problem_google, label)
                    },
                    showImportHint = triedOtherWay,
                    onReload = { problem = null; problemUrl = null; webView?.reload() },
                    onOtherWay = tryOtherWay,
                )
            }
            if (detected) {
                Button(onClick = save, enabled = !saving, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                    Text(stringResource(R.string.login_detected_save))
                }
            }
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        // Without these, Compose gives the view WRAP_CONTENT, and a WebView of
                        // wrap-content height lays pages out on a zero-height viewport: vh, dvh and
                        // 100% heights all become 0. Instagram's login page is sized with dvh, so
                        // its form ended up inside a 0px box and the screen stayed blank.
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        LoginWebView.configure(this)
                        webChromeClient = object : WebChromeClient() {
                            override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                                if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR) Log.w(TAG, "console: ${m.message()}")
                                return true
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                if (url != null && LoginPageRules.isGoogleSignInFromOtherSite(url, guardDomains)) {
                                    // "Sign in with Google" on X and others: Google refuses
                                    // sign-in inside an app's browser and the page stays blank.
                                    // Go back to the site's own form and say why.
                                    Log.w(TAG, "Google sign-in refused in WebView, back to $label login")
                                    view?.stopLoading()
                                    if (view?.canGoBack() == true) view.goBack() else view?.loadUrl(homeUrl)
                                    problem = LoginProblem.GOOGLE_SIGN_IN to ""
                                    problemUrl = homeUrl
                                    return
                                }
                                loading = true
                                if (siteMode && url != null) {
                                    address = url
                                    SiteAddress.hostOf(url)?.takeIf { SiteAddress.sameSite(it, site) }?.let(visitedHosts::add)
                                }
                                // The Google note stays until Reload: going back to the
                                // site's form must not hide the reason it came back.
                                if ((url == null || url != problemUrl) && problem?.first != LoginProblem.GOOGLE_SIGN_IN) {
                                    problem = null
                                    problemUrl = null
                                }
                                pageToken++
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                loading = false
                                checkLogin(url)
                                // Sites draw the form with scripts; check a little later
                                // whether anything showed up, and say so if not.
                                val token = pageToken
                                val page = view ?: return
                                page.postDelayed({
                                    if (token != pageToken || webView == null || problem != null || detected) return@postDelayed
                                    page.evaluateJavascript(LoginWebView.BLANK_CHECK_JS) { result ->
                                        val parts = result.trim('"').split(',').mapNotNull { it.trim().toIntOrNull() }
                                        if (token == pageToken && problem == null && parts.size == 2 &&
                                            LoginPageRules.looksBlank(parts[0], parts[1])
                                        ) {
                                            Log.w(TAG, "blank page at $url")
                                            problem = LoginProblem.BLANK to ""
                                        }
                                    }
                                }, BLANK_CHECK_DELAY_MS)
                            }

                            // Single-page sites finish the login without loading a new page.
                            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) = checkLogin(url)

                            // Without this, Android ends the app, downloads included, when it
                            // reclaims the page's renderer (e.g. while the user reads a 2FA code).
                            @TargetApi(26)
                            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                                Log.w(TAG, "login page's renderer is gone")
                                onDone()
                                return true
                            }

                            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                                if (request?.isForMainFrame != true) return
                                Log.w(TAG, "error ${error?.errorCode} ${error?.description} at ${request.url}")
                                // An HTTP error page also arrives here; keep the clearer HTTP reason.
                                if (problem == null) {
                                    problem = LoginProblem.NETWORK to error?.description?.toString().orEmpty()
                                    problemUrl = request.url.toString()
                                }
                            }

                            override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, response: WebResourceResponse?) {
                                if (request?.isForMainFrame != true) return
                                val status = response?.statusCode ?: return
                                Log.w(TAG, "http $status at ${request.url}")
                                LoginPageRules.problemForStatus(status)?.let {
                                    problem = it to status.toString()
                                    problemUrl = request.url.toString()
                                }
                            }

                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                val url = request?.url ?: return false
                                if (url.scheme == "http" || url.scheme == "https") return false
                                // A WebView can't open intent:// links. Follow the page's own
                                // web fallback the way Chrome would, instead of stopping.
                                val fallback = LoginPageRules.intentFallbackUrl(url.toString())
                                Log.i(TAG, "not following ${url.scheme} link; fallback=${fallback != null}")
                                if (fallback != null) view?.loadUrl(fallback)
                                return true
                            }
                        }
                        loadUrl(homeUrl)
                        webView = this
                    }
                },
                onRelease = { webView = null; it.destroy() },
            )
        }
    }

    if (platform == Platform.INSTAGRAM && !warningShown && showWarningDialog) {
        AlertDialog(
            onDismissRequest = { showWarningDialog = false; viewModel.markInstagramWarningShown() },
            title = { Text(stringResource(R.string.instagram_warning_title)) },
            text = { Text(stringResource(R.string.instagram_warning)) },
            confirmButton = {
                TextButton(onClick = { showWarningDialog = false; viewModel.markInstagramWarningShown() }) {
                    Text(stringResource(R.string.understood))
                }
            },
        )
    }
}

@Composable
private fun AddressBar(address: String, onAddressChange: (String) -> Unit, onGo: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        OutlinedTextField(
            value = address,
            onValueChange = onAddressChange,
            modifier = Modifier.weight(1f),
            singleLine = true,
            textStyle = MaterialTheme.typography.bodySmall,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { onGo() }),
        )
        TextButton(onClick = onGo) { Text(stringResource(R.string.site_open)) }
    }
}

@Composable
private fun LoginProblemCard(text: String, showImportHint: Boolean, onReload: () -> Unit, onOtherWay: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(text, color = MaterialTheme.colorScheme.onErrorContainer)
            if (showImportHint) {
                Text(
                    stringResource(R.string.login_problem_import_hint),
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            Row(Modifier.padding(top = 8.dp)) {
                TextButton(onClick = onReload) { Text(stringResource(R.string.reload)) }
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = onOtherWay) { Text(stringResource(R.string.login_try_other_way)) }
            }
        }
    }
}

private const val TAG = "WebLogin"
private const val BLANK_CHECK_DELAY_MS = 6_000L
