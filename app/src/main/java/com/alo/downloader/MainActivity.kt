package com.alo.downloader

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.alo.downloader.core.login.SiteAddress
import com.alo.downloader.core.model.Platform
import com.alo.downloader.data.settings.AppSettings
import com.alo.downloader.data.settings.SettingsRepository
import com.alo.downloader.platform.AndroidUiPlatform
import com.alo.downloader.platform.LocalUiPlatform
import com.alo.downloader.ui.navigation.AloNavHost
import com.alo.downloader.ui.navigation.Routes
import com.alo.downloader.ui.theme.AloTheme
import com.alo.downloader.update.AppUpdater
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : AppCompatActivity() {
    @Inject lateinit var settingsRepository: SettingsRepository
    @Inject lateinit var appUpdater: AppUpdater

    /** Screen (a nav route) a notification asked for, consumed by the nav host. */
    private val pendingRoute = mutableStateOf<String?>(null)

    private val permissionRequest =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }

    private val uiPlatform by lazy { AndroidUiPlatform(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // A recreated activity still has its first intent, whose login was opened already.
        if (savedInstanceState == null) pendingRoute.value = routeFor(intent)
        askPermissions()
        setContent {
            val settings by settingsRepository.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
            AloTheme(settings) {
                CompositionLocalProvider(LocalUiPlatform provides uiPlatform) {
                    AloNavHost(
                        pendingRoute = pendingRoute.value,
                        onPendingRouteConsumed = { pendingRoute.value = null },
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (!BuildConfig.DEBUG) lifecycleScope.launch { appUpdater.checkIfDue() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        routeFor(intent)?.let { pendingRoute.value = it }
    }

    private fun routeFor(intent: Intent?): String? {
        if (intent?.getBooleanExtra(EXTRA_APP_UPDATE, false) == true) return Routes.ABOUT
        // Other apps can start this activity too, so the address is checked again here.
        intent?.getStringExtra(EXTRA_LOGIN_URL)?.let(SiteAddress::normalize)?.let { return Routes.siteLogin(it) }
        val platform = Platform.fromId(intent?.getStringExtra(EXTRA_LOGIN_PLATFORM) ?: return null)
        return when {
            platform == Platform.TELEGRAM -> Routes.TELEGRAM
            platform.supportsWebLogin -> Routes.login(platform)
            else -> null
        }
    }

    private fun askPermissions() {
        val wanted = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
            // Android 7-9 write to the public Download folder directly.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (wanted.isNotEmpty()) permissionRequest.launch(wanted.toTypedArray())
    }

    companion object {
        const val EXTRA_LOGIN_PLATFORM = "login_platform"

        /** Page to log in on, for sites without a built-in login. */
        const val EXTRA_LOGIN_URL = "login_url"

        /** Opens the page with the new version of ALO. */
        const val EXTRA_APP_UPDATE = "app_update"
    }
}
