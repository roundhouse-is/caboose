package app.caboose.net

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.Closeable
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest

/** What a sign-in page sent back, checked against the state that went out with it. */
sealed interface SignInReply {
    data class Code(val code: String) : SignInReply { override fun toString() = "Code(redacted)" }
    /** It came back without a code: the person said no. OpenRouter then leaves the state out too. */
    data object Denied : SignInReply
    /** A code that answers another request, or none of ours. It is not used. */
    data object Stranger : SignInReply

    companion object {
        /** [target] is the path and query of the request. */
        fun of(target: String, state: String): SignInReply {
            val u = "http://localhost$target".toHttpUrlOrNull() ?: return Stranger
            val code = u.queryParameter("code").orEmpty()
            if (code.isBlank()) return Denied
            val got = u.queryParameter("state").orEmpty()
            return if (state.isNotEmpty() && MessageDigest.isEqual(got.toByteArray(), state.toByteArray())) Code(code) else Stranger
        }
    }
}

/**
 * Listens on an address only this phone can reach, for the one request with which a browser brings a sign-in back, and then closes.
 * Other apps on the phone can reach it too, so what arrives is worth nothing without the state and the PKCE verifier.
 */
class Loopback private constructor(private val socket: ServerSocket, private val path: String) : Closeable {
    val port: Int get() = socket.localPort
    val callback: String get() = "http://localhost:$port$PATH"

    /** The first request for [path], answered with [page]. Null when this was closed first. A browser also opens connections it never uses and asks for an icon, so each has its own turn. */
    suspend fun one(page: String): String? {
        val got = CompletableDeferred<String?>()
        return coroutineScope {
            launch(Dispatchers.IO) {
                try { while (!got.isCompleted) { val c = socket.accept(); launch(Dispatchers.IO) { serve(c, page, got) } } } catch (_: java.io.IOException) { got.complete(null) }
            }
            try { got.await() } finally { close() }
        }
    }

    private fun serve(c: Socket, page: String, got: CompletableDeferred<String?>) = try {
        c.use {
            it.soTimeout = READ_MS
            val target = target(it.getInputStream())
            val ours = target != null && target.substringBefore('?') == path && got.complete(target)
            val body = (if (ours) page else "").toByteArray()
            it.getOutputStream().apply {
                write("HTTP/1.1 ${if (ours) "200 OK" else "404 Not Found"}\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${body.size}\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\n\r\n".toByteArray())
                write(body); flush()
            }
        }
    } catch (_: java.io.IOException) { }

    /** The target of a GET, after the whole head was read: closing earlier would lose the answer. */
    private fun target(s: InputStream): String? {
        val head = StringBuilder()
        while (head.length < MAX_HEAD && !head.endsWith("\r\n\r\n")) { val b = s.read(); if (b < 0) return null; head.append(b.toChar()) }
        val p = head.lineSequence().first().trim().split(' ')
        return p.getOrNull(1)?.takeIf { p[0] == "GET" && it.startsWith("/") }
    }

    override fun close() { runCatching { socket.close() } }

    companion object {
        const val PATH = "/signed-in"
        private const val READ_MS = 15_000
        private const val MAX_HEAD = 16_384

        /** [port] 0 takes any free one. Null when the phone does not allow it. */
        fun open(port: Int = 0, path: String = PATH): Loopback? = try {
            Loopback(ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(InetAddress.getByAddress("localhost", byteArrayOf(127, 0, 0, 1)), port), 8) }, path)
        } catch (_: Exception) { null }
    }
}
