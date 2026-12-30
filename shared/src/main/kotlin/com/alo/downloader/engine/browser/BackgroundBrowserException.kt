package com.alo.downloader.engine.browser

import java.io.IOException

/** The background browser could not finish: its process died, could not start, or reported an error. */
class BackgroundBrowserException(message: String) : IOException(message)
