package com.alo.downloader.ui.picker

import com.alo.downloader.ui.common.WithScrollbar
import com.alo.downloader.ui.common.LocalScreenParts
import com.alo.downloader.ui.common.IconAction
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.outlined.Close
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Gif
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.alo.downloader.R
import com.alo.downloader.core.link.LinkExtractor
import com.alo.downloader.core.picker.MediaItem
import com.alo.downloader.core.picker.MediaItemDetails
import com.alo.downloader.core.picker.MediaKind
import com.alo.downloader.core.picker.PickerRules
import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.picker.MediaPickerFlow
import com.alo.downloader.ui.common.failureHintText
import com.alo.downloader.ui.common.failureReasonText

/**
 * Shows the "looking at the link" dialog and the media picker for a [MediaPickerFlow]. Shows
 * nothing while the flow is idle.
 */
@Composable
fun MediaPickerHost(flow: MediaPickerFlow) {
    val state by flow.state.collectAsStateWithLifecycle()
    when (val s = state) {
        MediaPickerFlow.State.Idle -> Unit
        is MediaPickerFlow.State.Analysing -> AnalysingDialog(
            s.url,
            scanningPage = s.scanningPage,
            openingProfile = s.openingProfile,
            onDownloadAll = flow::downloadAll.takeIf { s.canDownloadAll },
            onCancel = flow::skip,
        )
        is MediaPickerFlow.State.Picking -> PickerSheet(s, flow)
        is MediaPickerFlow.State.Refused -> RefusedDialog(s, flow::skip)
    }
}

@Composable
private fun RefusedDialog(state: MediaPickerFlow.State.Refused, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(failureReasonText(state.reason))) },
        text = {
            Column {
                // "Update the engines" would not help here: no engine was asked.
                failureHintText(state.reason)?.takeIf { state.reason != FailureReason.NO_MEDIA }?.let {
                    Text(stringResource(it), style = MaterialTheme.typography.bodyMedium)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    state.url,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.ok)) } },
    )
}

@Composable
private fun AnalysingDialog(
    url: String,
    scanningPage: Boolean,
    openingProfile: Boolean,
    onDownloadAll: (() -> Unit)?,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCancel,
        // A stray tap beside the dialog must not throw the link away.
        properties = DialogProperties(dismissOnClickOutside = false),
        title = {
            Text(
                stringResource(
                    when {
                        openingProfile -> R.string.picker_opening_profile
                        scanningPage -> R.string.picker_scanning_page
                        else -> R.string.picker_checking
                    },
                ),
            )
        },
        text = {
            Column {
                if (scanningPage || openingProfile) {
                    Text(
                        stringResource(if (openingProfile) R.string.picker_opening_profile_hint else R.string.picker_scanning_page_hint),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(8.dp))
                }
                Text(
                    url,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(16.dp))
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            onDownloadAll?.let { TextButton(onClick = it) { Text(stringResource(R.string.picker_download_all)) } }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun PickerSheet(state: MediaPickerFlow.State.Picking, flow: MediaPickerFlow) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val all = state.listing.items
    ModalBottomSheet(onDismissRequest = flow::skip, sheetState = sheetState) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.picker_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                if (LocalScreenParts.current.inWindow) IconAction(Icons.Outlined.Close, stringResource(R.string.close), flow::skip)
            }
            Text(
                state.listing.title ?: LinkExtractor.hostOf(state.url) ?: state.url,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (state.fromBrowser) {
                Spacer(Modifier.height(6.dp))
                Text(
                    stringResource(R.string.picker_browser_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
            state.folderName?.let { folder ->
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = folder,
                    onValueChange = flow::setFolderName,
                    label = { Text(stringResource(R.string.picker_folder_label)) },
                    supportingText = { Text(stringResource(R.string.picker_folder_hint)) },
                    leadingIcon = { Icon(Icons.Outlined.Folder, null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (state.scanFoundNothing) {
                Spacer(Modifier.height(6.dp))
                Text(
                    stringResource(R.string.picker_scan_nothing),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (state.canScan) {
                TextButton(onClick = flow::scanInBrowser) { Text(stringResource(R.string.picker_scan_more)) }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.picker_selected_count, state.selected.size, all.size),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { flow.selectAll(true) }) { Text(stringResource(R.string.select_all)) }
                TextButton(onClick = { flow.selectAll(false) }) { Text(stringResource(R.string.select_none)) }
            }
            if (state.kinds.size > 1) {
                val chips = rememberLazyListState()
                LazyRow(LocalScreenParts.current.wheelMoves(chips), chips, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(state.kinds) { kind ->
                        FilterChip(
                            selected = state.allOf(kind),
                            onClick = { flow.toggleKind(kind) },
                            label = { Text(pluralStringResource(kindPlural(kind), all.count { it.kind == kind }, all.count { it.kind == kind })) },
                            leadingIcon = { Icon(kindIcon(kind), null, Modifier.size(18.dp)) },
                        )
                    }
                }
            }
        }
        val grid = rememberLazyGridState()
        WithScrollbar(grid, Modifier.weight(1f, fill = false)) { LazyVerticalGrid(
            state = grid,
            columns = GridCells.Adaptive(minSize = if (LocalScreenParts.current.inWindow) 124.dp else 104.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(all, key = { it.index }) { item ->
                ItemTile(item, selected = item.index in state.selected, onClick = { flow.toggle(item.index) })
            }
            state.feed?.let { feed -> item(span = { GridItemSpan(maxLineSpan) }) { FeedFooter(feed, flow) } }
        } }
        if (state.feed != null) {
            Text(
                stringResource(R.string.picker_profile_pace),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp).padding(top = 8.dp),
            )
        }
        Button(
            onClick = flow::confirm,
            enabled = state.selected.isNotEmpty(),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .navigationBarsPadding(),
        ) {
            Icon(Icons.Outlined.Download, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(pluralStringResource(R.plurals.picker_download_count, state.selected.size, state.selected.size))
        }
    }
}

/** Below the tiles of a profile: how far it is listed, and the buttons to go on or stop. */
@Composable
private fun FeedFooter(feed: MediaPickerFlow.Feed, flow: MediaPickerFlow) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            stringResource(if (feed.loading) R.string.picker_profile_loading else R.string.picker_profile_posts, feed.posts),
            style = MaterialTheme.typography.labelLarge,
        )
        if (feed.loading) {
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(Modifier.fillMaxWidth())
            TextButton(onClick = flow::stopLoading) { Text(stringResource(R.string.picker_profile_stop)) }
            return@Column
        }
        feed.reason?.let { reason ->
            Text(
                stringResource(R.string.picker_profile_stopped, stringResource(failureReasonText(reason))),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (feed.more && !feed.refused) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (feed.limit > 0) {
                    TextButton(onClick = { flow.loadMore(all = false) }) { Text(stringResource(R.string.picker_profile_more, feed.limit)) }
                }
                TextButton(onClick = { flow.loadMore(all = true) }) { Text(stringResource(R.string.picker_profile_all)) }
            }
        }
    }
}

@Composable
private fun ItemTile(item: MediaItem, selected: Boolean, onClick: () -> Unit) {
    val shape = MaterialTheme.shapes.medium
    Column(
        Modifier
            .clip(shape)
            .clickable(onClick = onClick)
            .then(if (selected) Modifier.border(BorderStroke(2.dp, MaterialTheme.colorScheme.primary), shape) else Modifier),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) {
            Icon(kindIcon(item.kind), null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            item.thumbnailUrl?.let { thumb ->
                AsyncImage(
                    model = thumb,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().alpha(if (selected) 1f else 0.55f),
                )
            }
            Checkbox(
                checked = selected,
                onCheckedChange = { onClick() },
                modifier = Modifier.align(Alignment.TopStart),
            )
            Surface(
                color = Color.Black.copy(alpha = 0.6f),
                contentColor = Color.White,
                shape = MaterialTheme.shapes.extraSmall,
                modifier = Modifier.align(Alignment.BottomStart).padding(6.dp),
            ) {
                Row(Modifier.padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(kindIcon(item.kind), null, Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(kindLabel(item.kind)), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        val details = MediaItemDetails.text(item)
        val noise = PickerRules.isLikelyNoise(item)
        Text(
            when {
                noise && details.isNotEmpty() -> stringResource(R.string.picker_small_item, details)
                noise -> stringResource(R.string.picker_small)
                details.isNotEmpty() -> details
                else -> item.title ?: "#${item.index}"
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
        )
    }
}

private fun kindIcon(kind: MediaKind): ImageVector = when (kind) {
    MediaKind.VIDEO -> Icons.Outlined.Movie
    MediaKind.GIF -> Icons.Outlined.Gif
    MediaKind.IMAGE -> Icons.Outlined.Image
    MediaKind.AUDIO -> Icons.Outlined.AudioFile
    MediaKind.OTHER -> Icons.Outlined.InsertDriveFile
}

private fun kindLabel(kind: MediaKind): Int = when (kind) {
    MediaKind.VIDEO -> R.string.picker_kind_video
    MediaKind.GIF -> R.string.picker_kind_gif
    MediaKind.IMAGE -> R.string.picker_kind_image
    MediaKind.AUDIO -> R.string.picker_kind_audio
    MediaKind.OTHER -> R.string.picker_kind_other
}

private fun kindPlural(kind: MediaKind): Int = when (kind) {
    MediaKind.VIDEO -> R.plurals.picker_videos
    MediaKind.GIF -> R.plurals.picker_gifs
    MediaKind.IMAGE -> R.plurals.picker_images
    MediaKind.AUDIO -> R.plurals.picker_audio
    MediaKind.OTHER -> R.plurals.picker_other
}
