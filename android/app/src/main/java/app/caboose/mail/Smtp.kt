package app.caboose.mail

import app.caboose.data.nfc
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Base64

/** Outgoing mail: plain text, no attachments, at most 50 recipients and 20000 characters. */
object MailBuilder {
    const val MAX_RECIPIENTS = 50
    const val MAX_BODY = 20_000
    private val addr = Regex("^[A-Za-z0-9._%+'-]+@[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+$")

    fun validAddress(a: String) = addr.matches(wire(a.trim()))

    /** [a] as it goes over the wire: a domain with letters outside ASCII in its xn-- form. The part before the "@" stays as it is. */
    fun wire(a: String): String = if ('@' !in a) a else a.substringBeforeLast('@') + "@" + host(a.substringAfterLast('@'))

    /** Only letters, digits, hyphens and dots are turned, so that nothing else of an address is lost on the way. */
    fun host(d: String): String =
        if (d.all { it.code < 128 } || !d.all { it.isLetterOrDigit() || it == '-' || it == '.' || it.category == CharCategory.NON_SPACING_MARK }) d
        else "https://${d.nfc()}".toHttpUrlOrNull()?.host ?: d

    /**
     * The addresses of [raw] as a person reads them before a mail goes: a domain that mixes letters that look alike, such as a Cyrillic "а"
     * in a Latin name, in its xn-- form.
     */
    fun shown(raw: String): String =
        if (raw.all { it.code < 128 }) raw else raw.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ") { a -> if (a.substringAfterLast('@').split('.').any(::mixes)) wire(a) else a }
    /** Latin, Greek, Cyrillic, Armenian or Cherokee letters beside letters of another script. */
    private fun mixes(label: String): Boolean {
        val scripts = label.codePoints().filter(Character::isLetter).toArray().map { Character.UnicodeScript.of(it) }.toSet()
        return scripts.size > 1 && scripts.any { it in alike }
    }
    private val alike = setOf(Character.UnicodeScript.LATIN, Character.UnicodeScript.GREEK, Character.UnicodeScript.CYRILLIC, Character.UnicodeScript.ARMENIAN, Character.UnicodeScript.CHEROKEE)

    /** Addresses from a comma list, checked. Anything else is an error, so a header can never be injected through them. */
    fun recipients(raw: String): List<String> {
        val list = raw.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
        if (list.isEmpty()) throw MailException(Fault.Other, "There is no recipient.")
        if (list.size > MAX_RECIPIENTS) throw MailException(Fault.Other, "At most $MAX_RECIPIENTS recipients.")
        list.firstOrNull { !validAddress(it) }?.let { throw MailException(Fault.Other, "That is not an email address.") }
        return list
    }

    private fun oneLine(s: String) = s.replace(Regex("[\\r\\n\\u0000]+"), " ").trim()

    fun encodeHeader(v: String): String {
        val t = oneLine(v)
        if (t.all { it.code in 32..126 }) return t
        val words = ArrayList<String>(); val cur = StringBuilder()
        for (cp in t.codePoints().toArray()) {
            val ch = String(Character.toChars(cp))
            if (cur.toString().toByteArray().size + ch.toByteArray().size > 42) { words += cur.toString(); cur.clear() }
            cur.append(ch)
        }
        if (cur.isNotEmpty()) words += cur.toString()
        return words.joinToString("\r\n ") { "=?UTF-8?B?" + Base64.getEncoder().encodeToString(it.toByteArray()) + "?=" }
    }

    /** Addresses of one header, on a new line where the next one would pass 78 characters. A line of a mail ends at 998. */
    private fun fold(all: List<String>): String {
        val lines = mutableListOf(all.first())
        for (a in all.drop(1)) if (lines.last().length + a.length > 70) { lines[lines.lastIndex] += ","; lines += a } else lines[lines.lastIndex] += ", $a"
        return lines.joinToString("\r\n ")
    }

    fun build(from: String, to: List<String>, subject: String, body: String, messageId: String, dateMs: Long, inReplyTo: String = "", references: String = ""): ByteArray {
        if (!validAddress(from)) throw MailException(Fault.Other, "The sender address is not valid.")
        if (body.length > MAX_BODY) throw MailException(Fault.Other, "The message is longer than $MAX_BODY characters.")
        val date = java.time.ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(dateMs), java.time.ZoneOffset.UTC).format(java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
        val h = StringBuilder()
        h.append("From: ").append(wire(from)).append("\r\n")
        h.append("To: ").append(fold(to.map(::wire))).append("\r\n")
        h.append("Subject: ").append(encodeHeader(subject)).append("\r\n")
        h.append("Date: ").append(date).append("\r\n")
        h.append("Message-ID: ").append(oneLine(messageId)).append("\r\n")
        if (inReplyTo.isNotBlank()) h.append("In-Reply-To: ").append(oneLine(inReplyTo)).append("\r\n")
        if (references.isNotBlank()) h.append("References: ").append(oneLine(references)).append("\r\n")
        h.append("MIME-Version: 1.0\r\nContent-Type: text/plain; charset=UTF-8\r\nContent-Transfer-Encoding: base64\r\n\r\n")
        val b64 = Base64.getMimeEncoder(76, "\r\n".toByteArray()).encodeToString(body.replace("\r\n", "\n").replace("\n", "\r\n").toByteArray())
        return (h.toString() + b64 + "\r\n").toByteArray(Charsets.ISO_8859_1)
    }

    fun messageId(from: String, rnd: String = java.util.UUID.randomUUID().toString()) = "<$rnd@${host(from.substringAfterLast('@'))}>"

    /** A mailto address for a mail app. Encoded, so the text cannot add headers. */
    fun mailto(to: List<String>, subject: String, body: String): String =
        "mailto:" + to.joinToString(",") { java.net.URLEncoder.encode(it, "UTF-8").replace("%40", "@") } +
            "?subject=" + java.net.URLEncoder.encode(oneLine(subject), "UTF-8").replace("+", "%20") +
            "&body=" + java.net.URLEncoder.encode(body, "UTF-8").replace("+", "%20")
}

/** SMTP submission with AUTH PLAIN or LOGIN. TLS is implicit (465) or required through STARTTLS (587): nothing is sent in the clear. */
class SmtpClient(private var wire: Wire, private val startTls: (() -> Wire)? = null) {
    private class Reply(val code: Int, val lines: List<String>)

    private fun reply(): Reply {
        val lines = ArrayList<String>(); var code: Int
        while (true) {
            val l = wire.readLine()
            code = l.take(3).toIntOrNull() ?: throw MailException(Fault.Other, "The mail server answered in a way Caboose does not understand.")
            lines += l.drop(4)
            if (l.length < 4 || l[3] != '-') break
        }
        return Reply(code, lines)
    }

    private fun expect(r: Reply, vararg ok: Int) {
        if (r.code in ok) return
        if (r.code == 535 || r.code == 534 || r.code == 530) throw Faults.refusal(r.lines.joinToString(" ").ifBlank { "authentication failed" })
        if (r.code == 421 || r.code == 450 || r.code == 451 || r.code == 452) throw MailException(Fault.Slow, "The mail server asked Caboose to slow down.")
        throw MailException(Fault.Other, "The mail server refused the message (${r.code}).")
    }

    fun close() { runCatching { wire.close() } }

    private fun say(s: String): Reply { wire.writeLine(s); return reply() }

    private fun greet(clientName: String): Reply {
        expect(reply(), 220)
        val ehlo = say("EHLO $clientName"); expect(ehlo, 250)
        if (startTls == null) return ehlo
        expect(say("STARTTLS"), 220)
        wire = startTls.invoke()
        return say("EHLO $clientName").also { expect(it, 250) }
    }

    /** With [oauth] the "password" is an access token and the login is AUTH XOAUTH2. */
    fun send(clientName: String, user: String, pass: String, from: String, to: List<String>, message: ByteArray, oauth: Boolean = false) {
        val ehlo = greet(clientName)
        val caps = ehlo.lines.joinToString(" ").uppercase()
        val b64 = Base64.getEncoder()
        if (oauth) {
            if (!caps.contains("XOAUTH2")) throw MailException(Fault.Other, "This mail server has no sign-in for sending.")
            val r = say("AUTH XOAUTH2 " + ImapClient.xoauth2(user, pass))
            if (r.code == 334) { say(""); throw Faults.oauthRefusal("authentication failed") }
            if (r.code != 235) { if (r.code == 535 || r.code == 534 || r.code == 530) throw Faults.oauthRefusal("authentication failed"); expect(r, 235) }
        } else if (caps.contains("AUTH") && caps.contains("PLAIN")) expect(say("AUTH PLAIN " + b64.encodeToString("\u0000$user\u0000$pass".toByteArray())), 235)
        else {
            expect(say("AUTH LOGIN"), 334)
            expect(say(b64.encodeToString(user.toByteArray())), 334)
            expect(say(b64.encodeToString(pass.toByteArray())), 235)
        }
        expect(say("MAIL FROM:<${MailBuilder.wire(from)}>"), 250)
        to.forEach { expect(say("RCPT TO:<${MailBuilder.wire(it)}>"), 250, 251) }
        expect(say("DATA"), 354)
        // From here on only an answer of the server says whether it has the mail.
        val end = try { wire.write(dotStuff(message)); reply() } catch (_: java.io.IOException) { throw Faults.unsure() }
        expect(end, 250)
        runCatching { say("QUIT") }
    }

    companion object {
        /** Lines that begin with a dot get another one, then the end marker. */
        fun dotStuff(m: ByteArray): ByteArray {
            val s = String(m, Charsets.ISO_8859_1).replace("\r\n.", "\r\n..").let { if (it.startsWith(".")) ".$it" else it }
            return (s.trimEnd('\r', '\n') + "\r\n.\r\n").toByteArray(Charsets.ISO_8859_1)
        }

        fun open(a: MailAccount): SmtpClient {
            if (!a.smtpStarttls) return SmtpClient(Transport.tls(a.smtpHost, a.smtpPort, a.certs))
            val (sock, w) = Transport.plain(a.smtpHost, a.smtpPort)
            return SmtpClient(w) { SocketWire(Transport.upgrade(sock, a.smtpHost, a.smtpPort, a.certs)) }
        }

        /** Throws only when a server at home shows a certificate that is not trusted yet, so that this is asked before the first mail. */
        fun look(a: MailAccount) {
            if (!HomeMail.near(a.smtpHost)) return
            var c: SmtpClient? = null
            try { c = open(a); c.greet("localhost") } catch (e: java.io.IOException) { if ((e as? MailException)?.cert != null) throw e } finally { c?.close() }
        }
    }
}
