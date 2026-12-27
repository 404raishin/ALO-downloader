package com.alo.downloader.net

import com.alo.downloader.core.net.ProxyAddress
import okhttp3.Credentials
import okhttp3.OkHttpClient
import java.net.Authenticator
import java.net.InetSocketAddress
import java.net.PasswordAuthentication
import java.net.Proxy
import java.util.concurrent.ConcurrentHashMap

/** This client going through [proxy] (the proxy setting), or as it is when there is none. */
fun OkHttpClient.withProxy(proxy: String?): OkHttpClient {
    val address = ProxyAddress.parse(proxy) ?: return this
    val type = if (address.type.isSocks) Proxy.Type.SOCKS else Proxy.Type.HTTP
    val builder = newBuilder().proxy(Proxy(type, InetSocketAddress.createUnresolved(address.host, address.port)))
    val user = address.username ?: return builder.build()
    val password = address.password.orEmpty()
    if (address.type.isSocks) {
        SocksLogins.add(address.host, address.port, user, password)
    } else {
        val login = Credentials.basic(user, password, Charsets.UTF_8)
        builder.proxyAuthenticator { _, response ->
            // Asked again after sending it: the proxy refused this login.
            if (response.request.header("Proxy-Authorization") != null) null
            else response.request.newBuilder().header("Proxy-Authorization", login).build()
        }
    }
    return builder.build()
}

/** Java signs in to SOCKS proxies only through this process-wide hook. It answers for ALO's own proxies and nothing else. */
private object SocksLogins : Authenticator() {
    private val logins = ConcurrentHashMap<String, PasswordAuthentication>()

    fun add(host: String, port: Int, user: String, password: String) {
        logins["${host.lowercase()}:$port"] = PasswordAuthentication(user, password.toCharArray())
        setDefault(this)
    }

    override fun getPasswordAuthentication(): PasswordAuthentication? {
        if (!requestingProtocol.equals("SOCKS5", ignoreCase = true)) return null
        return logins["${requestingHost?.lowercase()}:$requestingPort"]
    }
}
