package com.alo.downloader.engine.gallerydl

/** Called from Python; method names must match alo_gallerydl.py. */
interface GalleryDlCallback {
    /** The number [GalleryDlRuntime.cancel] takes for this run. */
    fun onThread(id: Long)
    fun onLine(stream: String, line: String)

    /** Asked while waiting for another run and before starting; true means do not start. */
    fun isCanceled(): Boolean
}
