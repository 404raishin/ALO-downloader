package com.alo.downloader.platform

import java.io.File

/** Where ALO keeps its own files on this device. */
class AppDirs(
    /** Settings, archives and engine updates; survives until ALO is removed. */
    val data: File,
    /** May be emptied at any time. */
    val cache: File,
)
