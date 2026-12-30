package com.alo.downloader.host.python

import com.alo.downloader.host.python.PythonWorker.Companion.args
import com.alo.downloader.host.python.PythonWorker.Companion.text
import com.sun.jna.Platform
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/** yt-dlp through alo_ytdlp.py, the phone's bridge script. */
class YtDlpPython(private val host: PythonHost, private val updateDir: File, private val cacheDir: File) {
    data class Response(val exitCode: Int, val out: String, val err: String, val canceled: Boolean)

    /** The copy in use: [from] is "bundled" or the path of an in-app update. */
    data class Version(val version: String, val from: String)

    private val updates: String get() = updateDir.apply { mkdirs() }.path

    /** Options every run gets, before the caller's; see the phone's YtDlpRuntime.baseArgs. */
    fun baseArgs(): List<String> = buildList {
        add("--ignore-config")
        addAll(listOf("--cache-dir", cacheDir.apply { mkdirs() }.path))
        host.tools.ffmpeg?.let { addAll(listOf("--ffmpeg-location", it.path)) }
        host.tools.jsRuntime?.let { addAll(listOf("--js-runtimes", "quickjs:" + it.path)) }
        addAll(listOf("--remote-components", "ejs:github"))
    }

    suspend fun run(
        arguments: List<String>,
        events: PythonEvents? = null,
        collectOut: Boolean = false,
        handle: PythonHost.Call = PythonHost.Call(),
    ): Response = try {
        val (code, out, err, canceled) = host.call(
            "ytdlp.run",
            args("args" to baseArgs() + forThisSystem(arguments), "collect" to collectOut, "update_dir" to updates),
            events,
            handle,
        ).jsonArray.map(JsonElement::jsonPrimitive)
        Response(code.int, out.content, err.content, canceled.boolean || handle.canceled)
    } catch (e: PythonException) {
        if (!handle.canceled) throw e
        Response(CANCELED, "", "", canceled = true)
    }

    fun version(): Version = host.callBlocking("ytdlp.version", args("update_dir" to updates)).jsonObject.let {
        Version(it["version"].text.orEmpty(), it["from"].text.orEmpty())
    }

    fun curlCffiVersion(): String? = host.callBlocking("curl_cffi.version", args()).text?.ifBlank { null }

    /** Null when YouTube's challenges can be solved, otherwise the problems. */
    fun selfCheck(): String? {
        val runtime = host.tools.jsRuntime ?: return "QuickJS is missing"
        return host.callBlocking("ytdlp.check", args("js_runtime" to runtime.path, "update_dir" to updates)).text?.ifBlank { null }
    }

    private fun forThisSystem(arguments: List<String>): List<String> = arguments.mapIndexed { i, value ->
        when (arguments.getOrNull(i - 1)) {
            // The name youtubedl-android gives the program.
            "--downloader" -> if (value == "libaria2c.so") host.tools.aria2c?.path ?: "native" else value
            "-P" -> if (Platform.isWindows()) withoutLengthLimit(value) else value
            else -> value
        }
    }

    companion object {
        private const val CANCELED = 130

        /** Windows refuses paths over 260 characters unless they start with `\\?\`. */
        internal fun withoutLengthLimit(value: String): String {
            val type = if (value.startsWith("temp:")) "temp:" else ""
            val path = value.removePrefix(type)
            return if (path.getOrNull(1) == ':') """$type\\?\${path.replace('/', '\\')}""" else value
        }
    }
}
