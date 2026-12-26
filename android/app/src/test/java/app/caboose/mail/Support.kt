package app.caboose.mail

import app.caboose.data.SecretBox
import java.io.ByteArrayOutputStream
import java.io.EOFException

class MapKv : Kv {
    val m = HashMap<String, String>()
    override fun get(k: String) = m[k]
    override fun put(k: String, v: String) { m[k] = v }
    override fun remove(k: String) { m.remove(k) }
    override fun keys(): Set<String> = m.keys.toSet()
}

class PlainBox : SecretBox {
    override fun seal(plain: String) = "sealed:" + plain.reversed()
    override fun open(sealed: String): String { require(sealed.startsWith("sealed:")) { "cannot open" }; return sealed.removePrefix("sealed:").reversed() }
}

/** A key that was lost: nothing sealed before can be opened. */
class LostBox : SecretBox {
    override fun seal(plain: String) = "x"
    override fun open(sealed: String): String = throw IllegalStateException("key lost")
}

/** Plays a server script and records what the client wrote. */
class ScriptedWire(script: String) : Wire {
    private val data = script.toByteArray(Charsets.ISO_8859_1)
    private var pos = 0
    val written = ByteArrayOutputStream()
    val text get() = String(written.toByteArray(), Charsets.ISO_8859_1)

    override fun readLine(): String {
        if (pos >= data.size) throw EOFException("end of script")
        val sb = StringBuilder()
        while (pos < data.size) { val c = data[pos++].toInt().toChar(); if (c == '\n') break; if (c != '\r') sb.append(c) }
        return sb.toString()
    }
    override fun readBytes(n: Int): ByteArray { val out = data.copyOfRange(pos, pos + n); pos += n; return out }
    override fun write(b: ByteArray) {
        // The rule of RFC 3501 that StrictImap keeps too: other letters never go in a quoted string.
        if (Regex("^A\\d+ [^\r]*\"[^\"\r]*[^\\x00-\\x7f]").containsMatchIn(String(b, Charsets.ISO_8859_1))) error("letters outside ASCII in a quoted string")
        written.write(b)
    }
    override fun close() {}
}

/** Words that everything sent to a server has to survive. */
val WORDS = listOf("Müller", "Café", "Straße", "東京", "📦 Paket")

/**
 * Reads what a client writes as a server does that keeps to RFC 3501: 7-bit characters outside a literal, a quoted string that ends on its line and
 * escapes only a quote and a backslash, and a literal only after the word to go on. A whole command goes to [take], one that breaks a rule gets BAD.
 */
class StrictLines(private val say: (String) -> Unit, private val take: (tag: String, command: List<Word>) -> Unit) {
    class Word(val text: String, val string: Boolean, val literal: Boolean = false)

    private var data = ByteArray(0)
    private var words = ArrayList<Word>()
    private var wants = -1

    fun write(b: ByteArray) {
        data += b
        while (true) {
            if (wants >= 0) {
                if (data.size < wants) return
                words += Word(String(data, 0, wants, Charsets.UTF_8), string = true, literal = true); data = data.copyOfRange(wants, data.size); wants = -1
                continue
            }
            val end = (0 until data.size - 1).firstOrNull { data[it] == 13.toByte() && data[it + 1] == 10.toByte() } ?: return
            val line = data.copyOf(end); data = data.copyOfRange(end + 2, data.size)
            val tag = words.firstOrNull()?.text ?: String(line, Charsets.ISO_8859_1).substringBefore(' ')
            val more = if (line.any { it < 0 }) null else words(String(line, Charsets.US_ASCII))
            if (more == null) { words = ArrayList(); say("$tag BAD Could not parse command"); continue }
            words += more
            val size = words.lastOrNull()?.takeIf { !it.string }?.let { Regex("\\{(\\d+)\\}").matchEntire(it.text) }
            if (size != null) { words.removeAt(words.lastIndex); wants = size.groupValues[1].toInt(); say("+ go"); continue }
            val all = words; words = ArrayList()
            if (all.isNotEmpty()) take(tag, all.drop(1))
        }
    }

    private fun words(line: String): List<Word>? {
        val out = ArrayList<Word>(); var i = 0
        while (i < line.length) when (line[i]) {
            ' ' -> i++
            '(', ')' -> out += Word(line[i++].toString(), false)
            '"' -> {
                val s = StringBuilder(); i++
                while (true) {
                    val c = line.getOrNull(i++) ?: return null
                    if (c == '"') break
                    if (c == '\\') { val e = line.getOrNull(i++); if (e != '"' && e != '\\') return null; s.append(e) } else s.append(c)
                }
                out += Word(s.toString(), true)
            }
            else -> { val from = i; while (i < line.length && line[i] !in " ()\"") i++; out += Word(line.substring(from, i), false) }
        }
        return out
    }
}

/** A mail server that keeps to the rules, with [mails] of plain words by their number. [no] holds the commands it refuses, with the rest of the line; null cuts the line. */
class StrictImap(val mails: Map<Long, String> = mapOf(1L to "Hello")) {
    /** Whole mails by their folder, in place of [mails]. The number of each is its place from 1, and a header X-Flags holds its flags. */
    var boxes: Map<String, List<String>>? = null
    /** Refuses each search that has this word. */
    var noTerm = ""
    /** Every command as it came, but the sign-in. */
    val asked = ArrayList<String>()
    val no = HashMap<String, String?>()
    val said = ArrayList<String>()
    /** Each search as it was understood, with a literal in angle brackets. */
    val searches = ArrayList<String>()
    val opened = ArrayList<String>()
    var logins = 0
    var login = "" to ""
    var utf8 = true
    var folders = listOf("* LIST (\\HasNoChildren) \"/\" \"INBOX\"")

    fun client(a: MailAccount) = ImapClient(wire()).also { it.greeting(); it.login(a.username, a.secret) }

    fun wire() = object : Wire {
        private val out = ArrayDeque<Any?>(listOf(if ("GREETING" in no) no["GREETING"] else "* OK ready"))
        private val lines = StrictLines({ out.addLast(it) }, ::take)
        override fun readLine(): String = out.removeFirstOrNull() as String? ?: throw EOFException("Closed")
        override fun readBytes(n: Int) = (out.removeFirst() as ByteArray).also { check(it.size == n) }
        override fun write(b: ByteArray) = lines.write(b)
        override fun close() {}

        private var at = "INBOX"
        private fun raw(uid: Long) = boxes!![at]?.getOrNull(uid.toInt() - 1)
        private fun head(m: String, n: String) = m.substringBefore("\r\n\r\n").lines().firstOrNull { it.startsWith("$n:", true) }?.substringAfter(':')?.trim().orEmpty()

        private fun take(tag: String, all: List<StrictLines.Word>) {
            if (all[0].text != "LOGIN") asked += all.joinToString(" ") { it.text }
            val w = if (all[0].text == "UID") all.drop(1) else all; val c = w[0].text
            said += c; if (c == "LOGIN") { logins++; login = w[1].text to w[2].text }
            if (c in no) { out.addLast(no[c]?.let { "$tag $it" }); return }
            when (c) {
                "EXAMINE" -> { opened += w[1].text; at = w[1].text; if (boxes?.containsKey(at) == false) { out.addLast("$tag NO no such folder"); return }; out.addLast("* ${mails.size} EXISTS"); out.addLast("* OK [UIDVALIDITY 4] x"); out.addLast("* OK [UIDNEXT 9] y") }
                "LIST" -> folders.forEach { out.addLast(it) }
                "SEARCH" -> {
                    searches += w.drop(1).joinToString(" ") { if (it.literal) "<${it.text}>" else it.text }
                    val charset = w.getOrNull(1)?.text == "CHARSET"
                    if (charset && !utf8) { out.addLast("$tag NO [BADCHARSET (US-ASCII)] not here"); return }
                    if (noTerm.isNotEmpty() && w.any { it.text == noTerm }) { out.addLast("$tag BAD no"); return }
                    val got = try {
                        if (!charset && w.any { it.text.any { c -> c.code > 127 } }) error("letters without a charset")
                        Terms(w.drop(if (charset) 3 else 1)).let { t -> t.gmail = boxes?.get("[Gmail]/Sent Mail")?.let { l -> { m -> m in l } }; boxes?.let { b -> b[at].orEmpty().indices.map { it + 1L }.filter { t.all(it, raw(it)!!, ::head) } } ?: mails.filter { t.all(it.key, it.value) }.keys }
                    } catch (e: IllegalStateException) { out.addLast("$tag BAD ${e.message}"); return }
                    out.addLast("* SEARCH ${got.joinToString(" ")}")
                }
                "FETCH" -> if (boxes != null) { if (w.none { it.text.startsWith("BODY.PEEK") }) { out.addLast("$tag OK done"); return }; w[1].text.split(',').map { it.toLong() }.filter { raw(it) != null }.forEachIndexed { i, uid ->
                    val b = raw(uid)!!.toByteArray(); out.addLast("* ${i + 1} FETCH (UID $uid FLAGS (${head(raw(uid)!!, "X-Flags")}) INTERNALDATE \"18-Dec-2026 10:00:00 +0000\" BODY[] {${b.size}}"); out.addLast(b); out.addLast(")")
                } } else w[1].text.split(',').map { it.toLong() }.forEachIndexed { i, uid ->
                    val b = "From: a@b.example\r\nSubject: x\r\nMessage-ID: <$uid@b.example>\r\nContent-Type: text/plain; charset=utf-8\r\n\r\n${mails[uid]}\r\n".toByteArray()
                    out.addLast("* ${i + 1} FETCH (UID $uid FLAGS () INTERNALDATE \"18-Dec-2026 10:00:00 +0000\" BODY[] {${b.size}}"); out.addLast(b); out.addLast(")")
                }
            }
            out.addLast("$tag OK done")
        }
    }

    /** What a search asks for, read as the grammar has it. */
    private class Terms(private val w: List<StrictLines.Word>) {
        private var i = 0
        private lateinit var text: String; private var uid = 0L; private var head: ((String, String) -> String)? = null
        /** Whether Gmail knows a mail as sent. Null at every other server. */ var gmail: ((String) -> Boolean)? = null
        fun all(uid: Long, text: String, head: ((String, String) -> String)? = null): Boolean { i = 0; this.head = head; this.uid = uid; this.text = text; check(w.isNotEmpty()) { "no terms" }; var ok = true; while (i < w.size) ok = one() && ok; return ok }
        private fun next() = w.getOrNull(i++) ?: error("a term is missing")
        private fun has(name: String): Boolean = if (head == null || name == "TEXT") has() else next().let { check(it.string) { "not a string" }; head!!(text, name).contains(it.text, true) }
        private fun day(late: Boolean): Boolean {
            val d = next().text; check(Regex("\\d\\d-[A-Z][a-z]{2}-\\d{4}").matches(d)) { "not a day" }; val h = head ?: return true
            val at = java.time.LocalDate.parse(d, java.time.format.DateTimeFormatter.ofPattern("dd-MMM-yyyy", java.util.Locale.ENGLISH)); val came = java.time.Instant.ofEpochMilli(Mime.dateMs(h(text, "Date"))).atZone(java.time.ZoneOffset.UTC).toLocalDate()
            return if (late) !came.isBefore(at) else came.isBefore(at)
        }
        private fun has() = next().let { check(it.string) { "not a string" }; text.contains(it.text, true) }
        private fun one(): Boolean {
            val k = next(); check(!k.string) { "a word without a term" }
            return when (k.text) {
                "ALL", "UNSEEN" -> true
                "TEXT", "FROM", "TO", "SUBJECT" -> has(k.text)
                "UNDRAFT" -> head?.let { !it(text, "X-Flags").contains("\\Draft") } ?: true
                "HEADER" -> has(next().text)
                "SINCE" -> day(true)
                "BEFORE" -> day(false)
                "X-GM-RAW" -> { check(gmail != null && next().text == "in:sent") { "not a term" }; gmail!!(text) }
                "UID" -> next().text.split(',').any { it.toLongOrNull() == uid }
                "NOT" -> !one()
                "OR" -> { val a = one(); val b = one(); a || b }
                "(" -> { var ok = true; while (w.getOrNull(i)?.text != ")") ok = one() && ok; i++; ok }
                else -> error("not a term")
            }
        }
    }
}

fun hdr(h: Header, text: String = "") = Full(h, "me@example.test", Parsed(emptyMap(), text, emptyList(), emptyList()))

fun header(uid: Long, from: String = "dana@work.example", subject: String = "Hello", dateMs: Long = 0, unread: Boolean = true) = Header(uid, from, "", subject, dateMs, unread = unread)

class FakeBackend(var items: List<Full> = emptyList(), override val own: String = "me@example.test") : MailBackend {
    val sent = ArrayList<Pair<List<String>, String>>()
    val drafts = ArrayList<String>()
    var criteria = ""
    var calls = 0
    var cut = false
    override fun list(folder: String, criteria: String, limit: Int): List<Full> { calls++; this.criteria = criteria; return items.take(limit) }
    override fun get(folder: String, uid: Long) = items.firstOrNull { it.header.uid == uid }
    /** What [file] writes, by the number of the part. */
    var parts = emptyMap<String, ByteArray>()
    var fetched = 0
    override fun file(folder: String, uid: Long, to: java.io.File, alive: () -> Unit, pick: (List<MailFile>) -> MailFile) { val f = pick(items.first { it.header.uid == uid }.files); fetched++; to.writeBytes(parts.getValue(f.section)) }
    override fun saveDraft(raw: ByteArray) { drafts += String(raw, Charsets.ISO_8859_1) }
    override fun send(to: List<String>, raw: ByteArray) { sent += to to String(raw, Charsets.ISO_8859_1); if (cut) throw Faults.unsure() }
    override fun replies(messageId: String): List<Header> = emptyList()
}

/** One account of the tools, as the first and only one unless [id] says otherwise. */
fun linked(b: FakeBackend, store: MailStore = MailStore(MapKv()), id: String = "1", trouble: String? = null) = Linked(id, b.own, store, trouble) { b }
