package com.alo.downloader.platform

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.net.toUri
import com.alo.downloader.R
import com.alo.downloader.data.db.DownloadedFileEntity
import com.alo.downloader.ui.common.shareableUri
import com.alo.downloader.ui.common.viewFileIntent

class AndroidStrings(private val context: Context) : AppStrings {
    // With arguments Android formats the text, and then a lone % in it throws.
    override fun get(id: Int, vararg args: Any): String =
        if (args.isEmpty()) context.getString(id) else context.getString(id, *args)

    override fun plural(id: Int, count: Int, vararg args: Any): String =
        context.resources.getQuantityString(id, count, *args)
}

/** [context] is the activity: before Android 13 only activities follow the language chosen in ALO. */
class AndroidUiPlatform(private val context: Context) : UiPlatform, AppStrings by AndroidStrings(context) {
    private val clipboard get() = context.getSystemService(ClipboardManager::class.java)

    override fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    override fun longToast(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

    override fun copy(text: String, said: Int) {
        val cm = clipboard ?: return
        cm.setPrimaryClip(ClipData.newPlainText(CLIP_LABEL, text))
        toast(said)
    }

    override fun clipboardText(ownToo: Boolean): String? {
        val cm = clipboard ?: return null
        // The description alone does not make Android show its "pasted from" notice.
        if (!ownToo && cm.primaryClipDescription?.label?.startsWith(CLIP_LABEL) == true) return null
        val clip = cm.primaryClip ?: return null
        if (clip.itemCount == 0) return null
        return clip.getItemAt(0).coerceToText(context)?.toString()
    }

    override fun openLink(url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    override fun openFile(file: DownloadedFileEntity) {
        runCatching { context.startActivity(viewFileIntent(context, file.uri.toUri(), file.mimeType)) }
            .onFailure { toast(R.string.no_app_for_file) }
    }

    override fun shareFile(file: DownloadedFileEntity) {
        runCatching {
            val send = Intent(Intent.ACTION_SEND).setType(file.mimeType)
                .putExtra(Intent.EXTRA_STREAM, shareableUri(context, file.uri.toUri()))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(Intent.createChooser(send, null))
        }
    }

    private companion object {
        /** Marks what ALO copied itself, so it is not offered as a new link. */
        const val CLIP_LABEL = "ALO"
    }
}
