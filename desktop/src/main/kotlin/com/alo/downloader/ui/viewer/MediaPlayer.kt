package com.alo.downloader.ui.viewer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.alo.downloader.R
import com.alo.downloader.data.db.DownloadedFileEntity
import com.alo.downloader.platform.LocalUiPlatform

/** Hands a downloaded video or song to the player the user has for it. */
@Composable
fun MediaPlayer(file: DownloadedFileEntity, playing: Boolean, modifier: Modifier = Modifier) {
    val platform = LocalUiPlatform.current
    Column(modifier, Arrangement.spacedBy(24.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        val audio = file.mimeType.startsWith("audio/")
        Icon(if (audio) Icons.Outlined.MusicNote else Icons.Outlined.Movie, null, Modifier.size(96.dp), tint = Color.White)
        Button(onClick = { platform.openFile(file) }) {
            Icon(Icons.Filled.PlayCircle, null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.play_in_player))
        }
    }
}
