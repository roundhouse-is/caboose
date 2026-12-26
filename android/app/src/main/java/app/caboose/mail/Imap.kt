package app.caboose.mail

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

data class Mailbox(val exists: Int, val uidValidity: Long, val uidNext: Long)
data class Folder(val name: String, val flags: String)
data class Fetched(val uid: Long, val flags: String, val internalMs: Long, val data: ByteArray)

/**
 * A command as it goes over the line. A quoted string may hold only 7-bit characters (RFC 3501), so one with other letters goes as a literal: its
 * length in bytes, the word of the server to go on, and then the bytes. The rest of the app writes every string quoted and does not have to know.
 */
object ImapLine {
    /** What is sent at once, each but the first after the server said to go on. */
    fun parts(command: String): List<String> {
        val out = ArrayList<String>(); val now = StringBuilder(); var i = 0
        while (i < command.length) {
            if (command[i] != '"') { now.append(command[i++]); continue }
            val plain = StringBuilder(); val from = i++
            while (i < command.length && command[i] != '"') { if (command[i] == '\\' && i + 1 < command.length) i++; plain.append(command[i++]) }
            i++
            if (plain.all { it.code < 128 }) now.append(command, from, minOf(i, command.length))
            else { out += now.append("{${plain.toString().toByteArray().size}}").toString(); now.clear().append(plain) }
        }
        return out + now.toString()
    }

    /** The name of a folder as a server knows it. LIST gives names in this form already; other letters go in the modified UTF-7 of RFC 3501. */
    fun folder(name: String): String {
        if (name.all { it.code < 128 }) return name
        return Regex("&|[^\\u0020-\\u007e]+").replace(name) {
            if (it.value == "&") "&-" else "&" + java.util.Base64.getEncoder().withoutPadding().encodeToString(it.value.toByteArray(Charsets.UTF_16BE)).replace('/', ',') + "-"
        }
    }
}

/** IMAP search terms built from the tool's arguments. Strings are quoted and stripped of line breaks, so an argument cannot add a command. */
object ImapSearch {
    private val day = DateTimeFormatter.ofPattern("dd-MMM-yyyy", Locale.ENGLISH)
    const val UTF8 = "CHARSET UTF-8 "
    /** The days of a search, and before them each quoted string, so that words such as "SINCE 2020" in one are left alone. */
    private val window = Regex("\"(?:[^\"\\\\]|\\\\.)*\"|\\s*\\b(?:SINCE|BEFORE) \\S+")
    /** Letters that can be written in two ways, as ü, go in the short one that nearly all mails use. */
    private fun word(s: String) = quote(java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFC))

    fun quote(s: String): String {
        val t = s.replace("\r", " ").replace("\n", " ").replace("\u0000", "")
        return "\"" + t.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    }

    fun date(iso: String): String = LocalDate.parse(iso.trim().take(10)).format(day)

    fun build(from: String = "", to: String = "", subject: String = "", text: String = "", after: String = "", before: String = "", unread: Boolean = false, attachment: Boolean = false, /** Each has to be somewhere in the mail, its head included. */ words: List<String> = emptyList(), /** One of them is enough. */ any: List<String> = emptyList()): String {
        val parts = ArrayList<String>()
        if (from.isNotBlank()) parts += "FROM ${word(from)}"
        if (to.isNotBlank()) parts += "TO ${word(to)}"
        if (subject.isNotBlank()) parts += "SUBJECT ${word(subject)}"
        if (text.isNotBlank()) parts += "TEXT ${word(text)}"
        words.forEach { parts += "TEXT ${word(it)}" }
        if (any.isNotEmpty()) parts += anyOf(any.map { "TEXT ${word(it)}" })
        if (after.isNotBlank()) parts += "SINCE ${date(after)}"
        if (before.isNotBlank()) parts += "BEFORE ${date(before)}"
        if (unread) parts += "UNSEEN"
        if (attachment) parts += "HEADER Content-Type \"multipart/mixed\""
        val all = parts.ifEmpty { listOf("ALL") }.joinToString(" ")
        val ascii = all.all { it.code < 128 }
        return if (ascii) all else "CHARSET UTF-8 $all"
    }

    fun split(text: String): List<String> = text.split(Regex("[\\s,;]+")).map { it.trim('"', '.') }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }

    /** The single words of a subject and a text, to look for them one by one. A name often stands in the sender and not in the subject. Empty when that is no wider search. */
    fun words(subject: String, text: String): List<String> = split("$subject $text")
        .let { l -> if (subject.isBlank() && l.size < 2) emptyList() else l }

    /** The searches that find a [sender]'s mails: by From, by To, and by its words, which a mail forwarded by somebody else holds in its text. */
    fun forSender(sender: String, since: String = ""): List<String> = listOf(build(from = sender, after = since), build(to = sender, after = since), build(text = sender, after = since))

    /** Full criteria from several terms joined by OR, with the common window kept once. */
    fun orCriteria(criteria: List<String>): String {
        val clean = criteria.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (clean.size <= 1) return clean.firstOrNull() ?: "ALL"
        val days = window.findAll(clean.joinToString(" ")).map { it.value.trim() }.filter { !it.startsWith('"') }.distinct().toList()
        val keys = clean.map { c ->
            window.replace(c.removePrefix("CHARSET UTF-8 ")) { if (it.value.startsWith('"')) it.value else "" }.trim().ifEmpty { "ALL" }
        }.distinct()
        val head = keys.drop(1).fold(keys[0]) { acc, k -> "OR ($acc) ($k)" }
        val all = (listOf(head) + days).joinToString(" ")
        return if (all.all { it.code < 128 }) all else "CHARSET UTF-8 $all"
    }

    /** Multiple text terms joined by OR, with the window as SINCE. Empty terms fall back to ALL. */
    fun any(terms: List<String>, since: String = ""): String {
        val clean = terms.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.map { "TEXT ${word(it)}" }
        val window = if (since.isNotBlank()) "SINCE ${date(since)}" else ""
        val head = when {
            clean.isEmpty() -> "ALL"
            clean.size == 1 -> clean[0]
            else -> clean.drop(1).fold(clean[0]) { acc, t -> "OR $acc $t" }
        }
        val all = listOf(head, window).filter { it.isNotEmpty() }.joinToString(" ")
        return if (all.all { it.code < 128 }) all else "CHARSET UTF-8 $all"
    }

    /** One key that is true when any of [keys] is. Halved again and again, so that many keys do not nest deep in the server. */
    fun anyOf(keys: List<String>): String = if (keys.size == 1) keys[0] else keys.chunked((keys.size + 1) / 2).let { (a, b) -> "OR ${anyOf(a)} ${anyOf(b)}" }

    /**
     * The mails of the conversations that [ids] belong to. An answer from another mail program may name none of them, so with [subjects] also
     * those with one of these words since its day, from [by] when that is given. Never a draft.
     */
    fun talk(ids: List<String>, subjects: List<Pair<String, String>> = emptyList(), by: String = ""): String {
        val keys = ids.flatMap { quote(it).let { q -> listOf("HEADER Message-ID $q", "HEADER References $q", "HEADER In-Reply-To $q") } } +
            subjects.map { (s, day) -> "(" + (if (by.isEmpty()) "" else "FROM ${quote(by)} ") + "SUBJECT ${word(s)} SINCE ${date(day)})" }
        val all = "UNDRAFT " + anyOf(keys)
        return if (all.all { it.code < 128 }) all else "$UTF8$all"
    }

    /** Messages that answer [messageId]: they name it in In-Reply-To or References. */
    fun byId(messageId: String): String = "HEADER Message-ID ${quote(messageId)}"
    fun replies(messageId: String): String = "OR HEADER In-Reply-To ${quote(messageId)} HEADER References ${quote(messageId)}"
}

/** One IMAP session over a [Wire]. Mail is read with PEEK on a read-only EXAMINE, so no flag ever changes. */
class ImapClient(private val wire: Wire) : AutoCloseable {
    private var n = 0

    class Untagged(val text: String, val literals: List<ByteArray>)
    class Reply(val ok: Boolean, val status: String, val text: String, val lines: List<Untagged>)

    fun greeting() {
        val l = wire.readLine()
        if (!l.startsWith("* OK") && !l.startsWith("* PREAUTH")) throw Faults.no("greeting", l)
    }

    private val exists = Regex("^\\* \\d+ EXISTS")
    private val literal = Regex("\\{(\\d+)\\}$")

    private fun readResponse(first: String): Untagged {
        val text = StringBuilder(); val lits = ArrayList<ByteArray>()
        var line = first
        while (true) {
            val m = literal.find(line)
            if (m == null) { text.append(line); break }
            val size = m.groupValues[1].toInt()
            if (size > MAX_LITERAL) throw MailException(Fault.Other, "The message is too large to read.")
            text.append(line.substring(0, m.range.first)).append("\u0001")
            lits += wire.readBytes(size)
            line = wire.readLine()
        }
        return Untagged(text.toString(), lits)
    }

    fun command(cmd: String): Reply {
        val tag = "A${++n}"
        val left = ArrayDeque(ImapLine.parts("$tag $cmd"))
        wire.writeLine(left.removeFirst())
        val lines = ArrayList<Untagged>()
        while (true) {
            val l = wire.readLine()
            if (l.startsWith("+") && left.isNotEmpty()) { wire.writeLine(left.removeFirst()); continue }
            if (l.startsWith("$tag ")) {
                val rest = l.substring(tag.length + 1)
                val status = rest.substringBefore(' ').uppercase()
                return Reply(status == "OK", status, rest.substringAfter(' ', ""), lines)
            }
            if (l.startsWith("*")) lines += readResponse(l)
        }
    }

    private fun need(command: String, r: Reply): Reply { if (!r.ok) throw Faults.no(command, r.text); return r }

    fun login(user: String, pass: String) {
        listOf(user, pass).forEach { if (it.any { c -> c == '\r' || c == '\n' || c == '\u0000' }) throw MailException(Fault.PasswordRefused, "The password has a character a mail server cannot take.") }
        val r = try { command("LOGIN ${ImapSearch.quote(user)} ${ImapSearch.quote(pass)}") } catch (e: java.io.IOException) { throw Faults.cut(e) }
        if (!r.ok) throw Faults.login(r.text)
    }

    /** XOAUTH2 initial response: `user=<address>^Aauth=Bearer <token>^A^A`, base64 encoded. */
    fun authenticateXoauth2(user: String, token: String) = try { xoauth2Login(user, token) } catch (e: java.io.IOException) { throw Faults.cut(e) }

    private fun xoauth2Login(user: String, token: String) {
        val tag = "A${++n}"
        wire.writeLine("$tag AUTHENTICATE XOAUTH2 ${xoauth2(user, token)}")
        while (true) {
            val l = wire.readLine()
            // A refusal arrives as a continuation holding a base64 error; an empty line asks for the tagged NO.
            if (l.startsWith("+")) { wire.writeLine(""); continue }
            if (l.startsWith("$tag ")) {
                if (l.substring(tag.length + 1).startsWith("OK", true)) return
                throw Faults.oauthLogin(l)
            }
        }
    }

    fun capabilities(): Set<String> {
        val r = need("CAPABILITY", command("CAPABILITY"))
        return r.lines.filter { it.text.startsWith("* CAPABILITY", true) }.flatMap { it.text.split(' ').drop(2) }.map { it.uppercase() }.toSet()
    }

    enum class IdleEnd { Pushed, Renewed }

    /**
     * RFC 2177 IDLE on the selected folder. Returns [IdleEnd.Pushed] when the server reports mail, or [IdleEnd.Renewed]
     * after [waitMs] with nothing, so the caller can start another. The server drops an idle session near 30 minutes.
     */
    fun idle(waitMs: Int): IdleEnd {
        val tag = "A${++n}"
        wire.writeLine("$tag IDLE")
        // A server may still tell of a mail before it begins to wait.
        var end = IdleEnd.Renewed; var first = wire.readLine()
        while (first.startsWith("*")) { if (exists.containsMatchIn(first)) end = IdleEnd.Pushed; first = wire.readLine() }
        if (!first.startsWith("+")) throw Faults.no("IDLE", first)
        wire.timeout(waitMs)
        try {
            while (end != IdleEnd.Pushed) if (exists.containsMatchIn(wire.readLine())) { end = IdleEnd.Pushed; break }
        } catch (_: java.net.SocketTimeoutException) { }
        wire.timeout(30_000)
        wire.writeLine("DONE")
        while (true) {
            val l = wire.readLine()
            if (exists.containsMatchIn(l)) end = IdleEnd.Pushed
            if (l.startsWith("$tag ")) { if (!l.substring(tag.length + 1).startsWith("OK", true)) throw Faults.no("IDLE", l); return end }
        }
    }

    /** Closes the socket without a LOGOUT, so a read blocked on a dead network ends at once. */
    fun abort() { runCatching { wire.close() } }

    fun examine(folder: String = "INBOX"): Mailbox {
        val r = need("EXAMINE", command("EXAMINE ${ImapSearch.quote(ImapLine.folder(folder))}"))
        var exists = 0; var validity = 0L; var next = 0L
        for (u in r.lines) {
            Regex("^\\* (\\d+) EXISTS").find(u.text)?.let { exists = it.groupValues[1].toInt() }
            Regex("UIDVALIDITY (\\d+)").find(u.text)?.let { validity = it.groupValues[1].toLong() }
            Regex("UIDNEXT (\\d+)").find(u.text)?.let { next = it.groupValues[1].toLong() }
        }
        return Mailbox(exists, validity, next)
    }

    fun search(criteria: String): List<Long> {
        val letters = criteria.any { it.code >= 128 }
        val r = command("UID SEARCH ${if (letters && !criteria.startsWith(ImapSearch.UTF8)) ImapSearch.UTF8 else ""}$criteria")
        // A server need not know UTF-8. When a search without words works, it was the letters. To leave out the charset would search for something else.
        if (!r.ok) throw Faults.search(r.text, letters && command("UID SEARCH UID 1").ok)
        return r.lines.filter { it.text.startsWith("* SEARCH") }.flatMap { it.text.removePrefix("* SEARCH").trim().split(' ') }.mapNotNull { it.toLongOrNull() }.sorted()
    }

    /** [section] is a BODY.PEEK section such as `HEADER.FIELDS (FROM SUBJECT)`, `` for the whole message, with an optional `<0.n>` limit. */
    fun fetch(uids: List<Long>, section: String, partial: String = ""): List<Fetched> {
        if (uids.isEmpty()) return emptyList()
        val set = uids.joinToString(",")
        val r = need("FETCH", command("UID FETCH $set (UID FLAGS INTERNALDATE BODY.PEEK[$section]$partial)"))
        return r.lines.filter { it.text.contains(" FETCH ") && it.literals.isNotEmpty() }.mapNotNull { u ->
            val uid = Regex("UID (\\d+)").find(u.text)?.groupValues?.get(1)?.toLongOrNull() ?: return@mapNotNull null
            val flags = Regex("FLAGS \\(([^)]*)\\)").find(u.text)?.groupValues?.get(1).orEmpty()
            val ms = Regex("INTERNALDATE \"([^\"]+)\"").find(u.text)?.groupValues?.get(1)?.let { internalDate(it) } ?: 0L
            Fetched(uid, flags, ms, u.literals.first())
        }
    }

    /** When each of [uids] came. */
    fun arrivals(uids: List<Long>): Map<Long, Long> = uids.chunked(500).flatMap { l ->
        need("FETCH", command("UID FETCH ${set(l)} (UID INTERNALDATE)")).lines.mapNotNull { u ->
            val uid = Regex("UID (\\d+)").find(u.text)?.groupValues?.get(1)?.toLongOrNull() ?: return@mapNotNull null
            uid to (Regex("INTERNALDATE \"([^\"]+)\"").find(u.text)?.groupValues?.get(1)?.let { internalDate(it) } ?: 0L)
        }
    }.toMap()

    /** The header of each message with the names of its files, without its text. */
    fun heads(uids: List<Long>): List<Pair<Fetched, List<MailFile>>> {
        if (uids.isEmpty()) return emptyList()
        val r = need("FETCH", command("UID FETCH ${uids.joinToString(",")} (UID FLAGS INTERNALDATE BODYSTRUCTURE BODY.PEEK[${MailSpan.HEADS}])"))
        return r.lines.filter { it.text.contains(" FETCH ") }.mapNotNull { u ->
            val uid = Regex("UID (\\d+)").find(u.text)?.groupValues?.get(1)?.toLongOrNull() ?: return@mapNotNull null
            val ms = Regex("INTERNALDATE \"([^\"]+)\"").find(u.text)?.groupValues?.get(1)?.let { internalDate(it) } ?: 0L
            // A name of a file can be a literal too, so the header is the one behind its own word.
            val at = u.text.indexOf("BODY[", ignoreCase = true).takeIf { it >= 0 } ?: return@mapNotNull null
            val head = u.literals.getOrNull(u.text.take(at).count { it == '\u0001' }) ?: return@mapNotNull null
            Fetched(uid, Regex("FLAGS \\(([^)]*)\\)").find(u.text)?.groupValues?.get(1).orEmpty(), ms, head) to BodyStructure.files(u.text, u.literals)
        }
    }

    /** The files of message [uid], by the number the server gives each part. The message itself is not fetched. */
    fun files(uid: Long): List<MailFile> = need("FETCH", command("UID FETCH $uid (UID BODYSTRUCTURE)")).lines.firstOrNull { it.text.contains("BODYSTRUCTURE", true) }?.let { BodyStructure.files(it.text, it.literals) }.orEmpty()

    /** Writes part [section] of [uid] to [to], still encoded, a piece at a time, so that neither a long file nor a dead network holds it all. */
    fun save(uid: Long, section: String, to: java.io.OutputStream, max: Long, alive: () -> Unit) {
        var at = 0L
        while (at < max) {
            alive()
            val r = need("FETCH", command("UID FETCH $uid (UID BODY.PEEK[$section]<$at.$PIECE>)"))
            val got = r.lines.firstOrNull { it.text.contains(" FETCH ") && it.literals.isNotEmpty() }?.literals?.first() ?: return
            to.write(got); at += got.size
            if (got.size < PIECE) return
        }
    }

    fun folders(): List<Folder> {
        val r = need("LIST", command("LIST \"\" \"*\""))
        return r.lines.mapNotNull { u ->
            val m = Regex("^\\* LIST \\(([^)]*)\\) (?:\"[^\"]*\"|NIL) (.+)$").find(u.text) ?: return@mapNotNull null
            Folder(name(m.groupValues[2].trim(), u.literals.lastOrNull()), m.groupValues[1])
        }
    }

    /** A name in LIST is an atom, a quoted string or a literal. A server that sends UTF-8 as it is comes as one character for each byte. */
    private fun name(raw: String, literal: ByteArray?): String {
        val bytes = if (raw == "\u0001" && literal != null) literal
            else (if (raw.length > 1 && raw.startsWith('"') && raw.endsWith('"')) raw.drop(1).dropLast(1).replace(Regex("\\\\(.)"), "$1") else raw).toByteArray(Charsets.ISO_8859_1)
        return String(bytes, Charsets.UTF_8)
    }

    /** The folder that carries a special-use flag such as `\Drafts`, or [fallback]. */
    fun special(flag: String, fallback: String): String = runCatching { folders().firstOrNull { it.flags.contains(flag, true) }?.name }.getOrNull() ?: fallback

    fun append(folder: String, message: ByteArray, flags: String = "\\Draft") {
        val tag = "A${++n}"
        wire.writeLine("$tag APPEND ${ImapSearch.quote(ImapLine.folder(folder))} ($flags) {${message.size}}")
        val cont = wire.readLine()
        if (!cont.startsWith("+")) throw Faults.no("APPEND", cont)
        wire.write(message); wire.write("\r\n".toByteArray())
        while (true) {
            val l = wire.readLine()
            if (l.startsWith("$tag ")) { if (!l.substring(tag.length + 1).startsWith("OK", true)) throw Faults.no("APPEND", l); return }
        }
    }

    fun logout() { runCatching { command("LOGOUT") } }
    override fun close() { logout(); runCatching { wire.close() } }

    companion object {
        const val MAX_LITERAL = 2_000_000
        /** Numbers as a server takes them, with those that follow each other as one range. */
        internal fun set(uids: List<Long>): String {
            val out = ArrayList<LongArray>()
            for (u in uids.distinct().sorted()) if (out.isNotEmpty() && out.last()[1] == u - 1) out.last()[1] = u else out += longArrayOf(u, u)
            return out.joinToString(",") { (a, b) -> if (a == b) "$a" else "$a:$b" }
        }
        const val PIECE = 1_000_000

        fun xoauth2(user: String, token: String): String =
            java.util.Base64.getEncoder().encodeToString("user=$user\u0001auth=Bearer $token\u0001\u0001".toByteArray())

        fun internalDate(s: String): Long = runCatching {
            java.time.ZonedDateTime.parse(s.trim().replace(Regex("^ "), "0"), DateTimeFormatter.ofPattern("dd-MMM-yyyy HH:mm:ss Z", Locale.ENGLISH)).toInstant().toEpochMilli()
        }.getOrDefault(0L)

        /** Connects with implicit TLS and signs in with a password, or with the access token of an OAuth account. */
        fun open(a: MailAccount): ImapClient {
            if (a.kind != AccountKind.imap_oauth) return open(a.imapHost, a.imapPort, a.imapUser.ifBlank { a.username }, a.secret, a.certs)
            val c = ImapClient(Transport.tls(a.imapHost, a.imapPort, a.certs))
            try { c.greeting(); c.authenticateXoauth2(a.username, a.secret) } catch (e: Exception) { c.close(); throw Faults.classify(e) }
            return c
        }

        /** Connects with implicit TLS and logs in with a password. */
        fun open(host: String, port: Int, user: String, pass: String, certs: Map<String, String> = emptyMap()): ImapClient {
            val c = ImapClient(Transport.tls(host, port, certs))
            try { c.greeting(); c.login(user, pass) } catch (e: Exception) { c.close(); throw Faults.classify(e) }
            return c
        }
    }
}
