package app.caboose.mail

import android.annotation.SuppressLint
import java.net.Socket
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509ExtendedTrustManager
import kotlinx.serialization.Serializable

/** A certificate that nobody vouches for, as the server at [place], a host with its port, showed it. [changed]: another one was trusted there. */
@Serializable
data class OwnCert(val place: String, val print: String, val name: String = "", val changed: Boolean = false) {
    val host get() = place.substringBeforeLast(':')
    val title get() = if (changed) "The server's certificate has changed" else "This server has a certificate of its own"
    val line get() = if (changed) "$host shows another certificate than the one you trusted. That is normal after a renewal. If you changed nothing there, do not trust it."
        else "$host is in your own network, and nobody else vouches for it. Compare the fingerprint with the one on your server. Caboose then trusts exactly this certificate and asks again when it changes."
    /** What the row of a mailbox says. */
    val row get() = if (changed) "The server's certificate has changed." else "Look at the server's certificate before Caboose connects."
}

/** Mail servers at home and in a tailnet, whose certificates a person can trust one by one. Every other server needs one that the phone trusts. */
object HomeMail {
    const val ASK = "The mail server shows a certificate that you have not trusted yet. Open the mailbox in Connections to look at it."
    private val ends = listOf(".local", ".lan", ".home", ".internal", ".localdomain", ".home.arpa", ".fritz.box", ".ts.net")

    fun place(host: String, port: Int) = "${bare(host)}:$port"
    private fun bare(host: String) = host.trim().lowercase().removeSuffix(".").removeSurrounding("[", "]")

    /**
     * By the written address and never by what a name leads to: a foreign Wi-Fi could send the name of any mail service to an address nearby.
     * The iPhone has the same rule, see `home-certs.json`.
     */
    fun near(host: String): Boolean {
        val h = bare(host); val parts = h.split('.')
        if (h.contains(':')) return h == "::1" || Regex("f[cd][0-9a-f]{2}:.*|fe[89ab][0-9a-f]:.*").matches(h)
        if (parts.all { p -> p.isNotEmpty() && p.all { it in '0'..'9' } }) {
            val n = parts.map { it.toIntOrNull() ?: return false }
            if (n.size != 4 || n.any { it > 255 }) return false
            return n[0] == 10 || n[0] == 127 || n[0] == 172 && n[1] in 16..31 || n[0] == 192 && n[1] == 168 || n[0] == 169 && n[1] == 254 || n[0] == 100 && n[1] in 64..127
        }
        // A single word that begins with a digit can be a public address written as one number.
        return if (parts.size == 1) h.firstOrNull() in 'a'..'z' else ends.any { h.endsWith(it) && h.length > it.length }
    }

    fun print(c: X509Certificate): String = MessageDigest.getInstance("SHA-256").digest(c.encoded).joinToString(":") { "%02X".format(it) }

    /** A server often shows one certificate at both its ports, so a trusted one counts for its host. */
    fun trusts(certs: Map<String, String>, host: String, print: String) = certs.any { (at, p) -> p == print && at.substringBeforeLast(':') == bare(host) }

    fun trust(host: String, certs: Map<String, String>) = if (near(host)) HomeMailTrust { trusts(certs, host, it) } else null
}

/** Takes a certificate that the person trusted, and asks the phone about every other one. [own] is one that the phone turned down. */
@SuppressLint("CustomX509TrustManager")
class HomeMailTrust(private val trusted: (String) -> Boolean) : X509ExtendedTrustManager() {
    private val system = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(null as KeyStore?) }.trustManagers.filterIsInstance<X509ExtendedTrustManager>().first()
    var own: X509Certificate? = null; private set
    val factory: SSLSocketFactory get() = SSLContext.getInstance("TLS").apply { init(null, arrayOf(this@HomeMailTrust), null) }.socketFactory

    private fun server(chain: Array<out X509Certificate>, ask: () -> Unit) {
        if (trusted(HomeMail.print(chain[0]))) return
        try { ask() } catch (e: CertificateException) { own = chain[0]; throw e }
    }
    // With the socket or the engine the phone checks the name of the server too.
    override fun checkServerTrusted(chain: Array<out X509Certificate>, type: String, socket: Socket) = server(chain) { system.checkServerTrusted(chain, type, socket) }
    override fun checkServerTrusted(chain: Array<out X509Certificate>, type: String, engine: SSLEngine) = server(chain) { system.checkServerTrusted(chain, type, engine) }
    override fun checkServerTrusted(chain: Array<out X509Certificate>, type: String): Unit = throw CertificateException("No server is named.")
    override fun checkClientTrusted(chain: Array<out X509Certificate>, type: String, socket: Socket): Unit = throw CertificateException()
    override fun checkClientTrusted(chain: Array<out X509Certificate>, type: String, engine: SSLEngine): Unit = throw CertificateException()
    override fun checkClientTrusted(chain: Array<out X509Certificate>, type: String): Unit = throw CertificateException()
    override fun getAcceptedIssuers(): Array<X509Certificate> = system.acceptedIssuers
}
