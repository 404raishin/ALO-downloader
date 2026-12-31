package com.alo.downloader.ui.viewer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.alo.downloader.R
import com.alo.downloader.data.db.DownloadedFileEntity
import com.alo.downloader.data.db.FileDao
import com.alo.downloader.platform.LocalUiPlatform
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ViewerViewModel @Inject constructor(private val fileDao: FileDao) : ViewModel() {
    private val _files = MutableStateFlow<List<DownloadedFileEntity>>(emptyList())
    val files: StateFlow<List<DownloadedFileEntity>> = _files.asStateFlow()
    private val _start = MutableStateFlow(0)
    val start: StateFlow<Int> = _start.asStateFlow()

    fun load(fileId: Long) = viewModelScope.launch {
        val file = fileDao.get(fileId) ?: return@launch
        val siblings = fileDao.forTask(file.taskId).sortedBy { it.id }
        // Before the files: the pager reads its first page as soon as they arrive.
        _start.value = siblings.indexOfFirst { it.id == fileId }.coerceAtLeast(0)
        _files.value = siblings
    }
}

/** Full-screen viewer for downloaded photos, videos and audio, swiping through one download. */
@Composable
fun ViewerScreen(fileId: Long, onBack: () -> Unit, viewModel: ViewerViewModel = hiltViewModel()) {
    val files by viewModel.files.collectAsStateWithLifecycle()
    val start by viewModel.start.collectAsStateWithLifecycle()
    LaunchedEffect(fileId) { viewModel.load(fileId) }
    if (files.isEmpty()) return

    val pager = rememberPagerState(initialPage = start) { files.size }
    val platform = LocalUiPlatform.current
    val current = files.getOrNull(pager.currentPage)

    ViewerFrame(pager, onBack) { topBar ->
        Scaffold(
            containerColor = Color.Black,
            topBar = {
                if (topBar) TopAppBar(
                    title = {
                        Text(
                            current?.displayName.orEmpty() + if (files.size > 1) "  ${pager.currentPage + 1}/${files.size}" else "",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back)) }
                    },
                    actions = {
                        current?.let { f ->
                            IconButton(onClick = { platform.shareFile(f) }) { Icon(Icons.Outlined.Share, stringResource(R.string.share)) }
                            IconButton(onClick = { platform.openFile(f) }) { Icon(Icons.AutoMirrored.Outlined.OpenInNew, stringResource(R.string.open_with)) }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Black.copy(alpha = 0.6f),
                        titleContentColor = Color.White,
                        navigationIconContentColor = Color.White,
                        actionIconContentColor = Color.White,
                    ),
                )
            },
        ) { padding ->
            HorizontalPager(state = pager, modifier = Modifier.fillMaxSize().padding(padding)) { page ->
                val file = files[page]
                Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                    when {
                        file.mimeType.startsWith("image/") -> ZoomableImage(file.uri, active = pager.currentPage == page)
                        file.mimeType.startsWith("video/") || file.mimeType.startsWith("audio/") ->
                            MediaPlayer(file, playing = pager.currentPage == page, Modifier.fillMaxSize())
                        else -> Text(file.displayName, color = Color.White)
                    }
                }
            }
        }
    }
}
