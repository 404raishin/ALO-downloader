package com.alo.downloader.ui.navigation

import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.savedstate.read
import com.alo.downloader.R
import com.alo.downloader.platform.LocalUiPlatform
import com.alo.downloader.core.model.Platform
import com.alo.downloader.ui.accounts.AccountsScreen
import com.alo.downloader.ui.accounts.WebLoginScreen
import com.alo.downloader.ui.home.HomeScreen
import com.alo.downloader.ui.library.LibraryScreen
import com.alo.downloader.ui.settings.AboutScreen
import com.alo.downloader.ui.settings.AppearanceSettingsScreen
import com.alo.downloader.ui.settings.DiagnosticsScreen
import com.alo.downloader.ui.settings.DownloadSettingsScreen
import com.alo.downloader.ui.settings.NetworkSettingsScreen
import com.alo.downloader.ui.settings.SettingsDestination
import com.alo.downloader.ui.settings.SettingsScreen
import com.alo.downloader.data.db.DownloadedFileEntity
import com.alo.downloader.ui.settings.EnginesScreen
import com.alo.downloader.ui.telegram.TelegramLoginScreen
import com.alo.downloader.ui.templates.TemplatesScreen
import com.alo.downloader.ui.viewer.ViewerScreen
import java.net.URLEncoder

object Routes {
    const val HOME = "home"
    const val LIBRARY = "library"
    const val SETTINGS = "settings"
    const val APPEARANCE = "settings/appearance"
    const val DOWNLOAD = "settings/download"
    const val NETWORK = "settings/network"
    const val ACCOUNTS = "settings/accounts"
    const val TEMPLATES = "settings/templates"
    const val ENGINES = "settings/engines"
    const val ABOUT = "settings/about"
    const val DIAGNOSTICS = "settings/diagnostics"
    const val LOGIN = "login/{platform}"
    const val SITE_LOGIN = "site-login?url={url}"
    const val TELEGRAM = "settings/telegram"
    const val VIEWER = "viewer/{fileId}"

    fun viewer(fileId: Long) = "viewer/$fileId"

    fun login(platform: Platform) = "login/${platform.id}"

    fun siteLogin(url: String) = "site-login?url=${URLEncoder.encode(url, "UTF-8").replace("+", "%20")}"
}

private data class TopLevel(val route: String, @StringRes val label: Int, val icon: ImageVector, val selectedIcon: ImageVector)

private val topLevel = listOf(
    TopLevel(Routes.HOME, R.string.nav_home, Icons.Outlined.Download, Icons.Filled.Download),
    TopLevel(Routes.LIBRARY, R.string.nav_library, Icons.Outlined.VideoLibrary, Icons.Filled.VideoLibrary),
    TopLevel(Routes.SETTINGS, R.string.nav_settings, Icons.Outlined.Settings, Icons.Filled.Settings),
)

/**
 * [pendingRoute]: a screen to open, e.g. from a notification. [sideBar] puts the three main
 * screens on the left, for wide windows.
 */
@Composable
fun AloNavHost(pendingRoute: String?, onPendingRouteConsumed: () -> Unit, sideBar: Boolean = false) {
    val nav = rememberNavController()
    val ui = LocalUiPlatform.current
    val backStack by nav.currentBackStackEntryAsState()
    val current = backStack?.destination
    // The one of the three that the screen in front was opened from.
    var section by rememberSaveable { mutableStateOf(Routes.HOME) }
    LaunchedEffect(current?.route) {
        val route = current?.route ?: return@LaunchedEffect
        topLevel.find { route == it.route || route.startsWith(it.route + "/") }?.let { section = it.route }
    }
    val showBar = topLevel.any { tl -> current?.route == tl.route }

    LaunchedEffect(pendingRoute) {
        if (pendingRoute != null) {
            nav.navigate(pendingRoute) { launchSingleTop = true }
            onPendingRouteConsumed()
        }
    }
    val login: (Platform) -> Unit = {
        nav.navigate(if (it == Platform.TELEGRAM) Routes.TELEGRAM else Routes.login(it))
    }

    Row {
        // Nor on a login: leaving that screen would lose it half way.
        if (sideBar && current?.route !in setOf(Routes.VIEWER, Routes.LOGIN, Routes.SITE_LOGIN)) {
            NavigationRail {
                Spacer(Modifier.height(12.dp))
                topLevel.forEach { item ->
                    val selected = section == item.route
                    NavigationRailItem(
                        selected = selected,
                        // Again on the lit one: back to its first page.
                        onClick = { if (!selected || !nav.popBackStack(item.route, inclusive = false)) nav.navigateTopLevel(item.route) },
                        icon = { Icon(if (selected) item.selectedIcon else item.icon, null) },
                        label = { Text(stringResource(item.label)) },
                    )
                }
            }
        }
        Scaffold(
            contentWindowInsets = WindowInsets(0),
            bottomBar = {
                if (showBar && !sideBar) {
                    NavigationBar {
                        topLevel.forEach { item ->
                            val selected = current?.hierarchy?.any { it.route == item.route } == true
                            NavigationBarItem(
                                selected = selected,
                                onClick = { nav.navigateTopLevel(item.route) },
                                icon = { Icon(if (selected) item.selectedIcon else item.icon, null) },
                                label = { Text(stringResource(item.label)) },
                            )
                        }
                    }
                }
            },
        ) { padding ->
            NavHost(
                navController = nav,
                startDestination = Routes.HOME,
                modifier = Modifier.padding(padding).consumeWindowInsets(padding),
            ) {
                composable(Routes.HOME) { HomeScreen(onLogin = login, onSiteLogin = { url -> nav.navigate(Routes.siteLogin(url)) }) }
                composable(Routes.LIBRARY) {
                    LibraryScreen(
                        onLogin = login,
                        onOpenItem = { item ->
                            val first = item.files.firstOrNull()
                            if (first != null && first.isViewable()) nav.navigate(Routes.viewer(first.id)) else if (first != null) ui.openFile(first)
                        },
                        onOpenFile = { file ->
                            if (file.isViewable()) nav.navigate(Routes.viewer(file.id))
                            else ui.openFile(file)
                        },
                    )
                }
                composable(Routes.SETTINGS) {
                    SettingsScreen(onNavigate = { dest ->
                        nav.navigate(
                            when (dest) {
                                SettingsDestination.APPEARANCE -> Routes.APPEARANCE
                                SettingsDestination.DOWNLOAD -> Routes.DOWNLOAD
                                SettingsDestination.NETWORK -> Routes.NETWORK
                                SettingsDestination.ACCOUNTS -> Routes.ACCOUNTS
                                SettingsDestination.TEMPLATES -> Routes.TEMPLATES
                                SettingsDestination.ENGINES -> Routes.ENGINES
                                SettingsDestination.ABOUT -> Routes.ABOUT
                            },
                        )
                    })
                }
                composable(Routes.APPEARANCE) { entry -> AppearanceSettingsScreen(onBack = { nav.popFrom(entry) }) }
                composable(Routes.DOWNLOAD) { entry ->
                    DownloadSettingsScreen(onBack = { nav.popFrom(entry) }, onOpenTemplates = { nav.navigate(Routes.TEMPLATES) })
                }
                composable(Routes.NETWORK) { entry -> NetworkSettingsScreen(onBack = { nav.popFrom(entry) }) }
                composable(Routes.ACCOUNTS) { entry ->
                    AccountsScreen(
                        onBack = { nav.popFrom(entry) },
                        onLogin = login,
                        onTelegram = { nav.navigate(Routes.TELEGRAM) },
                        onSiteLogin = { url -> nav.navigate(Routes.siteLogin(url)) },
                    )
                }
                composable(Routes.TELEGRAM) { entry -> TelegramLoginScreen(onBack = { nav.popFrom(entry) }) }
                composable(Routes.ENGINES) { entry -> EnginesScreen(onBack = { nav.popFrom(entry) }) }
                composable(Routes.VIEWER, arguments = listOf(navArgument("fileId") { type = NavType.LongType })) { entry ->
                    ViewerScreen(fileId = entry.arguments?.read { getLongOrNull("fileId") } ?: 0L, onBack = { nav.popFrom(entry) })
                }
                composable(Routes.TEMPLATES) { entry -> TemplatesScreen(onBack = { nav.popFrom(entry) }) }
                composable(Routes.ABOUT) { entry ->
                    AboutScreen(onBack = { nav.popFrom(entry) }, onDiagnostics = { nav.navigate(Routes.DIAGNOSTICS) })
                }
                composable(Routes.DIAGNOSTICS) { entry -> DiagnosticsScreen(onBack = { nav.popFrom(entry) }) }
                composable(Routes.LOGIN, arguments = listOf(navArgument("platform") { type = NavType.StringType })) { entry ->
                    val platform = Platform.fromId(entry.arguments?.read { getStringOrNull("platform") })
                    WebLoginScreen(platform = platform, onDone = { nav.popFrom(entry) })
                }
                composable(Routes.SITE_LOGIN, arguments = listOf(navArgument("url") { type = NavType.StringType; defaultValue = "" })) { entry ->
                    WebLoginScreen(
                        platform = Platform.GENERIC,
                        startUrl = entry.arguments?.read { getStringOrNull("url") }.orEmpty(),
                        onDone = { nav.popFrom(entry) },
                    )
                }
            }
        }
    }
}

private fun DownloadedFileEntity.isViewable() =
    mimeType.startsWith("video/") || mimeType.startsWith("audio/") || mimeType.startsWith("image/")

/** Leaves [entry]'s screen once: a second tap while it is closing would pop the next one too. */
private fun NavHostController.popFrom(entry: NavBackStackEntry) {
    if (currentBackStackEntry?.id == entry.id) popBackStack()
}

private fun NavHostController.navigateTopLevel(route: String) {
    // Home lies under every other screen. Restoring it could bring back the screens last left instead.
    if (route == Routes.HOME) {
        popBackStack(route, inclusive = false, saveState = true)
        return
    }
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
