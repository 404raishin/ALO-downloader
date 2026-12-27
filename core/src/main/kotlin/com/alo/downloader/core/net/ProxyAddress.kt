package com.alo.downloader.core.net

import java.net.URLDecoder

/** The proxy setting ("scheme://user:pass@host:port") taken apart for the parts of ALO that need its pieces. */
data class ProxyAddress(
    val type: Type,
    /** Without the brackets of an IPv6 address. */
    val host: String,
    val port: Int,
    val username: String? = null,
    val password: String? = null,
) {
    enum class Type(val webViewScheme: String, val defaultPort: Int) {
        HTTP("http", 8080),
        HTTPS("https", 8080),
        SOCKS4("socks4", 1080),
        SOCKS5("socks5", 1080);

        val isSocks: Boolean get() = this == SOCKS4 || this == SOCKS5
    }

    val hasLogin: Boolean get() = username != null

    /** The address as Android's WebView takes it, or null: WebView cannot sign in to a proxy. */
    val webViewRule: String?
        get() = if (hasLogin) null else "${type.webViewScheme}://${if (':' in host) "[$host]" else host}:$port"

    companion object {
        private val PATTERN = Regex(
            """^(https?|socks4a?|socks5h?)://(?:(\S*)@)?(\[[0-9a-f:.%]+]|[^\s/:@\[\]]+)(?::(\d{1,5}))?(?:/\S*)?$""",
            RegexOption.IGNORE_CASE,
        )

        /** Null for a blank address and for one ALO cannot read. */
        fun parse(text: String?): ProxyAddress? {
            val match = PATTERN.find(text?.trim().orEmpty()) ?: return null
            val (scheme, login, host, portText) = match.destructured
            val type = when (scheme.lowercase().take(6)) {
                "http" -> Type.HTTP
                "https" -> Type.HTTPS
                "socks4" -> Type.SOCKS4
                else -> Type.SOCKS5
            }
            val port = if (portText.isEmpty()) type.defaultPort else portText.toInt()
            if (port !in 1..65535) return null
            val hasLogin = login.isNotEmpty()
            return ProxyAddress(
                type = type,
                host = host.removeSurrounding("[", "]"),
                port = port,
                username = if (hasLogin) decode(login.substringBefore(':')) else null,
                password = if (hasLogin) decode(login.substringAfter(':', "")) else null,
            )
        }

        /** Percent-decoding as the engines do it: a plus stays a plus, a stray percent sign stays as typed. */
        private fun decode(text: String): String =
            runCatching { URLDecoder.decode(text.replace("+", "%2B"), "UTF-8") }.getOrDefault(text)
    }
}
