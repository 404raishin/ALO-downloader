package com.alo.downloader.platform

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import com.alo.downloader.download.OutputStorage
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** The folder downloads are saved in: ALO's usual one, or one picked by the user. */
@Singleton
class SaveFolders @Inject constructor(@ApplicationContext private val context: Context) {
    val defaultName = "Download/${OutputStorage.ROOT}"

    /** What to call a picked folder; null when it cannot be read any more. */
    fun name(uri: String): String? =
        runCatching { DocumentFile.fromTreeUri(context, uri.toUri())?.name }.getOrNull()

    /** Keeps the right to write to [picked] after a restart and gives back the one to [previous]. */
    fun switch(previous: String?, picked: String?) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        if (picked != null) runCatching { context.contentResolver.takePersistableUriPermission(picked.toUri(), flags) }
        if (previous != null && previous != picked) {
            runCatching { context.contentResolver.releasePersistableUriPermission(previous.toUri(), flags) }
        }
    }
}
