package com.alo.downloader.platform

import android.os.Build
import android.webkit.MimeTypeMap

/** What Telegram shows in the user's list of devices. */
object Device {
    val model: String get() = "${Build.MANUFACTURER} ${Build.MODEL}"
    val system: String get() = "Android ${Build.VERSION.RELEASE}"
}

fun extensionForMimeType(mimeType: String): String? = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType)
