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
/**
 * [SignInAgain] is an OAuth account whose token or refresh was ended: the lamp shows SIGN IN and rules stay. [Unsure] is a mail that may have gone out.
 * [RefusedOnce] is a stored sign-in that was refused and gets a second try, see [MailDoor]. [Locked] is a record this phone cannot open just now, and
 * [NotConnected] one that is gone, off or can never be opened again. [NoSearch] is a search that the server would not do. The last three are never stored.
 */
enum class Fault {
    PasswordRefused, AppPasswordsOff, Cert, Offline, Slow, Other, SignInAgain, NeedsAppPassword, Unsure, RefusedOnce, Locked, NotConnected, NoSearch;

    /** The server said no to the sign-in itself. */
    val refused get() = this == PasswordRefused || this == AppPasswordsOff || this == NeedsAppPassword || this == SignInAgain
    /** It says nothing about how the mailbox is. */
    val passing get() = this == Locked || this == NotConnected || this == NoSearch
}

/** [message] never carries an address, a subject or a secret. [cert] is one that the person may trust. */
class MailException(val fault: Fault, message: String, val cert: OwnCert? = null) : IOException(message)

object Faults {
    private val throttle = Regex("(?i)(\\[LIMIT\\]|too many|throttl|rate.?limit|try again later|\\[UNAVAILABLE\\]|temporar)")
    /** What Google says to the normal password of an account that could use an app password. */
    private val normalPassword = Regex("(?i)(application-specific password|app password)")
    private val closed = Regex("(?i)(less secure|\\[WEBALERT|web login required|not enabled for imap)")

    /** RFC 5530 and what the large services add. The code of an answer says more than its words, which can be in any language. */
    private val code = Regex("\\[([A-Za-z]+)[\\] ]")
    private val busy = setOf("LIMIT", "INUSE", "THROTTLED", "OVERQUOTA")
    private val later = setOf("UNAVAILABLE", "SERVERBUG", "CONTACTADMIN", "PRIVACYREQUIRED")
    private val denied = setOf("AUTHENTICATIONFAILED", "AUTHORIZATIONFAILED", "EXPIRED")
    private fun code(text: String) = code.find(text)?.groupValues?.get(1)?.uppercase().orEmpty()

    private fun slow() = MailException(Fault.Slow, "The mail server asked Caboose to slow down.")
    /** Debug builds only. A code that is not known may be anything the server wrote, so it is not kept. */
    private fun note(command: String, code: String) {
        if (app.caboose.BuildConfig.DEBUG) android.util.Log.d("CabooseMail", "$command no, code ${if (code in busy || code in later || code in denied || code == "ALERT") code else if (code.isEmpty()) "none" else "other"}")
    }

    /** A no to a [command] of somebody who is signed in, or to the greeting. It says nothing about the password. */
    fun no(command: String, text: String): MailException {
        val c = code(text); note(command, c)
        return if (c in busy || c.isEmpty() && throttle.containsMatchIn(text)) slow() else MailException(Fault.Other, "The mail server could not do that just now.")
    }

    /** A no to a search. It is about this search and not about the mailbox, so it is never stored. [letters]: the server does not take the letters. */
    fun search(text: String, letters: Boolean): MailException = no("SEARCH", text).let {
        if (it.fault == Fault.Slow || code(text) in later) it
        else MailException(Fault.NoSearch, if (letters) "This mailbox cannot search for words with letters such as ü or é." else "The mail search did not work.")
    }

    /** A no to a sign-in. Null when the code says that it was not about the password. */
    private fun notNow(text: String): MailException? {
        val c = code(text); note("sign-in", c)
        return if (c in busy) slow() else if (c in later) MailException(Fault.Other, "The mail server does not let Caboose in just now.") else null
    }

    fun login(text: String): MailException = notNow(text) ?: if (code(text) in denied) denial(text) else refusal(text)
    fun oauthLogin(text: String): MailException = notNow(text) ?: if (code(text) in denied) ended() else oauthRefusal(text)

    /** The password was on its way when the line was cut. That is no answer, and a server that does it is not asked again at once. */
    fun cut(e: java.io.IOException): MailException = e as? MailException ?: MailException(Fault.Other, "The mail server ended the connection during the sign-in.")

    /** What the words of a refused sign-in mean, over IMAP without a code or over SMTP. [text] is not kept. */
    fun refusal(text: String): MailException = if (throttle.containsMatchIn(text)) slow() else denial(text)

    private fun denial(text: String): MailException = when {
        normalPassword.containsMatchIn(text) -> MailException(Fault.NeedsAppPassword, "That is your normal password. This account needs an app password, made for Caboose only.")
        closed.containsMatchIn(text) -> MailException(Fault.AppPasswordsOff, "This account does not let mail apps in with an app password. In an organisation, an administrator can allow it.")
        else -> MailException(Fault.PasswordRefused, "The mail server refused the password. It may have been revoked.")
    }

    /** The text of a mail was on its way and the server never said what became of it. */
    fun unsure() = MailException(Fault.Unsure, "The connection ended while the mail was being sent. It may have gone out. Look in Sent before you send it again.")

    /** A refused XOAUTH2 login. A fresh token that is refused means the sign-in ended, never a password. */
    fun oauthRefusal(text: String): MailException =
        if (throttle.containsMatchIn(text)) slow() else ended()
    private fun ended() = MailException(Fault.SignInAgain, "The mail server ended this sign-in. Sign in again.")

    const val DID_NOT_ANSWER = "The mail server of this account did not answer."
    const val NO_NETWORK = "This phone has no network connection."

    @Volatile private var system: android.net.ConnectivityManager? = null
    /** Once, with the app: whether the phone has a network is asked of the system when a server did not answer, and never kept. */
    fun attach(ctx: android.content.Context) { system = ctx.applicationContext.getSystemService(android.net.ConnectivityManager::class.java) }
    internal fun detach() { system = null }
    private fun asked(): Boolean = system?.let { it.activeNetwork != null } ?: true
    /** Whether the phone has a network now. A test sets it. */
    internal var online: () -> Boolean = { asked() }

    /** A server that did not answer, as [line] says. Only a phone that has no network now is told as one, wherever the fault is shown. */
    fun offline(line: String = DID_NOT_ANSWER) = MailException(Fault.Offline, if (online()) line else NO_NETWORK)

    /** What setting up a mailbox says when a connection fails, without saving it. */
    fun setupFault(e: MailException): String = if (e.fault == Fault.Offline) "${if (online()) DID_NOT_ANSWER else NO_NETWORK} Nothing was saved." else e.message.orEmpty()

    fun classify(t: Throwable): MailException = when {
        t is MailException -> t
        t is SSLHandshakeException || t is SSLPeerUnverifiedException || generateSequence(t) { it.cause }.any { it is java.security.cert.CertificateException } ->
            MailException(Fault.Cert, "The server's certificate did not check out. Caboose will not connect.")
        t is SSLException -> MailException(Fault.Cert, "The secure connection could not be made. Caboose will not connect.")
        t is UnknownHostException || t is SocketTimeoutException || t is java.net.ConnectException || t is java.net.NoRouteToHostException || t is EOFException ->
            offline()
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

    /** Implicit TLS. The certificate chain and the host name are both checked, and there is no way around either but [certs], see [HomeMail]. */
    fun tls(host: String, port: Int, certs: Map<String, String> = emptyMap()): SocketWire {
        val plain = Socket()
        try {
            plain.connect(java.net.InetSocketAddress(host, port), CONNECT_MS)
            plain.soTimeout = READ_MS
            return SocketWire(upgrade(plain, host, port, certs))
        } catch (e: Exception) { runCatching { plain.close() }; throw Faults.classify(e) }
    }

    fun plain(host: String, port: Int): Pair<Socket, SocketWire> {
        val s = Socket()
        try { s.connect(java.net.InetSocketAddress(host, port), CONNECT_MS); s.soTimeout = READ_MS; return s to SocketWire(s) }
        catch (e: Exception) { runCatching { s.close() }; throw Faults.classify(e) }
    }

    fun upgrade(socket: Socket, host: String, port: Int, certs: Map<String, String> = emptyMap()): SSLSocket {
        val home = HomeMail.trust(host, certs)
        val ssl = (home?.factory ?: SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(socket, host, port, true) as SSLSocket
        ssl.sslParameters = ssl.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
        ssl.soTimeout = READ_MS
        try { ssl.startHandshake() } catch (e: IOException) {
            val own = home?.own ?: throw e
            val at = HomeMail.place(host, port)
            val name = Regex("CN=([^,]+)").find(own.subjectX500Principal.name)?.groupValues?.get(1).orEmpty().filterNot(Char::isISOControl).take(80)
            throw MailException(Fault.Cert, HomeMail.ASK, OwnCert(at, HomeMail.print(own), name, at in certs))
        }
        return ssl
    }
}
