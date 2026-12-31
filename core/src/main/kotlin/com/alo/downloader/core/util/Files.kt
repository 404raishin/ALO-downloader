package com.alo.downloader.core.util

import java.io.File

/**
 * renameTo that replaces [target] on Windows too, where it refuses when the target exists. Elsewhere
 * a refusal has another cause (other storage, for one) and [target] stays.
 */
fun File.renameOver(target: File): Boolean =
    renameTo(target) || (FileNames.onWindows && isFile && target.isFile && target.delete() && renameTo(target))

/** This file as `file:///…`, the form yt-dlp and Android's Uri use; Java itself writes `file:/…`. */
fun File.toFileUri(): String = "file://" + toURI().toASCIIString().removePrefix("file:")
