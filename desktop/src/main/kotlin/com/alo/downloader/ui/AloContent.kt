package com.alo.downloader.ui

import androidx.compose.foundation.DefaultContextMenuRepresentation
import androidx.compose.foundation.LocalContextMenuRepresentation
import androidx.compose.foundation.background
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.draganddrop.dragData
import androidx.compose.ui.platform.LocalLocalization
import androidx.compose.ui.platform.PlatformLocalization
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.LocalViewModels
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.alo.downloader.R
import com.alo.downloader.di.DesktopComponent
import com.alo.downloader.di.viewModelMakers
import com.alo.downloader.platform.LocalUiPlatform
import com.alo.downloader.platform.Toast
import com.alo.downloader.platform.fileAt
import com.alo.downloader.ui.common.LocalScreenParts
import com.alo.downloader.ui.common.LocalSideMargin
import com.alo.downloader.ui.navigation.AloNavHost
import com.alo.downloader.ui.theme.AloTheme
import com.alo.downloader.ui.theme.WindowsFont
import com.alo.downloader.ui.theme.isDarkTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.runBlocking

/** Everything inside ALO's window. [links] are texts with links from outside the window. */
@Composable
fun AloContent(
    app: DesktopComponent,
    links: MutableSharedFlow<String>,
    pendingRoute: String? = null,
    onPendingRouteConsumed: () -> Unit = {},
    onDark: (Boolean) -> Unit = {},
) {
    // Read before the first picture: a dark ALO must not open white.
    val atStart = remember(app) { runBlocking { app.settings().current() } }
    val settings by app.settings().settings.collectAsStateWithLifecycle(initialValue = atStart)
    val makers = remember(app) { app.viewModelMakers() }
    val dark = isDarkTheme(settings)
    LaunchedEffect(dark) { onDark(dark) }
    WindowKeys.Listen()
    CompositionLocalProvider(LocalUiPlatform provides app.ui(), LocalViewModels provides makers, LocalScreenParts provides WindowParts) {
        AloTheme(settings) { WindowsFont { TextMenu {
            Surface(color = MaterialTheme.colorScheme.background) {
                DropTarget(onText = { links.tryEmit(it) }) {
                    BoxWithConstraints {
                        val sideBar = maxWidth >= SIDE_BAR_FROM
                        val width = if (sideBar) maxWidth - SIDE_BAR else maxWidth
                        CompositionLocalProvider(LocalSideMargin provides ((width - READABLE) / 2).coerceAtLeast(0.dp)) {
                            AloNavHost(pendingRoute, onPendingRouteConsumed, sideBar)
                        }
                    }
                    IncomingLinks(links, app.settings())
                    ToastHost(app)
                }
            }
        } } }
    }
}

/** The right-click menu of text fields and selected text. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun TextMenu(content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val words = object : PlatformLocalization {
        override val copy = stringResource(R.string.error_copy)
        override val cut = stringResource(R.string.cut)
        override val paste = stringResource(R.string.paste)
        override val selectAll = stringResource(R.string.select_all)
    }
    CompositionLocalProvider(
        LocalLocalization provides words,
        LocalContextMenuRepresentation provides DefaultContextMenuRepresentation(colors.surfaceContainer, colors.onSurface, colors.onSurface.copy(alpha = 0.08f)),
        content = content,
    )
}

@Composable
private fun ToastHost(app: DesktopComponent) {
    var toast by remember { mutableStateOf<Toast?>(null) }
    LaunchedEffect(app) {
        app.ui().toasts.collectLatest {
            toast = it
            delay(if (it.long) 6000 else 3000)
            toast = null
        }
    }
    Box(Modifier.fillMaxSize().padding(bottom = 88.dp), Alignment.BottomCenter) {
        toast?.let { Snackbar(Modifier.padding(horizontal = 24.dp).widthIn(max = 600.dp)) { Text(it.text) } }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun DropTarget(onText: (String) -> Unit, content: @Composable () -> Unit) {
    var over by remember { mutableStateOf(false) }
    val target = remember {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) { over = true }
            override fun onExited(event: DragAndDropEvent) { over = false }
            override fun onEnded(event: DragAndDropEvent) { over = false }
            override fun onDrop(event: DragAndDropEvent): Boolean {
                over = false
                return textOf(event.dragData())?.let(onText) != null
            }
        }
    }
    Box(Modifier.fillMaxSize().dragAndDropTarget(shouldStartDragAndDrop = { true }, target = target)) {
        content()
        if (over) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f)), Alignment.Center) {
                Text(stringResource(R.string.drop_here), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }
    }
}

/** Browsers drag a link as text or as a small .url file. */
@OptIn(ExperimentalComposeUiApi::class)
private fun textOf(data: DragData): String? = when (data) {
    is DragData.Text -> data.readText()
    is DragData.FilesList -> data.readFiles().mapNotNull(::fileAt)
        .filter { it.extension.lowercase() in LINK_FILES && it.length() < MAX_LINK_FILE }
        .joinToString("\n") { file -> runCatching { file.readText() }.getOrDefault("") }
        .ifBlank { null }
    else -> null
}

private val LINK_FILES = setOf("url", "txt")
private const val MAX_LINK_FILE = 1L shl 20
private val SIDE_BAR_FROM = 840.dp
private val SIDE_BAR = 80.dp

/** Material's widest body for one column. */
private val READABLE = 840.dp
