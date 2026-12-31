package com.alo.downloader.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.TooltipPlacement
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.alo.downloader.R
import com.alo.downloader.platform.LocalUiPlatform
import com.alo.downloader.platform.UiPlatform
import com.alo.downloader.platform.fileAt
import com.alo.downloader.host.windows.Shell
import com.alo.downloader.ui.common.IconTile
import com.alo.downloader.ui.common.ScreenParts
import com.alo.downloader.ui.common.rememberFolderChooser
import com.alo.downloader.ui.settings.SettingsViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.sign

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
object WindowParts : ScreenParts() {
    override val inWindow get() = true
    override val scrollbarWidth get() = 12.dp

    @Composable
    override fun Tooltip(text: String, content: @Composable () -> Unit) = TooltipArea(
        tooltip = {
            Surface(color = MaterialTheme.colorScheme.inverseSurface, shape = MaterialTheme.shapes.extraSmall) {
                Text(text, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall)
            }
        },
        tooltipPlacement = TooltipPlacement.ComponentRect(Alignment.BottomCenter, Alignment.BottomCenter, DpOffset(0.dp, 4.dp)),
        content = content,
    )

    @Composable
    override fun BoxScope.Scrollbar(state: ScrollableState) {
        val adapter = when (state) {
            is ScrollState -> rememberScrollbarAdapter(state)
            is LazyListState -> rememberScrollbarAdapter(state)
            is LazyGridState -> rememberScrollbarAdapter(state)
            else -> error("no scrollbar for $state")
        }
        val color = MaterialTheme.colorScheme.onSurfaceVariant
        Box(Modifier.matchParentSize()) {
            VerticalScrollbar(
                adapter,
                Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 2.dp, horizontal = 2.dp),
                style = ScrollbarStyle(
                    minimalHeight = 48.dp, thickness = 8.dp, shape = MaterialTheme.shapes.extraSmall, hoverDurationMillis = 200,
                    unhoverColor = color.copy(alpha = 0.35f), hoverColor = color.copy(alpha = 0.7f),
                ),
            )
        }
    }

    @Composable
    override fun OnPaste(action: () -> Unit) {
        val latest by rememberUpdatedState(action)
        DisposableEffect(Unit) {
            val handler = { latest() }
            WindowKeys.onPaste += handler
            onDispose { WindowKeys.onPaste -= handler }
        }
    }

    override fun onRightClick(action: (DpOffset) -> Unit): Modifier = Modifier.onPointerEvent(PointerEventType.Press) { event ->
        val press = event.changes.first()
        if (event.button == PointerButton.Secondary && !press.isConsumed) {
            press.consume()
            action(DpOffset(press.position.x.toDp(), press.position.y.toDp()))
        }
    }

    override fun onEnter(action: () -> Unit): Modifier = Modifier.onPreviewKeyEvent { event ->
        val enter = (event.key == Key.Enter || event.key == Key.NumPadEnter) && !WindowKeys.breakingLine
        if (enter && event.type == KeyEventType.KeyDown) if (event.isShiftPressed) WindowKeys.breakLine() else action()
        enter
    }

    override fun tabLeaves(): Modifier = Modifier.composed {
        val focus = LocalFocusManager.current
        onPreviewKeyEvent { event ->
            val tab = event.key == Key.Tab
            if (tab && event.type == KeyEventType.KeyDown) focus.moveFocus(if (event.isShiftPressed) FocusDirection.Previous else FocusDirection.Next)
            tab
        }
    }

    override fun wheelMoves(row: ScrollableState): Modifier = Modifier.onPointerEvent(PointerEventType.Scroll) { event ->
        val wheel = event.changes.first()
        val turned = wheel.scrollDelta.y
        val possible = if (turned > 0) row.canScrollForward else row.canScrollBackward
        if (turned != 0f && possible && !wheel.isConsumed) {
            row.dispatchRawDelta(turned.sign * WHEEL_STEP.toPx())
            wheel.consume()
        }
    }

    @Composable
    override fun SaveFolder() {
        val model = hiltViewModel<SettingsViewModel>()
        val settings by model.settings.collectAsStateWithLifecycle()
        val platform = LocalUiPlatform.current
        val change = rememberFolderChooser(model::setDownloadTree)
        val chosen = settings.customTreeUri?.let(::fileAt)
        val folder = chosen ?: File(model.folders.defaultName)
        // Looked at again when the user comes back, perhaps from plugging the drive in.
        val gone by produceState(false, chosen, LocalWindowInfo.current.isWindowFocused) {
            value = chosen != null && withContext(Dispatchers.IO) { !chosen.isDirectory }
        }
        Card(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        ) {
            BoxWithConstraints(Modifier.padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp)) {
                val buttons = @Composable {
                    TextButton(onClick = { open(folder, chosen == null, platform) }) { Text(stringResource(R.string.open_folder)) }
                    TextButton(onClick = { change(settings.customTreeUri) }) { Text(stringResource(R.string.change)) }
                }
                val wide = maxWidth >= 560.dp
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        IconTile(Icons.Outlined.Folder)
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.pref_location), style = MaterialTheme.typography.titleSmall)
                            Text(
                                if (gone) stringResource(R.string.save_folder_gone, folder.path) else folder.path,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (gone) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (wide) Row { buttons() }
                    }
                    if (!wide) Row(Modifier.fillMaxWidth(), Arrangement.End) { buttons() }
                }
            }
        }
    }

    // Explorer can take a second to open.
    private val background = CoroutineScope(Dispatchers.IO)

    private fun open(folder: File, create: Boolean, platform: UiPlatform) {
        background.launch {
            if (create) folder.mkdirs()
            if (!Shell.open(folder)) platform.toast(R.string.storage_folder_gone)
        }
    }

    private val WHEEL_STEP = 80.dp
}
