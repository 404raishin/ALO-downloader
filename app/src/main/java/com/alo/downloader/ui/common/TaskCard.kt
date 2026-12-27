package com.alo.downloader.ui.common

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import com.alo.downloader.BuildConfig
import com.alo.downloader.core.model.ErrorLog
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.automirrored.outlined.Login
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.alo.downloader.data.db.DownloadedFileEntity
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.video.videoFramePercent
import com.alo.downloader.R
import com.alo.downloader.core.engine.EngineStage
import com.alo.downloader.core.login.SiteAddress
import com.alo.downloader.core.model.DownloadOptionsCodec
import com.alo.downloader.core.model.DownloadStatus
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.model.Platform
import com.alo.downloader.core.picker.PageMedia
import androidx.compose.material.icons.outlined.ImageSearch
import com.alo.downloader.data.db.TaskWithFiles
import com.alo.downloader.download.DownloadNotifier
import com.alo.downloader.download.LiveStatus
import java.text.DateFormat
import java.util.Date

data class TaskActions(
    val onPause: (String) -> Unit = {},
    val onResume: (String) -> Unit = {},
    val onCancel: (String) -> Unit = {},
    val onRetry: (String) -> Unit = {},
    val onDelete: (String) -> Unit = {},
    val onLogin: (Platform) -> Unit = {},
    /** Opens the login browser on a page, for sites without a built-in login. */
    val onSiteLogin: (String) -> Unit = {},
    val onCopyLink: (String) -> Unit = {},
    val onOpenLink: (String) -> Unit = {},
    /** Null on screens whose cards have nothing to open. */
    val onOpen: ((TaskWithFiles) -> Unit)? = null,
    /**
     * Looks through the page of a failed website download in the background browser (the last
     * fallback). Null where that is not offered (page scan switched off, or the screen has no picker).
     */
    val onFindInPage: ((TaskWithFiles) -> Unit)? = null,
    /** Takes the next part of a profile that was cut at the limit. */
    val onContinueProfile: ((String) -> Unit)? = null,
)

@Composable
fun TaskCard(item: TaskWithFiles, actions: TaskActions, modifier: Modifier = Modifier, live: LiveStatus.Entry? = null) {
    val task = item.task
    val platform = Platform.fromId(task.platform)
    var menu by remember { mutableStateOf(false) }

    val open = actions.onOpen?.takeIf { item.files.isNotEmpty() }
    Card(
        modifier = modifier
            .fillMaxWidth()
            .then(if (open != null) Modifier.clip(MaterialTheme.shapes.large).clickable { open(item) } else Modifier)
            .animateContentSize(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Thumbnail(taskThumbnail(item), platform)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = task.title ?: task.url,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    val engine = EngineType.fromId(task.engine)?.displayName
                    Text(
                        text = listOfNotNull(platform.label(LocalContext.current), engine, stringResource(statusText(task.status))).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                Box {
                    IconButton(onClick = { menu = true }) {
                        Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.more))
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_copy_link)) },
                            leadingIcon = { Icon(Icons.Outlined.ContentCopy, null) },
                            onClick = { menu = false; actions.onCopyLink(task.url) },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_open_link)) },
                            leadingIcon = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, null) },
                            onClick = { menu = false; actions.onOpenLink(task.url) },
                        )
                        if (task.status.canRetry || task.status == DownloadStatus.COMPLETED) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_download_again)) },
                                leadingIcon = { Icon(Icons.Outlined.Refresh, null) },
                                onClick = { menu = false; actions.onRetry(task.id) },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_delete)) },
                            leadingIcon = { Icon(Icons.Outlined.Delete, null) },
                            onClick = { menu = false; actions.onDelete(task.id) },
                        )
                    }
                }
            }

            when (task.status) {
                DownloadStatus.PREPARING, DownloadStatus.RUNNING -> {
                    Spacer(Modifier.height(12.dp))
                    if (task.progress < 0) {
                        LinearProgressIndicator(Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)))
                    } else {
                        LinearProgressIndicator(
                            progress = { (task.progress / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    val details = buildList {
                        if (task.progress >= 0) add("${task.progress.toInt()}%")
                        task.speed?.let(::add)
                        task.etaSeconds?.let { add(DownloadNotifier.formatEta(it)) }
                        if (task.filesDone > 0) add(stringResourcePlural(task.filesDone))
                    }
                    if (details.isNotEmpty()) {
                        Text(details.joinToString(" · "), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    live?.let { LiveLine(it) }
                }
                DownloadStatus.FAILED -> {
                    task.errorReason?.let { reason ->
                        Spacer(Modifier.height(10.dp))
                        ErrorPanel(reason, task.errorMessage, task.attempts, platform, actions.onLogin, actions.onSiteLogin, url = task.url, log = task.errorLog)
                        val findInPage = actions.onFindInPage
                        if (findInPage != null && PageMedia.offerAfterFailure(platform, reason)) {
                            Spacer(Modifier.height(8.dp))
                            FilledTonalButton(onClick = { findInPage(item) }) {
                                Icon(Icons.Outlined.ImageSearch, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.action_find_in_page))
                            }
                        }
                    }
                }
                // Paused by ALO, not by the user: the reason is only kept on such tasks.
                DownloadStatus.PAUSED -> if (task.errorReason != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        stringResource(R.string.paused_by_site, platform.label(LocalContext.current)),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                DownloadStatus.SCHEDULED -> task.scheduledAt?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        stringResource(R.string.scheduled_for, DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it))),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                DownloadStatus.COMPLETED -> {
                    if (task.alreadyDownloaded) {
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                stringResource(R.string.status_already_downloaded),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.weight(1f),
                            )
                            // Downloads it anyway, without asking the archive (see DownloadManager.retry).
                            TextButton(onClick = { actions.onRetry(task.id) }) {
                                Text(stringResource(R.string.action_download_again))
                            }
                        }
                    } else if (item.files.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            item.files.first().location,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    val options = remember(task.optionsJson) { DownloadOptionsCodec.decode(task.optionsJson) }
                    val goOn = actions.onContinueProfile
                    if (goOn != null && options.profileNext > 0) {
                        Spacer(Modifier.height(8.dp))
                        FilledTonalButton(onClick = { goOn(task.id) }) {
                            Text(stringResource(R.string.action_continue_profile, options.profileLimit))
                        }
                    }
                }
                else -> Unit
            }

            ControlRow(task.status, task.id, actions)
        }
    }
}

/** Shows what the engine is doing while there is no percentage to show, e.g. YouTube's JS challenge. */
@Composable
private fun LiveLine(live: LiveStatus.Entry) {
    live.stage?.let { stage ->
        Text(
            stringResource(stageText(stage)),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        if (stage == EngineStage.SOLVING_CHALLENGES) {
            Text(
                stringResource(R.string.stage_solving_challenges_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    live.line?.let {
        Text(
            EngineText.localize(LocalContext.current, it),
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun stageText(stage: EngineStage) = when (stage) {
    EngineStage.EXTRACTING -> R.string.stage_extracting
    EngineStage.SOLVING_CHALLENGES -> R.string.stage_solving_challenges
    EngineStage.DOWNLOADING -> R.string.stage_downloading
    EngineStage.MERGING -> R.string.stage_merging
    EngineStage.POST_PROCESSING -> R.string.stage_post_processing
}

@Composable
private fun stringResourcePlural(count: Int): String {
    val res = androidx.compose.ui.platform.LocalContext.current.resources
    return res.getQuantityString(R.plurals.files_done, count, count)
}

@Composable
private fun ControlRow(status: DownloadStatus, id: String, actions: TaskActions) {
    if (status == DownloadStatus.COMPLETED) return
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        if (status.canPause) {
            TextButton(onClick = { actions.onPause(id) }) {
                Icon(Icons.Outlined.Pause, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.action_pause))
            }
        }
        if (status.canResume) {
            TextButton(onClick = { actions.onResume(id) }) {
                Icon(Icons.Outlined.PlayArrow, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.action_resume))
            }
        }
        if (status.canRetry) {
            TextButton(onClick = { actions.onRetry(id) }) {
                Icon(Icons.Outlined.Refresh, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.action_retry))
            }
        }
        if (!status.isFinished) {
            TextButton(onClick = { actions.onCancel(id) }) {
                Icon(Icons.Outlined.Close, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.action_cancel))
            }
        }
    }
}

@Composable
fun ErrorPanel(
    reason: com.alo.downloader.core.model.FailureReason,
    message: String?,
    attempts: String?,
    platform: Platform,
    onLogin: (Platform) -> Unit,
    onSiteLogin: (String) -> Unit,
    url: String = "",
    log: String? = null,
) {
    val context = LocalContext.current
    var expanded by rememberSaveable { mutableStateOf(false) }
    val fullText = log?.takeIf { it.isNotBlank() } ?: message.orEmpty()
    Column(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.errorContainer)
            .animateContentSize()
            .padding(14.dp),
    ) {
        Text(
            stringResource(failureReasonText(reason)),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onErrorContainer,
        )
        failureHintText(reason)?.let {
            Spacer(Modifier.height(2.dp))
            Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
        }
        if (expanded && fullText.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            SelectionContainer {
                Text(
                    fullText,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.9f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                )
            }
        } else if (!message.isNullOrBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                EngineText.localize(context, message),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.8f),
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable { expanded = true },
            )
        }
        if (!attempts.isNullOrBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(attempts, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.8f))
        }
        if (fullText.isNotBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { expanded = !expanded }) {
                    Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(if (expanded) R.string.error_hide_details else R.string.error_show_details))
                }
                TextButton(
                    onClick = {
                        val report = ErrorLog.report(url, reason, attempts, message, log, BuildConfig.VERSION_NAME)
                        context.getSystemService(ClipboardManager::class.java)
                            ?.setPrimaryClip(ClipData.newPlainText("ALO error", report))
                        Toast.makeText(context, R.string.error_copied, Toast.LENGTH_SHORT).show()
                    },
                ) {
                    Icon(Icons.Outlined.ContentCopy, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.error_copy))
                }
            }
        }
        // Sites like Instagram rate-limit anonymous visitors far sooner than logged-in ones.
        val loginHelps = reason.needsLogin && (platform.supportsWebLogin || platform == Platform.TELEGRAM) ||
            reason == com.alo.downloader.core.model.FailureReason.RATE_LIMITED && platform.supportsWebLogin
        val siteUrl = if (reason.needsLogin) siteLoginUrl(platform, url) else null
        if (loginHelps || siteUrl != null) {
            Spacer(Modifier.height(10.dp))
            FilledTonalButton(onClick = { if (siteUrl != null) onSiteLogin(siteUrl) else onLogin(platform) }) {
                Icon(Icons.AutoMirrored.Outlined.Login, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                val site = siteUrl?.let(SiteAddress::hostOf)?.removePrefix("www.") ?: platform.label(context)
                Text(stringResource(R.string.action_login_platform, site))
            }
        }
    }
}

/**
 * Page to open in the login browser for a site without a built-in login: the download's own
 * link. Null when [platform] has its own login, or [url] is not a web address.
 */
internal fun siteLoginUrl(platform: Platform, url: String): String? =
    if (platform.supportsWebLogin || platform == Platform.TELEGRAM) null else SiteAddress.normalize(url)

/**
 * What a task card shows as its picture: a downloaded photo first, then a frame from a
 * downloaded video, then the thumbnail address the site gave before the download (which
 * is often missing, or expires, or needs the site's cookies).
 */
internal fun thumbnailSource(files: List<DownloadedFileEntity>, remoteUrl: String?): String? =
    files.firstOrNull { it.mimeType.startsWith("image/") }?.uri
        ?: files.firstOrNull { it.mimeType.startsWith("video/") }?.uri
        ?: remoteUrl

@Composable
private fun taskThumbnail(item: TaskWithFiles): Any? {
    val context = LocalPlatformContext.current
    val source = thumbnailSource(item.files, item.task.thumbnailUrl) ?: return null
    return remember(source) {
        // For a video, take a frame a little way in: the very first frame is often black.
        ImageRequest.Builder(context).data(source).videoFramePercent(0.1).build()
    }
}

@Composable
fun Thumbnail(url: Any?, platform: Platform, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(width = 96.dp, height = 60.dp)
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        PlatformBadge(platform, size = 30.dp)
        if (url != null) {
            AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}
