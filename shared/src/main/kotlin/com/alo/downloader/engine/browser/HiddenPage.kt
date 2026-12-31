package com.alo.downloader.engine.browser

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** One page in ALO's hidden browser, for the work that opens any website. */
interface HiddenPage {
    /** The page crashed or its browser ended; nothing more will come from it. */
    val gone: Boolean

    val loaded: Boolean

    /** Loads [url]; when [html] is given it is shown as that page instead. */
    fun open(url: String, html: String? = null, referer: String? = null)

    /** Starts [script] without waiting for it. */
    fun run(script: String)

    /** The value of [script] as JSON text, or null when the page does not answer. */
    suspend fun evaluate(script: String): String?

    suspend fun title(): String?

    fun close()
}

fun interface HiddenPages {
    suspend fun new(spec: HiddenPageSpec): HiddenPage
}

class HiddenPageSpec(
    val width: Int,
    val height: Int,
    val pictures: Boolean,
    /** The sites the page may move to by itself. */
    val sites: OwnSites,
    /** Every address the page and its frames ask for, from any thread. */
    val onRequest: (String) -> Unit,
)

/** Keeps a page where it is: ad scripts and click handlers like to navigate elsewhere. */
class OwnSites(pageUrl: String) {
    private val bases = mutableSetOf<String>()

    init {
        add(pageUrl)
    }

    fun add(url: String) {
        url.toHttpUrlOrNull()?.let { bases += base(it.host) }
    }

    fun allows(url: String): Boolean = url.toHttpUrlOrNull()?.let { base(it.host) in bases } == true

    private fun base(host: String) = host.lowercase().split('.').takeLast(2).joinToString(".")
}
