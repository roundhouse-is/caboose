package app.caboose.mail

import java.io.BufferedInputStream
import java.io.EOFException
import java.io.IOException
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** Why a mail connection failed, in the terms the lamp table uses. */
/** [SignInAgain] is an OAuth account whose token or refresh was ended: the lamp shows SIGN IN and rules stay. [Unsure] is a mail that may have gone out. */
enum class Fault { PasswordRefused, AppPasswordsOff, Cert, Offline, Slow, Other, SignInAgain, NeedsAppPassword, Unsure }

/** [message] never carries an address, a subject or a secret. */
class MailException(val fault: Fault, message: String) : IOException(message)

object Faults {
    private val throttle = Regex("(?i)(\\[LIMIT\\]|too many|throttl|rate.?limit|try again later|\\[UNAVAILABLE\\]|temporar)")
    /** What Google says to the normal password of an account that could use an app password. */
    private val normalPassword = Regex("(?i)(application-specific password|app password)")
    private val closed = Regex("(?i)(less secure|\\[WEBALERT|web login required|not enabled for imap)")

    /** What an IMAP or SMTP refusal means. [text] is the server's words and is not kept. */
    fun refusal(text: String): MailException = when {
        throttle.containsMatchIn(text) -> MailException(Fault.Slow, "The mail server asked Caboose to slow down.")
        normalPassword.containsMatchIn(text) -> MailException(Fault.NeedsAppPassword, "That is your normal password. This account needs an app password, made for Caboose only.")
        closed.containsMatchIn(text) -> MailException(Fault.AppPasswordsOff, "This account does not let mail apps in with an app password. In an organisation, an administrator can allow it.")
        else -> MailException(Fault.PasswordRefused, "The mail server refused the password. It may have been revoked.")
    }

    /** The text of a mail was on its way and the server never said what became of it. */
    fun unsure() = MailException(Fault.Unsure, "The connection ended while the mail was being sent. It may have gone out. Look in Sent before you send it again.")

    /** A refused XOAUTH2 login. A fresh token that is refused means the sign-in ended, never a password. */
    fun oauthRefusal(text: String): MailException =
        if (throttle.containsMatchIn(text)) MailException(Fault.Slow, "The mail server asked Caboose to slow down.")
        else MailException(Fault.SignInAgain, "The mail server ended this sign-in. Sign in again.")

    fun classify(t: Throwable): MailException = when {
        t is MailException -> t
        t is SSLHandshakeException || t is SSLPeerUnverifiedException || generateSequence(t) { it.cause }.any { it is java.security.cert.CertificateException } ->
            MailException(Fault.Cert, "The server's certificate did not check out. Caboose will not connect.")
        t is SSLException -> MailException(Fault.Cert, "The secure connection could not be made. Caboose will not connect.")
        t is UnknownHostException || t is SocketTimeoutException || t is java.net.ConnectException || t is java.net.NoRouteToHostException || t is EOFException ->
            MailException(Fault.Offline, "No connection. Rules resume when it returns.")
        else -> MailException(Fault.Other, "The mail connection failed.")
    }
}

/** A line and byte stream to a mail server. Small on purpose, so protocol code is tested against a script. */
interface Wire : AutoCloseable {
    /** One line without its end, or [EOFException]. */
    fun readLine(): String
    fun readBytes(n: Int): ByteArray
    fun write(b: ByteArray)
    /** The longest a read may block. IDLE waits far longer than a command does. */
    fun timeout(ms: Int) {}
}

fun Wire.writeLine(s: String) = write((s + "\r\n").toByteArray(Charsets.UTF_8))

class SocketWire(private val socket: Socket) : Wire {
    private val input = BufferedInputStream(socket.getInputStream())
    private val output = socket.getOutputStream()

    override fun readLine(): String {
        val sb = StringBuilder()
        while (true) {
            val c = input.read()
            if (c < 0) { if (sb.isEmpty()) throw EOFException("Closed"); break }
            if (c == '\n'.code) break
            if (c != '\r'.code) sb.append(c.toChar())
            if (sb.length > 100_000) throw IOException("Line too long")
        }
        return sb.toString()
    }

    override fun readBytes(n: Int): ByteArray {
        val out = ByteArray(n); var got = 0
        while (got < n) { val r = input.read(out, got, n - got); if (r < 0) throw EOFException("Closed"); got += r }
        return out
    }

    override fun write(b: ByteArray) { output.write(b); output.flush() }
    override fun timeout(ms: Int) { socket.soTimeout = ms }
    override fun close() { runCatching { socket.close() } }
}

object Transport {
    private const val CONNECT_MS = 15_000
    private const val READ_MS = 30_000

    /** Implicit TLS. The certificate chain and the host name are both checked, and there is no way around either. */
    fun tls(host: String, port: Int, factory: SSLSocketFactory = SSLSocketFactory.getDefault() as SSLSocketFactory): SocketWire {
        val plain = Socket()
        try {
            plain.connect(java.net.InetSocketAddress(host, port), CONNECT_MS)
            plain.soTimeout = READ_MS
            return SocketWire(upgrade(plain, host, port, factory))
        } catch (e: Exception) { runCatching { plain.close() }; throw Faults.classify(e) }
    }

    fun plain(host: String, port: Int): Pair<Socket, SocketWire> {
        val s = Socket()
        try { s.connect(java.net.InetSocketAddress(host, port), CONNECT_MS); s.soTimeout = READ_MS; return s to SocketWire(s) }
        catch (e: Exception) { runCatching { s.close() }; throw Faults.classify(e) }
    }

    fun upgrade(socket: Socket, host: String, port: Int, factory: SSLSocketFactory = SSLSocketFactory.getDefault() as SSLSocketFactory): SSLSocket {
        val ssl = factory.createSocket(socket, host, port, true) as SSLSocket
        ssl.sslParameters = ssl.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
        ssl.soTimeout = READ_MS
        ssl.startHandshake()
        return ssl
    }
}
