package com.alo.downloader.ui.accounts

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import com.alo.downloader.R
import com.alo.downloader.core.login.SiteAddress
import com.alo.downloader.core.model.Platform
import com.alo.downloader.ui.settings.SettingsPage

/** Placeholder: a page with only a way back. */
@Composable
fun WebLoginScreen(
    platform: Platform,
    onDone: () -> Unit,
    startUrl: String? = null,
    viewModel: AccountsViewModel = hiltViewModel(),
) {
    val site = startUrl?.let(SiteAddress::hostOf) ?: platform.displayName
    SettingsPage(title = stringResource(R.string.action_login_platform, site), onBack = onDone) {}
}
