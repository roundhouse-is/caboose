package app.caboose.net

import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI

/** Parsed state for an optional user-controlled proxy or relay used in temporary chats. */
data class ProxyState(
    val configured: Boolean = false,
    val valid: Boolean = false,
    val scheme: String = "",
    val host: String = "",
    val port: Int = 0,
    val available: Boolean = false,
    val error: String = "",
    val statusLine: String = "None",
    val ipNote: String = NO_PROXY_IP_NOTE,
) {
    /** Never prints raw URLs or credentials. */
    override fun toString(): String =
        if (!configured) "ProxyState(none)" else "ProxyState(valid=$valid, scheme=$scheme, host=$host, port=$port)"

    fun toJavaProxy(): Proxy? {
        if (!valid) return null
        val type = when (scheme) {
            "http", "https" -> Proxy.Type.HTTP
            "socks", "socks5" -> Proxy.Type.SOCKS
            else -> return null
        }
        return Proxy(type, InetSocketAddress.createUnresolved(host, port))
    }

    companion object {
        const val NO_PROXY_IP_NOTE = "Your IP address is visible without a proxy."
        const val PROXY_IP_NOTE = "Traffic goes through your proxy. Your proxy still sees your IP address."
    }
}

/** Validates and builds optional HTTP/SOCKS proxy settings without logging credentials. */
object NetworkProxyConfig {
    private val supported = setOf("http", "https", "socks", "socks5")

    fun parse(raw: String): ProxyState {
        val text = raw.trim()
        if (text.isEmpty()) return ProxyState()
        val uri = runCatching { URI(text) }.getOrNull()
            ?: return ProxyState(
                configured = true,
                error = "The proxy address is not valid.",
                statusLine = "Invalid address",
                ipNote = ProxyState.NO_PROXY_IP_NOTE,
            )
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme !in supported) {
            return ProxyState(
                configured = true,
                scheme = scheme,
                error = "Use http://, https://, or socks5://.",
                statusLine = "Unsupported scheme",
                ipNote = ProxyState.NO_PROXY_IP_NOTE,
            )
        }
        if (!uri.userInfo.isNullOrEmpty()) {
            return ProxyState(
                configured = true,
                scheme = scheme,
                error = "Proxy sign-in is not supported yet. Use a proxy without a username or password.",
                statusLine = "Sign-in not supported",
                ipNote = ProxyState.NO_PROXY_IP_NOTE,
            )
        }
        val host = uri.host?.trim().orEmpty()
        if (host.isEmpty()) {
            return ProxyState(
                configured = true,
                scheme = scheme,
                error = "Add a proxy host, such as http://127.0.0.1:8080.",
                statusLine = "Missing host",
                ipNote = ProxyState.NO_PROXY_IP_NOTE,
            )
        }
        val port = uri.port
        if (port !in 1..65535) {
            return ProxyState(
                configured = true,
                scheme = scheme,
                host = host,
                error = "Add a port between 1 and 65535, such as http://127.0.0.1:8080.",
                statusLine = "Missing port",
                ipNote = ProxyState.NO_PROXY_IP_NOTE,
            )
        }
        return ProxyState(
            configured = true,
            valid = true,
            scheme = scheme,
            host = host,
            port = port,
            available = true,
            statusLine = "$scheme://$host:$port",
            ipNote = ProxyState.PROXY_IP_NOTE,
        )
    }
}

/**
 * Ephemeral and no-log request headers for temporary chats only.
 * These headers signal preference where supported and never promise anonymity or hide an IP address.
 */
object PrivacyHeaders {
    const val NOTE = "No-log headers are sent when supported, but they do not hide your IP."
    const val ROUNDHOUSE_EPHEMERAL = "x-roundhouse-ephemeral"

    fun headers(ephemeral: Boolean, roundhouse: Boolean = false): List<Pair<String, String>> {
        if (!ephemeral) return emptyList()
        return buildList {
            add("Cache-Control" to "no-store")
            add("Pragma" to "no-cache")
            add("DNT" to "1")
            add("Sec-GPC" to "1")
            if (roundhouse) add(ROUNDHOUSE_EPHEMERAL to "1")
        }
    }

    fun applyTo(builder: Request.Builder, ephemeral: Boolean, roundhouse: Boolean = false): Request.Builder {
        if (!ephemeral) return builder
        headers(ephemeral = true, roundhouse = roundhouse).forEach { (k, v) -> builder.header(k, v) }
        return builder
    }

    /** Returns [base] unchanged for ordinary chats or when no proxy is configured. Fails closed on an invalid proxy address. */
    fun clientFor(base: OkHttpClient, proxyUrl: String, ephemeral: Boolean): OkHttpClient {
        if (!ephemeral || proxyUrl.isBlank()) return base
        val state = NetworkProxyConfig.parse(proxyUrl)
        val proxy = state.toJavaProxy()
            ?: throw RhException(state.error.ifBlank { "The proxy address is not valid." })
        return base.newBuilder().proxy(proxy).build()
    }
}
