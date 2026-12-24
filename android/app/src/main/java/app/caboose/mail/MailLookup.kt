package app.caboose.mail

import android.net.DnsResolver
import android.os.CancellationSignal
import app.caboose.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.coroutines.resume

data class SrvRecord(val host: String, val port: Int)

data class Autoconfig(
    val imapHost: String,
    val imapPort: Int,
    val smtpHost: String,
    val smtpPort: Int,
    val smtpStarttls: Boolean,
)

sealed interface LookupResult {
    data class Known(val provider: Provider, val fromRecords: Boolean = false) : LookupResult
    data class Microsoft(val fromRecords: Boolean = false) : LookupResult
    data class Unsupported(val service: UnsupportedService, val fromRecords: Boolean = false) : LookupResult
    data class Other(val provider: Provider) : LookupResult
}

/**
 * The question before the mail password of [address] goes to [hosts], which only the website or the DNS of its domain named. As with
 * [app.caboose.calendar.LoginHosts], a name below the domain is no exception. The shared cases are in `mail-host-ask.json`.
 */
data class MailAsk(val address: String, val hosts: List<String>) {
    val title get() = "Send your mail password to ${hosts.joinToString(" and ")}?"
    val line get() = if (hosts.size == 1) "${Providers.domain(address)} names this server for its mail. Caboose does not know it, so this may be another company. To read and send mail there, Caboose has to send it the password of $address."
        else "${Providers.domain(address)} names these servers for its mail. Caboose does not know them, so this may be another company. To read and send mail there, Caboose has to send them the password of $address."

    companion object {
        /** The hosts of [p] that the domain named: neither of a provider in the table nor the usual names that Caboose guesses. */
        fun named(p: Provider, domain: String): List<String> = listOf(p.imap, p.smtp).distinct()
            .filter { h -> h != "imap.$domain" && h != "smtp.$domain" && Providers.table.none { it.imap == h || it.smtp == h } }

        /** Null when the password goes to nobody the person did not type or agree to. [use]: the servers it is about to go to. */
        fun of(address: String, use: List<String>, named: Collection<String>, agreed: Collection<String>): MailAsk? =
            use.map { it.trim().lowercase() }.distinct().filter { it in named && it !in agreed }.ifEmpty { null }?.let { MailAsk(address.trim(), it) }
    }
}

/**
 * Finds mail servers for custom domains using the phone's DNS resolver (MX and SRV) and the domain's own
 * HTTPS autoconfig XML (https://wiki.mozilla.org/Thunderbird:Autoconfiguration:ConfigFileFormat).
 * Never sends the user's email address in autoconfig URLs and never uses third-party databases.
 */
object MailLookup {
    private const val TYPE_MX = 15
    private const val TYPE_SRV = 33
    private const val DNS_TIMEOUT_MS = 4_000L
    private const val MAX_AUTOCONFIG_BYTES = 65_536
    private val hostPattern = Regex("^[a-z0-9.-]{1,253}$")
    private val dnsExecutor = Executors.newCachedThreadPool()

    private fun validHost(h: String): Boolean =
        h.isNotEmpty() && !h.startsWith(".") && !h.endsWith(".") && !h.contains("..") && hostPattern.matches(h)

    private fun matchesSuffix(host: String, suffixes: Set<String>): Boolean {
        val h = host.lowercase()
        return suffixes.any { h == it || h.endsWith(".$it") }
    }

    /** Pure domain resolution from MX, SRV, and optional autoconfig XML. */
    fun resolve(
        domain: String,
        mx: List<String>,
        imap: List<SrvRecord>,
        smtps: List<SrvRecord>,
        smtp: List<SrvRecord>,
        autoconfigXml: String? = null,
    ): LookupResult {
        for (h in mx) {
            if (matchesSuffix(h, setOf("outlook.com"))) return LookupResult.Microsoft(fromRecords = true)
            Providers.unsupported.firstOrNull { matchesSuffix(h, it.takes) }?.let {
                return LookupResult.Unsupported(it, fromRecords = true)
            }
            Providers.table.firstOrNull { matchesSuffix(h, it.takes) }?.let {
                return LookupResult.Known(it, fromRecords = true)
            }
        }
        val cfg = autoconfigXml?.let(::parseAutoconfigXml)
        if (cfg != null && cfg.imapHost.equals("outlook.office365.com", ignoreCase = true)) {
            return LookupResult.Microsoft(fromRecords = true)
        }
        val srvIn = imap.firstOrNull()
        val srvOut = smtps.firstOrNull() ?: smtp.firstOrNull()
        val inHost = srvIn?.host ?: cfg?.imapHost ?: "imap.$domain"
        val inPort = srvIn?.port ?: cfg?.imapPort ?: 993
        val outHost: String
        val outPort: Int
        val outStarttls: Boolean
        if (srvOut != null) {
            outHost = srvOut.host
            outPort = srvOut.port
            outStarttls = srvOut.port == 587
        } else if (cfg != null) {
            outHost = cfg.smtpHost
            outPort = cfg.smtpPort
            outStarttls = cfg.smtpStarttls
        } else {
            outHost = "smtp.$domain"
            outPort = 465
            outStarttls = false
        }
        return LookupResult.Other(
            Provider(
                name = "Other",
                imap = inHost,
                smtp = outHost,
                smtpPort = outPort,
                starttls = outStarttls,
                domains = emptySet(),
                imapPort = inPort,
            ),
        )
    }

    /** Matches table first, else queries MX/SRV and HTTPS autoconfig for custom domains. */
    suspend fun find(address: String): LookupResult {
        val trimmed = address.trim()
        if (Providers.microsoft(trimmed)) return LookupResult.Microsoft(fromRecords = false)
        Providers.matchUnsupported(trimmed)?.let { return LookupResult.Unsupported(it, fromRecords = false) }
        Providers.match(trimmed)?.let { return LookupResult.Known(it, fromRecords = false) }
        val d = MailBuilder.host(Providers.domain(trimmed))
        val (mx, imap, smtps, smtp) = coroutineScope {
            val m = async { queryMx(d) }
            val i = async { querySrv("_imaps._tcp.$d") }
            val ss = async { querySrv("_submissions._tcp.$d") }
            val s = async { querySrv("_submission._tcp.$d") }
            Quad(m.await(), i.await(), ss.await(), s.await())
        }
        val pre = resolve(d, mx, imap, smtps, smtp)
        if (pre is LookupResult.Other && (imap.isEmpty() || (smtps.isEmpty() && smtp.isEmpty()))) {
            val xml = fetchAutoconfig(d)
            return resolve(d, mx, imap, smtps, smtp, xml)
        }
        return pre
    }

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

    /**
     * Parses Thunderbird autoconfig XML (https://wiki.mozilla.org/Thunderbird:Autoconfiguration:ConfigFileFormat).
     * Accepts only encrypted endpoints: SSL for IMAP; SSL or STARTTLS for SMTP. Rejects plain.
     */
    fun parseAutoconfigXml(xml: String): Autoconfig? = runCatching {
        val factory = DocumentBuilderFactory.newInstance().apply {
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            isExpandEntityReferences = false
        }
        val doc = factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
        fun firstText(parent: Element, tag: String): String {
            val list = parent.getElementsByTagName(tag)
            return if (list.length > 0) list.item(0).textContent.trim() else ""
        }
        var imap: Pair<String, Int>? = null
        val incoming = doc.getElementsByTagName("incomingServer")
        for (idx in 0 until incoming.length) {
            val el = incoming.item(idx) as? Element ?: continue
            if (!el.getAttribute("type").equals("imap", ignoreCase = true)) continue
            if (!firstText(el, "socketType").equals("SSL", ignoreCase = true)) continue
            val host = firstText(el, "hostname").lowercase()
            val port = firstText(el, "port").toIntOrNull() ?: continue
            if (port in 1..65_535 && validHost(host)) { imap = host to port; break }
        }
        var smtp: Triple<String, Int, Boolean>? = null
        val outgoing = doc.getElementsByTagName("outgoingServer")
        for (idx in 0 until outgoing.length) {
            val el = outgoing.item(idx) as? Element ?: continue
            if (!el.getAttribute("type").equals("smtp", ignoreCase = true)) continue
            val sock = firstText(el, "socketType").uppercase()
            if (sock != "SSL" && sock != "STARTTLS") continue
            val host = firstText(el, "hostname").lowercase()
            val port = firstText(el, "port").toIntOrNull() ?: continue
            if (port in 1..65_535 && validHost(host)) { smtp = Triple(host, port, sock == "STARTTLS"); break }
        }
        val i = imap ?: return@runCatching null
        val s = smtp ?: return@runCatching null
        Autoconfig(i.first, i.second, s.first, s.second, s.third)
    }.getOrNull()

    /**
     * Fetches autoconfig XML over HTTPS only (https://wiki.mozilla.org/Tb:Autoconfiguration).
     * Never sends the user's email address; checks only the domain.
     */
    suspend fun fetchAutoconfig(
        domain: String,
        urls: List<String>? = null,
        http: OkHttpClient = Http.client,
        allowLocalHttp: Boolean = false,
    ): String? = withContext(Dispatchers.IO) {
        val candidates = urls ?: listOf(
            "https://autoconfig.$domain/mail/config-v1.1.xml",
            "https://$domain/.well-known/autoconfig/mail/config-v1.1.xml",
        )
        val client = http.newBuilder()
            .callTimeout(4, TimeUnit.SECONDS)
            .followSslRedirects(false)
            .followRedirects(false)
            .build()
        for (url in candidates) {
            if (!isAllowedAutoconfigUrl(url, allowLocalHttp)) continue
            val xml = runCatching {
                val req = Request.Builder().url(url).header("Accept", "application/xml, text/xml").build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    if (!isAllowedAutoconfigUrl(resp.request.url.toString(), allowLocalHttp)) return@use null
                    val body = resp.body
                    if (body.contentLength() > MAX_AUTOCONFIG_BYTES) return@use null
                    val bytes = body.source().let { src ->
                        src.request(MAX_AUTOCONFIG_BYTES.toLong() + 1)
                        if (src.buffer.size > MAX_AUTOCONFIG_BYTES) return@use null
                        src.readByteString().utf8()
                    }
                    bytes.takeIf { parseAutoconfigXml(it) != null }
                }
            }.getOrNull()
            if (xml != null) return@withContext xml
        }
        null
    }

    private fun isAllowedAutoconfigUrl(raw: String, allowLocalHttp: Boolean): Boolean {
        val lower = raw.lowercase()
        if (lower.startsWith("https://")) return true
        return allowLocalHttp && (lower.startsWith("http://127.0.0.1:") || lower.startsWith("http://localhost:"))
    }

    private suspend fun queryMx(domain: String): List<String> {
        val pkt = rawDnsQuery(domain, TYPE_MX) ?: return emptyList()
        return parseDnsMx(pkt)
    }

    private suspend fun querySrv(name: String): List<SrvRecord> {
        val pkt = rawDnsQuery(name, TYPE_SRV) ?: return emptyList()
        return parseDnsSrv(pkt)
    }

    /** Where a domain says its calendars are (RFC 6764, `_caldavs`), as an https address. Blank when it says nothing. */
    suspend fun calendarServer(domain: String): String = querySrv("_caldavs._tcp.$domain").firstOrNull { validHost(it.host) }
        ?.let { "https://${it.host}" + if (it.port == 443) "" else ":${it.port}" }.orEmpty()

    private suspend fun rawDnsQuery(name: String, type: Int): ByteArray? = withTimeoutOrNull(DNS_TIMEOUT_MS) {
        suspendCancellableCoroutine { cont ->
            val signal = CancellationSignal()
            cont.invokeOnCancellation { signal.cancel() }
            runCatching {
                DnsResolver.getInstance().rawQuery(
                    null,
                    name,
                    DnsResolver.CLASS_IN,
                    type,
                    DnsResolver.FLAG_EMPTY,
                    dnsExecutor,
                    signal,
                    object : DnsResolver.Callback<ByteArray> {
                        override fun onAnswer(answer: ByteArray, rcode: Int) {
                            if (cont.isActive) cont.resume(if (rcode == 0) answer else null)
                        }
                        override fun onError(error: DnsResolver.DnsException) {
                            if (cont.isActive) cont.resume(null)
                        }
                    },
                )
            }.onFailure {
                if (cont.isActive) cont.resume(null)
            }
        }
    }

    // ---- RFC 1035 wire parser for MX (type 15) and SRV (type 33) answers ----

    fun parseDnsMx(packet: ByteArray): List<String> {
        val out = ArrayList<Pair<Int, String>>()
        forEachAnswer(packet) { type, rdOffset, rdLength ->
            if (type != TYPE_MX || rdLength < 3 || rdOffset + rdLength > packet.size) return@forEachAnswer
            val pref = u16(packet, rdOffset)
            val (host, _) = readDnsName(packet, rdOffset + 2) ?: return@forEachAnswer
            if (host.isNotEmpty()) out += pref to host
        }
        return out.sortedBy { it.first }.map { it.second }
    }

    fun parseDnsSrv(packet: ByteArray): List<SrvRecord> {
        val out = ArrayList<Pair<Int, SrvRecord>>()
        forEachAnswer(packet) { type, rdOffset, rdLength ->
            if (type != TYPE_SRV || rdLength < 7 || rdOffset + rdLength > packet.size) return@forEachAnswer
            val prio = u16(packet, rdOffset)
            val port = u16(packet, rdOffset + 4)
            val (host, _) = readDnsName(packet, rdOffset + 6) ?: return@forEachAnswer
            if (host.isNotEmpty() && port in 1..65_535) out += prio to SrvRecord(host, port)
        }
        return out.sortedBy { it.first }.map { it.second }
    }

    private fun forEachAnswer(packet: ByteArray, block: (type: Int, rdOffset: Int, rdLength: Int) -> Unit) {
        if (packet.size < 12) return
        val qdCount = u16(packet, 4)
        val anCount = u16(packet, 6)
        var pos = 12
        repeat(qdCount) {
            pos = readDnsName(packet, pos)?.second ?: return
            if (pos + 4 > packet.size) return
            pos += 4
        }
        repeat(anCount) {
            pos = readDnsName(packet, pos)?.second ?: return
            if (pos + 10 > packet.size) return
            val type = u16(packet, pos)
            val rdLength = u16(packet, pos + 8)
            val rdOffset = pos + 10
            if (rdOffset + rdLength > packet.size) return
            block(type, rdOffset, rdLength)
            pos = rdOffset + rdLength
        }
    }

    private fun readDnsName(packet: ByteArray, start: Int): Pair<String, Int>? {
        var pos = start
        var endPos = -1
        val labels = ArrayList<String>()
        var jumps = 0
        while (pos < packet.size) {
            val len = packet[pos].toInt() and 0xFF
            if (len == 0) {
                if (endPos < 0) endPos = pos + 1
                return labels.joinToString(".").lowercase() to endPos
            }
            if ((len and 0xC0) == 0xC0) {
                if (pos + 1 >= packet.size || ++jumps > 16) return null
                val ptr = ((len and 0x3F) shl 8) or (packet[pos + 1].toInt() and 0xFF)
                if (ptr >= packet.size) return null
                if (endPos < 0) endPos = pos + 2
                pos = ptr
                continue
            }
            if ((len and 0xC0) != 0 || pos + 1 + len > packet.size) return null
            labels += String(packet, pos + 1, len, Charsets.UTF_8)
            pos += 1 + len
        }
        return null
    }

    private fun u16(packet: ByteArray, offset: Int): Int =
        ((packet[offset].toInt() and 0xFF) shl 8) or (packet[offset + 1].toInt() and 0xFF)
}
