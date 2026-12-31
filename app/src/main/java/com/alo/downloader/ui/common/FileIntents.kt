package com.alo.downloader.ui.common

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.core.net.toFile

/**
 * [uri] as another app may receive it. On Android 7-9 downloads are stored as file:// addresses,
 * and handing one of those to another app throws FileUriExposedException.
 */
fun shareableUri(context: Context, uri: Uri): Uri =
    if (uri.scheme == "file") FileProvider.getUriForFile(context, "${context.packageName}.files", uri.toFile()) else uri

fun viewFileIntent(context: Context, uri: Uri, mimeType: String): Intent =
    Intent(Intent.ACTION_VIEW)
        .setDataAndType(shareableUri(context, uri), mimeType)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
