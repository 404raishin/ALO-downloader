package com.alo.downloader.engine.browser

/**
 * Messages between the app and [BackgroundBrowserService] (a [android.os.Messenger] binding).
 *
 * A request is a [MSG_REQUEST] message whose data holds [KEY_OP], [KEY_COOKIES],
 * [KEY_PROXY] and the operation's own arguments, with `replyTo` set. The service answers [MSG_RESULT] (the
 * operation's results) or [MSG_ERROR] ([KEY_ERROR]). If the browser process dies first, no
 * answer comes and [BackgroundBrowserClient] reports [BackgroundBrowserException]. While it runs, an
 * operation may send [MSG_PROGRESS] messages with what it found so far.
 *
 * To add an operation: give it an `OP_` name and its keys here, handle it in
 * `BackgroundBrowserService.perform`, and call it with `BackgroundBrowserClient.call`.
 */
object BackgroundBrowserProtocol {
    const val MSG_REQUEST = 1
    const val MSG_RESULT = 2
    const val MSG_ERROR = 3

    /** Partial results sent while an operation runs, so they survive the process dying. */
    const val MSG_PROGRESS = 4

    /** Which operation to run. */
    const val KEY_OP = "op"

    /** The user's cookies to load into the browser before the operation, as cookies.txt text. */
    const val KEY_COOKIES = "cookies"

    /** The proxy setting, or null: this process must not open the settings file itself. */
    const val KEY_PROXY = "proxy"

    /** Error text of a [MSG_ERROR] answer. */
    const val KEY_ERROR = "error"

    /** Play a page and record the HLS/DASH quality lists its player asks for. */
    const val OP_SNIFF = "sniff"
    const val KEY_PAGE_URL = "pageUrl"
    const val KEY_HTML = "html"
    const val KEY_TIMEOUT_MS = "timeoutMs"
    const val KEY_SETTLE_MS = "settleMs"
    const val KEY_MANIFESTS = "manifests"
    const val KEY_TITLE = "title"

    /** In a [MSG_PROGRESS] of [OP_SNIFF]: one quality list just seen. */
    const val KEY_MANIFEST = "manifest"

    /**
     * List every picture and video on a page (the page-scan fallback for unsupported websites).
     * Takes [KEY_PAGE_URL], [KEY_HTML] and [KEY_TIMEOUT_MS]; answers, and sends as progress, the
     * page script's JSON ([KEY_SCAN_JSON]) and the media requests seen ([KEY_NETWORK]).
     */
    const val OP_SCAN = "scan"
    const val KEY_SCAN_JSON = "scanJson"
    const val KEY_NETWORK = "network"

    /**
     * Open one Instagram or Threads post and read its media (`InstagramPageWork`). Takes [KEY_PAGE_URL],
     * [KEY_HTML] and [KEY_TIMEOUT_MS].
     */
    const val OP_INSTAGRAM = "instagram"
    const val KEY_SCRIPT_JSON = "scriptJson"
    const val KEY_HTTP_STATUS = "httpStatus"
    const val KEY_SESSION_ALIVE = "sessionAlive"
    const val KEY_HAD_LOGIN = "hadLogin"

    /**
     * Read a profile, story or highlight in parts (`InstagramListWork`). Takes [KEY_PAGE_URL],
     * [KEY_HTML], [KEY_MAX] posts, the [KEY_KNOWN] ones to leave out and [KEY_TIMEOUT_MS]. Posts
     * come as progress ([KEY_SCRIPT_JSON]); the answer says whether there is [KEY_MORE] and why it
     * ended ([KEY_REASON], [KEY_ERROR]). The page stays open under [KEY_SESSION] while the app
     * holds the service (`BackgroundBrowserClient.hold`).
     */
    const val OP_LIST = "list"

    /** Ends the running [OP_LIST] of [KEY_SESSION] with what it has. */
    const val OP_LIST_STOP = "listStop"

    /** Closes the page of [KEY_SESSION]. */
    const val OP_LIST_CLOSE = "listClose"
    const val KEY_SESSION = "session"
    const val KEY_MAX = "max"
    const val KEY_KNOWN = "known"
    const val KEY_MORE = "more"
    const val KEY_REASON = "reason"

    /** Debug builds only (tests): the browser's cookies for [KEY_PAGE_URL] ([KEY_COOKIE_HEADER]) and its [KEY_PID]. */
    const val OP_DEBUG_READ_COOKIES = "debugReadCookies"
    const val KEY_COOKIE_HEADER = "cookieHeader"
    const val KEY_PID = "pid"

    /** Debug builds only (tests): the browser process kills itself, as if it had crashed. */
    const val OP_DEBUG_CRASH = "debugCrash"
}
