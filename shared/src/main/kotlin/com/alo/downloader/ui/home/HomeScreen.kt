package com.alo.downloader.ui.home

import com.alo.downloader.ui.common.topBarInsets
import com.alo.downloader.ui.common.WithScrollbar
import com.alo.downloader.ui.common.LocalSideMargin
import com.alo.downloader.ui.common.LocalScreenParts
import com.alo.downloader.ui.common.IconAction
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.TextButton
import com.alo.downloader.ui.configure.ConfigureSheet
import com.alo.downloader.ui.picker.MediaPickerHost
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.alo.downloader.R
import com.alo.downloader.platform.LocalUiPlatform
import com.alo.downloader.core.link.LinkExtractor
import com.alo.downloader.core.model.DownloadStatus
import com.alo.downloader.core.model.Platform
import com.alo.downloader.ui.common.AppUpdateCard
import com.alo.downloader.ui.common.AppUpdateViewModel
import com.alo.downloader.ui.common.EmptyState
import com.alo.downloader.ui.common.SectionHeader
import com.alo.downloader.ui.common.TaskActions
import com.alo.downloader.ui.common.TaskCard

@Composable
fun HomeScreen(
    onLogin: (Platform) -> Unit,
    onSiteLogin: (String) -> Unit,
    viewModel: HomeViewModel = hiltViewModel(),
    updates: AppUpdateViewModel = hiltViewModel(),
) {
    val platform = LocalUiPlatform.current
    val queue by viewModel.queue.collectAsStateWithLifecycle()
    val live by viewModel.live.collectAsStateWithLifecycle()
    val input by viewModel.input.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val audioOverride by viewModel.audioOnly.collectAsStateWithLifecycle()
    val audioOnly = audioOverride ?: settings.audioOnly
    val showUpdate by updates.onHome.collectAsStateWithLifecycle()
    val clipboardLink by viewModel.clipboardLink.collectAsStateWithLifecycle()
    val parts = LocalScreenParts.current
    val list = rememberLazyListState()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    var configureText by rememberSaveable { mutableStateOf<String?>(null) }

    // Clipboard access is only allowed while the window has focus (Android 10+).
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(focused) {
        if (focused) viewModel.checkClipboard { platform.clipboardText(ownToo = false) }
    }

    val toastQueued: (Int) -> Unit = { count ->
        platform.toast(if (count == 0) platform.get(R.string.no_link_found) else platform.plural(R.plurals.queued_count, count, count))
    }
    val configure: (String) -> Unit = { text ->
        if (LinkExtractor.extractFirst(text) != null) configureText = text else toastQueued(0)
    }
    val download: () -> Unit = {
        if (settings.configureBeforeDownload) viewModel.downloadOrConfigure(toastQueued) { configure(input) }
        else viewModel.downloadInput(toastQueued)
    }

    if (configureText == null) parts.OnPaste { platform.clipboardText()?.let(viewModel::setInput) }

    val actions = TaskActions(
        onPause = { viewModel.pause(it) },
        onResume = { viewModel.resume(it) },
        onCancel = { viewModel.cancel(it) },
        onRetry = { viewModel.retry(it) },
        onDelete = { viewModel.delete(it) },
        onLogin = onLogin,
        onSiteLogin = onSiteLogin,
        onCopyLink = { platform.copy(it) },
        onOpenLink = { platform.openLink(it) },
        onFindInPage = if (settings.usePageScan) {
            { item ->
                viewModel.findInPage(item.task.id) { platform.toast(R.string.find_in_page_nothing) }
            }
        } else {
            null
        },
    )

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                windowInsets = topBarInsets(),
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        WithScrollbar(list, Modifier.fillMaxSize().padding(padding)) { LazyColumn(
            state = list,
            contentPadding = PaddingValues(horizontal = LocalSideMargin.current),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                InputCard(
                    text = input,
                    onTextChange = viewModel::setInput,
                    audioOnly = audioOnly,
                    onToggleAudio = viewModel::toggleAudioOnly,
                    onPaste = { platform.clipboardText()?.let(viewModel::setInput) },
                    onDownload = download,
                    onConfigure = { configure(input) },
                )
            }
            if (parts.inWindow) item { parts.SaveFolder() }
            if (showUpdate) item { AppUpdateCard(dismissable = true, viewModel = updates) }
            clipboardLink?.let { link ->
                item {
                    ClipboardCard(
                        link = link,
                        onDownload = { viewModel.downloadClipboard(toastQueued) },
                        onConfigure = { viewModel.dismissClipboard(); configureText = link },
                        onDismiss = viewModel::dismissClipboard,
                    )
                }
            }
            item {
                Row {
                    SectionHeader(stringResource(R.string.section_queue), Modifier.weight(1f))
                    if (queue.count { it.task.status == DownloadStatus.PAUSED } >= 2) {
                        TextButton(onClick = { viewModel.resumeAll() }, modifier = Modifier.padding(top = 6.dp, end = 16.dp)) {
                            Text(stringResource(R.string.action_resume_all))
                        }
                    }
                }
            }
            if (queue.isEmpty()) {
                item {
                    EmptyState(
                        icon = Icons.Outlined.Inbox,
                        title = stringResource(R.string.queue_empty_title),
                        body = stringResource(R.string.queue_empty_body),
                    )
                }
            } else {
                items(queue, key = { it.task.id }) { item ->
                    TaskCard(item, actions, Modifier.padding(horizontal = 16.dp), live = live[item.task.id])
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        } }
    }

    configureText?.let { text ->
        ConfigureSheet(
            text = text,
            onDismiss = { configureText = null },
            audioOnly = audioOverride,
            onQueued = { viewModel.onSheetQueued(text) },
        )
    }
    MediaPickerHost(viewModel.picker)
}

@Composable
private fun ClipboardCard(link: String, onDownload: () -> Unit, onConfigure: () -> Unit, onDismiss: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(start = 20.dp, end = 8.dp, top = 16.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.ContentPaste, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
                Spacer(Modifier.width(10.dp))
                Text(
                    stringResource(R.string.clipboard_link_found),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.weight(1f),
                )
                IconAction(Icons.Rounded.Close, stringResource(R.string.dismiss), onDismiss)
            }
            Text(
                link,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = 12.dp),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onConfigure) { Text(stringResource(R.string.configure_download)) }
                TextButton(onClick = onDownload) { Text(stringResource(R.string.download)) }
            }
        }
    }
}

@Composable
private fun InputCard(
    text: String,
    onTextChange: (String) -> Unit,
    audioOnly: Boolean,
    onToggleAudio: () -> Unit,
    onPaste: () -> Unit,
    onDownload: () -> Unit,
    onConfigure: () -> Unit,
) {
    val parts = LocalScreenParts.current
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(20.dp)) {
            OutlinedTextField(
                value = text,
                onValueChange = onTextChange,
                modifier = Modifier.fillMaxWidth().then(parts.onEnter { if (text.isNotBlank()) onDownload() }).then(parts.tabLeaves()),
                placeholder = { Text(stringResource(R.string.input_hint)) },
                leadingIcon = { Icon(Icons.Outlined.Link, null) },
                trailingIcon = {
                    if (text.isEmpty()) {
                        IconAction(Icons.Outlined.ContentPaste, stringResource(R.string.paste), onPaste)
                    } else {
                        IconAction(Icons.Rounded.Close, stringResource(R.string.clear), { onTextChange("") })
                    }
                },
                shape = MaterialTheme.shapes.medium,
                maxLines = 4,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { onDownload() }),
            )
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilterChip(
                    selected = audioOnly,
                    onClick = onToggleAudio,
                    label = { Text(stringResource(R.string.audio_only)) },
                    leadingIcon = { Icon(Icons.Outlined.MusicNote, null, Modifier.size(18.dp)) },
                )
                Spacer(Modifier.weight(1f))
                parts.Tooltip(stringResource(R.string.configure_download)) {
                    FilledTonalIconButton(onClick = onConfigure, enabled = text.isNotBlank()) {
                        Icon(Icons.Outlined.Tune, stringResource(R.string.configure_download))
                    }
                }
                Spacer(Modifier.width(8.dp))
                Button(onClick = onDownload, enabled = text.isNotBlank()) {
                    Icon(Icons.Outlined.Download, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.download))
                }
            }
        }
    }
}
