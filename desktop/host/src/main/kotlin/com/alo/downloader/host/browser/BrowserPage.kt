package com.alo.downloader.host.browser

import com.alo.downloader.host.AppLog
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

class PageOptions(
    val width: Int,
    val height: Int,
    /** Runs in every frame before the page's own scripts. */
    val startScript: String? = null,
    val images: Boolean = true,
    /** Only watches a page the user works in. */
    val watchOnly: Boolean = false,
    /** Signs in to the proxy when it asks. */
    val proxyLogin: Pair<String, String>? = null,
    /** Whether the page may move on to another address by itself. */
    val allowNavigation: (String) -> Boolean = { true },
    /** Every address the page and its frames ask for. Runs on the connection's thread. */
    val onRequest: (String) -> Unit = {},
)

/** One page (tab) of a [BrowserInstance]. */
class BrowserPage internal constructor(
    private val browser: BrowserInstance,
    val targetId: String,
    private val session: String,
    private val options: PageOptions,
) {
    private val cdp = browser.cdp

    /** Frames of other sites and workers are sessions of their own. */
    private val children = ConcurrentHashMap.newKeySet<String>()

    /** The address [open] was asked for: loading it is not the page moving on. */
    @Volatile private var asked: String? = null
    @Volatile private var html: String? = null
    @Volatile private var crashed = false

    /** The address asked for has really been requested; before that, events are about the empty page. */
    @Volatile private var requested = false

    val gone: Boolean get() = crashed || !browser.alive

    /** HTTP status of the page itself, 0 while there is none. */
    @Volatile var status = 0
        private set

    /** The last error status since [open], also when the page went on to something else; else 0. */
    @Volatile var errorStatus = 0
        private set

    @Volatile var url: String? = null
        private set

    /** The browser has finished the page last asked for, or given up on it. */
    @Volatile var loaded = false
        private set

    /** Why the page did not load at all ("net::ERR_…"), or null. */
    @Volatile var error: String? = null
        private set

    internal suspend fun prepare() {
        cdp.listen(session, ::onEvent)
        send("Page.enable")
        send("Inspector.enable")
        if (options.watchOnly) {
            send("Network.enable")
            if (options.proxyLogin != null) send("Fetch.enable", fetchPatterns(main = true))
            return
        }
        options.startScript?.let { send("Page.addScriptToEvaluateOnNewDocument", buildJsonObject { put("source", it) }) }
        setUp(session)
        // Several pages at once: each believes it is the one in front, or it stops loading more.
        send("Emulation.setFocusEmulationEnabled", buildJsonObject { put("enabled", true) })
    }

    /** What every session of this page needs, in the order the browser must see it. */
    private fun setUp(session: String) {
        browser.identityParams()?.let { cdp.post("Emulation.setUserAgentOverride", it, session) }
        cdp.post("Network.enable", session = session)
        cdp.post("Fetch.enable", fetchPatterns(main = session == this.session), session)
        cdp.post(
            "Target.setAutoAttach",
            buildJsonObject { put("autoAttach", true); put("waitForDebuggerOnStart", true); put("flatten", true) },
            session,
        )
    }

    private fun fetchPatterns(main: Boolean) = buildJsonObject {
        putJsonArray("patterns") {
            if (main) addJsonObject { put("resourceType", "Document") }
            if (!options.images) addJsonObject { put("resourceType", "Image") }
            // An empty list would mean everything.
            if (!main && options.images) addJsonObject { put("urlPattern", "alo-none:") }
        }
        put("handleAuthRequests", options.proxyLogin != null)
    }

    /** Starts loading [url], or shows [html] as if it had come from there. */
    fun open(url: String, html: String? = null, referrer: String? = null) {
        this.html = html
        asked = url
        reset()
        cdp.ask("Page.navigate", buildJsonObject { put("url", url); if (referrer != null) put("referrer", referrer) }, session) { answer ->
            val failed = (answer?.get("result") as? JsonObject)?.text("errorText") ?: (answer?.get("error") as? JsonObject)?.text("message")
            if (failed != null) {
                error = failed
                loaded = true
            }
        }
    }

    fun reload() {
        asked = url
        reset()
        cdp.post("Page.reload", session = session)
    }

    private fun reset() {
        requested = false
        loaded = false
        error = null
        status = 0
        errorStatus = 0
    }

    /**
     * Runs [script] in the page and returns its value as JSON text, "null" when it has none or
     * failed (as Android's `evaluateJavascript` does); null when the page did not answer.
     */
    suspend fun evaluate(script: String, timeoutMs: Long = EVAL_TIMEOUT_MS): String? {
        if (gone) return null
        return try {
            value(send("Runtime.evaluate", evaluation(script), timeoutMs)).toString()
        } catch (e: BrowserException) {
            null
        }
    }

    /** Starts [script] without waiting for it. */
    fun run(script: String) = cdp.post("Runtime.evaluate", evaluation(script), session)

    internal suspend fun evaluateAsync(script: String): JsonElement =
        value(send("Runtime.evaluate", JsonObject(evaluation(script) + ("awaitPromise" to JsonPrimitive(true)))))

    suspend fun title(): String? = evaluate("document.title")?.let { (parse(it) as? JsonPrimitive)?.contentOrNull }

    /** Closes the page without waiting for it. */
    fun close() {
        (children + session).forEach(cdp::forget)
        cdp.post("Target.closeTarget", buildJsonObject { put("targetId", targetId) })
    }

    private fun evaluation(script: String) = buildJsonObject { put("expression", script); put("returnByValue", true) }

    private fun value(answer: JsonObject): JsonElement =
        if ("exceptionDetails" in answer) JsonNull else (answer["result"] as? JsonObject)?.get("value") ?: JsonNull

    private suspend fun send(method: String, params: JsonObject = NO_PARAMS, timeoutMs: Long = CdpConnection.COMMAND_TIMEOUT_MS) =
        cdp.send(method, params, session, timeoutMs)

    private fun onEvent(method: String, params: JsonObject) {
        when (method) {
            "Page.frameNavigated" -> (params["frame"] as? JsonObject)?.takeIf { it.text("id") == targetId }?.let {
                url = it.text("unreachableUrl") ?: it.text("url")
            }
            "Page.navigatedWithinDocument" -> if (params.text("frameId") == targetId) url = params.text("url")
            "Page.frameStoppedLoading" -> if (params.text("frameId") == targetId && requested) loaded = true
            // Nobody is there to answer, and the page would wait for ever.
            "Page.javascriptDialogOpening" -> if (!options.watchOnly) cdp.post("Page.handleJavaScriptDialog", buildJsonObject { put("accept", false) }, session)
            "Network.responseReceived" -> if (params.text("type") == "Document" && params.text("frameId") == targetId) {
                status = ((params["response"] as? JsonObject)?.get("status") as? JsonPrimitive)?.intOrNull ?: 0
                if (status >= 400) errorStatus = status
            }
            "Inspector.targetCrashed", "Inspector.detached" -> {
                AppLog.write('W', TAG, "page gone: $method ${params.text("reason").orEmpty()}")
                crashed = true
            }
            else -> onSharedEvent(session, method, params)
        }
    }

    private fun onSharedEvent(session: String, method: String, params: JsonObject) {
        when (method) {
            "Network.requestWillBeSent" -> {
                if (params.text("type") == "Document" && params.text("frameId") == targetId) requested = true
                (params["request"] as? JsonObject)?.text("url")?.let(options.onRequest)
            }
            "Fetch.requestPaused" -> onPaused(session, params)
            "Fetch.authRequired" -> onAuth(session, params)
            "Target.attachedToTarget" -> onChild(params)
        }
    }

    private fun onChild(params: JsonObject) {
        val child = params.text("sessionId") ?: return
        children += child
        cdp.listen(child) { method, inner -> onSharedEvent(child, method, inner) }
        setUp(child)
        cdp.post("Runtime.runIfWaitingForDebugger", session = child)
    }

    private fun onPaused(session: String, params: JsonObject) {
        val id = params.text("requestId") ?: return
        val target = (params["request"] as? JsonObject)?.text("url").orEmpty()
        val isPage = params.text("resourceType") == "Document" && params.text("frameId") == targetId
        val shown = html
        when {
            params.text("resourceType") == "Image" -> refuse(session, id, "BlockedByClient")
            isPage && shown != null -> {
                html = null
                cdp.post(
                    "Fetch.fulfillRequest",
                    buildJsonObject {
                        put("requestId", id)
                        put("responseCode", 200)
                        putJsonArray("responseHeaders") { addJsonObject { put("name", "Content-Type"); put("value", "text/html; charset=utf-8") } }
                        put("body", Base64.getEncoder().encodeToString(shown.toByteArray()))
                    },
                    session,
                )
            }
            // "Aborted" leaves the page as it is, any other reason would show an error page.
            isPage && target != asked?.substringBefore('#') && !options.allowNavigation(target) -> refuse(session, id, "Aborted")
            else -> cdp.post("Fetch.continueRequest", buildJsonObject { put("requestId", id) }, session)
        }
    }

    private fun refuse(session: String, id: String, reason: String) =
        cdp.post("Fetch.failRequest", buildJsonObject { put("requestId", id); put("errorReason", reason) }, session)

    private fun onAuth(session: String, params: JsonObject) {
        val login = options.proxyLogin?.takeIf { (params["authChallenge"] as? JsonObject)?.text("source") == "Proxy" }
        cdp.post(
            "Fetch.continueWithAuth",
            buildJsonObject {
                put("requestId", params.text("requestId"))
                putJsonObject("authChallengeResponse") {
                    put("response", if (login == null) "Default" else "ProvideCredentials")
                    if (login != null) {
                        put("username", login.first)
                        put("password", login.second)
                    }
                }
            },
            session,
        )
    }

    private companion object {
        const val TAG = "BrowserPage"
        const val EVAL_TIMEOUT_MS = 5_000L

        fun parse(text: String): JsonElement = Json.parseToJsonElement(text)
    }
}
