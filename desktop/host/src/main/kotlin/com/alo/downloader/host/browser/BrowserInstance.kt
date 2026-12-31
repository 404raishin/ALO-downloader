package com.alo.downloader.host.browser

import com.alo.downloader.host.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.File
import java.util.concurrent.TimeUnit

/** A page the browser has open, as the browser lists it. */
data class OpenPage(val targetId: String, val url: String, val title: String)

/** A running browser that belongs to ALO, with a profile folder of its own. */
class BrowserInstance private constructor(
    private val process: Process,
    private val profile: File,
    internal val cdp: CdpConnection,
    private val hidden: Boolean,
) {
    private var identity: Identity? = null

    private val _pages = MutableStateFlow<Map<String, OpenPage>>(emptyMap())

    /** The open pages by their id. */
    val pages: StateFlow<Map<String, OpenPage>> = _pages.asStateFlow()

    val alive: Boolean get() = process.isAlive && !cdp.closed.isCompleted

    val pid: Long get() = process.pid()

    private suspend fun prepare() {
        cdp.listen(null, ::onTargetEvent)
        cdp.send("Target.setDiscoverTargets", buildJsonObject { put("discover", true) })
        val userAgent = cdp.send("Browser.getVersion").text("userAgent").orEmpty()
        File(profile, USER_AGENT_FILE).writeText(userAgent.replace(HEADLESS, ""))
        if (!hidden) return
        cdp.send("Browser.setDownloadBehavior", buildJsonObject { put("behavior", "deny") })
        // Without a window the browser calls itself "HeadlessChrome". The same login used from the
        // login window would look like a second device, so hidden pages give the usual name.
        if (HEADLESS in userAgent) identity = Identity(userAgent.replace(HEADLESS, ""), readClientHints())
    }

    private fun onTargetEvent(method: String, params: JsonObject) {
        if (method == "Target.targetDestroyed") {
            _pages.value -= params.text("targetId").orEmpty()
            return
        }
        val target = params["targetInfo"] as? JsonObject ?: return
        val id = target.text("targetId")
        if (id == null || target.text("type") != "page") return
        if (hidden && method == "Target.targetCreated" && target.text("openerId") != null) {
            // A pop-up: nobody would see it.
            cdp.post("Target.closeTarget", buildJsonObject { put("targetId", id) })
        } else {
            _pages.value += id to OpenPage(id, target.text("url").orEmpty(), target.text("title").orEmpty())
        }
    }

    /** What this browser tells sites about itself besides the user agent; an override has to repeat it. */
    private suspend fun readClientHints(): JsonObject? {
        val page = newPage(PageOptions(width = 400, height = 300))
        return try {
            // Only a page from an https address may ask; ".invalid" never exists.
            page.open("https://alo.invalid/", html = "<!DOCTYPE html>")
            withTimeoutOrNull(5_000) { while (!page.loaded) delay(20) }
            val hints = page.evaluateAsync(CLIENT_HINTS_JS) as? JsonObject
            hints?.let { JsonObject(it - "uaFullVersion" + ("fullVersion" to (it["uaFullVersion"] ?: JsonPrimitive("")))) }
        } catch (e: BrowserException) {
            AppLog.write('W', TAG, "no client hints: ${e.message}")
            null
        } finally {
            page.close()
        }
    }

    internal fun identityParams(): JsonObject? = identity?.let {
        buildJsonObject {
            put("userAgent", it.userAgent)
            if (it.clientHints != null) put("userAgentMetadata", it.clientHints)
        }
    }

    /** Opens an empty page; [BrowserPage.open] loads something into it. */
    suspend fun newPage(options: PageOptions): BrowserPage {
        val target = cdp.send(
            "Target.createTarget",
            buildJsonObject {
                put("url", "about:blank")
                put("newWindow", true)
                put("width", options.width)
                put("height", options.height)
            },
        ).text("targetId") ?: throw BrowserException("no page")
        return attach(target, options)
    }

    /** Takes hold of a page that is open already. */
    suspend fun attach(targetId: String, options: PageOptions): BrowserPage {
        try {
            val session = cdp.send(
                "Target.attachToTarget",
                buildJsonObject { put("targetId", targetId); put("flatten", true) },
            ).text("sessionId") ?: throw BrowserException("no session")
            return BrowserPage(this, targetId, session, options).also { it.prepare() }
        } catch (e: Exception) {
            if (hidden) cdp.post("Target.closeTarget", buildJsonObject { put("targetId", targetId) })
            throw e
        }
    }

    suspend fun closePage(targetId: String) {
        cdp.send("Target.closeTarget", buildJsonObject { put("targetId", targetId) })
    }

    /** Brings the window of [targetId] in front of the others, also when it was minimised. */
    suspend fun bringToFront(targetId: String) {
        val target = buildJsonObject { put("targetId", targetId) }
        val window = cdp.send("Browser.getWindowForTarget", target)
        if ((window["bounds"] as? JsonObject)?.text("windowState") == "minimized") {
            cdp.send(
                "Browser.setWindowBounds",
                buildJsonObject {
                    put("windowId", window.getValue("windowId"))
                    putJsonObject("bounds") { put("windowState", "normal") }
                },
            )
        }
        cdp.send("Target.activateTarget", target)
    }

    /** Closes the browser and everything it started; returns once all of it is gone. */
    suspend fun stop() = withContext(NonCancellable + Dispatchers.IO) {
        val children = process.descendants().toList()
        // Asked first, so it writes its cookies to disk.
        runCatching { cdp.send("Browser.close", timeoutMs = 3_000) }
        cdp.close()
        if (!process.waitFor(5, TimeUnit.SECONDS)) process.destroyForcibly().waitFor(5, TimeUnit.SECONDS)
        children.forEach { it.destroyForcibly() }
        File(profile, PROCESS_FILE).delete()
        Unit
    }

    private class Identity(val userAgent: String, val clientHints: JsonObject?)

    companion object {
        private const val TAG = "Browser"
        private const val HEADLESS = "Headless"
        private const val STARTS = 4
        private const val START_TIMEOUT_MS = 30_000L
        private const val MAX_CACHE_BYTES = 200L * 1024 * 1024

        /** Which process uses the profile: "pid start-time". */
        private const val PROCESS_FILE = "alo-process.txt"

        private const val USER_AGENT_FILE = "alo-user-agent.txt"

        /** What the browser last started on [profile] calls itself towards sites, or null. */
        fun userAgent(profile: File): String? = runCatching { File(profile, USER_AGENT_FILE).readText() }.getOrNull()?.ifBlank { null }

        private const val CLIENT_HINTS_JS =
            "navigator.userAgentData ? navigator.userAgentData.getHighEntropyValues(['architecture','bitness','model','platformVersion','uaFullVersion','fullVersionList','wow64','formFactors']) : null"

        /**
         * Starts [executable] on [profile]. A browser that an earlier, crashed ALO left on the
         * same profile is closed first: two cannot share one.
         */
        suspend fun start(executable: File, profile: File, hidden: Boolean, args: List<String>): BrowserInstance {
            repeat(STARTS - 1) {
                try {
                    return startOnce(executable, profile, hidden, args)
                } catch (e: BrowserException) {
                    // A window closed a moment ago can still hold the profile; the new browser then ends at once.
                    AppLog.write('I', TAG, "the browser did not start, trying again: ${e.message}")
                    delay(1_000)
                }
            }
            return startOnce(executable, profile, hidden, args)
        }

        private suspend fun startOnce(executable: File, profile: File, hidden: Boolean, args: List<String>): BrowserInstance {
            var process: Process? = null
            try {
                return withContext(Dispatchers.IO) {
                    takeOver(profile)
                    val pipes = BrowserPipes.start(command(executable, profile) + args)
                    val started = pipes.process.also { process = it }
                    val cdp = CdpConnection(pipes)
                    record(started, profile)
                    cdp.send("Browser.getVersion", timeoutMs = START_TIMEOUT_MS)
                    BrowserInstance(started, profile, cdp, hidden).apply { prepare() }
                }
            } catch (e: Exception) {
                // Also when the caller was cancelled just as the browser was ready.
                process?.run {
                    descendants().forEach { it.destroyForcibly() }
                    destroyForcibly()
                }
                throw e
            }
        }

        internal fun command(executable: File, profile: File) = listOf(executable.path, "--user-data-dir=${profile.absolutePath}") + COMMON_ARGS

        /** Makes [profile] ready for a new browser. */
        internal suspend fun takeOver(profile: File) {
            closeStale(profile)
            profile.mkdirs()
            // Chromium lets it grow with the disk, to gigabytes, and has no switch for it any more.
            val cache = File(profile, "Default/Cache")
            if (cache.walk().sumOf { it.length() } > MAX_CACHE_BYTES) cache.deleteRecursively()
        }

        internal fun record(process: Process, profile: File) =
            File(profile, PROCESS_FILE).writeText("${process.pid()} ${startTime(process.toHandle())}")

        /**
         * Closes a browser that a crashed ALO left on [profile], but nothing else: never a window
         * of the user's own browser. It ends by itself when ALO does, but may take a moment or hang.
         */
        suspend fun closeStale(profile: File): Unit = withContext(Dispatchers.IO) {
            val record = File(profile, PROCESS_FILE)
            val (pid, started) = runCatching { record.readText().trim().split(' ').map { it.toLong() } }.getOrNull()?.takeIf { it.size == 2 } ?: return@withContext
            // Windows uses process numbers again; number and start time together are unique.
            val old = ProcessHandle.of(pid).orElse(null)?.takeIf { it.isAlive && startTime(it) == started }
            if (old != null) {
                val children = old.descendants().toList()
                runCatching { old.onExit().get(3, TimeUnit.SECONDS) }
                (children + old).forEach { it.destroyForcibly() }
                runCatching { old.onExit().get(5, TimeUnit.SECONDS) }
                AppLog.write('I', TAG, "a browser from an earlier run has ended")
            }
            record.delete()
        }

        private fun startTime(process: ProcessHandle): Long = process.info().startInstant().map { it.toEpochMilli() }.orElse(-1)

        private val COMMON_ARGS = listOf(
            "--no-first-run",
            "--no-default-browser-check",
            "--disable-extensions",
            // It would stay in the tray after its last window closed.
            "--disable-background-mode",
            // Edge may start itself again for a compatibility setting; ALO would lose track of it.
            "--edge-skip-compat-layer-relaunch",
        )
    }
}

internal fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
