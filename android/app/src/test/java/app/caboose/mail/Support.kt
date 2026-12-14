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
    override fun write(b: ByteArray) { written.write(b) }
    override fun close() {}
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
