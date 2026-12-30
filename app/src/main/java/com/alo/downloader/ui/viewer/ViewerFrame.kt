package com.alo.downloader.ui.viewer

import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable

/** The Windows version puts its keyboard and mouse controls here. */
@Composable
@Suppress("UNUSED_PARAMETER")
fun ViewerFrame(pager: PagerState, onBack: () -> Unit, content: @Composable (topBar: Boolean) -> Unit) = content(true)
