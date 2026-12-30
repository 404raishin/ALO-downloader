package com.alo.downloader.host.browser

import java.io.IOException

/** The browser is missing, did not start, went away, or refused a command. */
class BrowserException(message: String) : IOException(message)
