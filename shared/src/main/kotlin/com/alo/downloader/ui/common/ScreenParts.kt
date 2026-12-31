package com.alo.downloader.ui.common

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.add
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp

/** What the screens get in a window with a mouse and a keyboard. This class itself is the phone: nothing. */
open class ScreenParts {
    /** Sheets need a button to close them, and folders are chosen all the time. */
    open val inWindow: Boolean get() = false

    /** Room beside small lists for the scrollbar, which would cover their right end. */
    open val scrollbarWidth: Dp get() = 0.dp

    @Composable
    open fun Tooltip(text: String, content: @Composable () -> Unit) = content()

    /** [state] is a ScrollState, LazyListState or LazyGridState. */
    @Composable
    open fun BoxScope.Scrollbar(state: ScrollableState) = Unit

    /** The folder downloads go to, with buttons to change and to open it. */
    @Composable
    open fun SaveFolder() = Unit

    /** [action] runs on Ctrl+V while no text field has the focus. */
    @Composable
    open fun OnPaste(action: () -> Unit) = Unit

    /** Gets where the mouse is on the element. */
    open fun onRightClick(action: (DpOffset) -> Unit): Modifier = Modifier

    /** Enter in a text field; Shift+Enter stays a new line. */
    open fun onEnter(action: () -> Unit): Modifier = Modifier

    /** Tab in a text field of several lines goes on to the next field. */
    open fun tabLeaves(): Modifier = Modifier

    /** Lets an ordinary mouse wheel move a row of chips. */
    open fun wheelMoves(row: ScrollableState): Modifier = Modifier
}

val LocalScreenParts = staticCompositionLocalOf { ScreenParts() }

/** Empty space left and right of the content, so that it does not get too wide to read. */
val LocalSideMargin = compositionLocalOf { 0.dp }

@Composable
fun topBarInsets(): WindowInsets = TopAppBarDefaults.windowInsets.add(WindowInsets(left = LocalSideMargin.current, right = LocalSideMargin.current))

/** [content] scrolls with [state]. */
@Composable
fun WithScrollbar(state: ScrollableState, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val parts = LocalScreenParts.current
    Box(modifier, propagateMinConstraints = true) {
        content()
        with(parts) { Scrollbar(state) }
    }
}

@Composable
fun IconAction(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    LocalScreenParts.current.Tooltip(label) {
        IconButton(onClick = onClick, modifier = modifier, enabled = enabled) { Icon(icon, label) }
    }
}
