package app.caboose.folders

import app.caboose.mail.MailText
import app.caboose.mail.MailView
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One folder with all it holds, for a question about it. */
class FolderWhole(val folder: Folder, val mails: List<FolderMail>, val entries: List<FolderEntry>, val zone: ZoneId = ZoneId.systemDefault()) {
    val state = FolderState(mails, entries, zone)
    /** What a chat calls it when the name is not enough. */
    val id get() = "f${folder.id}"
}

/**
 * What a chat gets to read of the folders. Only what is on the page is in it, with the mail that each entry comes from. The words of mails are
 * in the same fence as in the mail tools, and what the app says about them stands outside of it.
 */
object FolderAsk {
    private const val LISTED = 40
    private const val MAILS = 5
    private const val LINES = 4

    private fun plain(s: String) = s.filter(Char::isLetterOrDigit).lowercase()

    /**
     * The folders that [name] stands for: by the id, by the whole name, or by a number that is in them. Nothing is guessed from a part of a name:
     * then it is nobody, and the model gets the real names to choose from.
     */
    fun pick(name: String, all: List<FolderWhole>): List<FolderWhole> {
        val key = name.trim()
        if (key.isEmpty()) return all.takeIf { it.size == 1 }.orEmpty()
        all.firstOrNull { it.id.equals(key, true) }?.let { return listOf(it) }
        all.filter { it.folder.name.equals(key, true) }.let { if (it.isNotEmpty()) return it }
        val number = plain(key).takeIf { n -> n.length >= 4 && n.any(Char::isDigit) } ?: return emptyList()
        return all.filter { w -> w.state.numbers.any { it.kind == "number" && it.sure && plain(it.value) == number } || w.state.inside.any { plain(it.number) == number } }
    }

    private val day = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)
    private fun on(ms: Long, zone: ZoneId) = Instant.ofEpochMilli(ms).atZone(zone).format(day)

    /** The names of [l], for the model to choose from or to ask the person about. */
    fun names(l: List<FolderWhole>): String = MailText.wrap(MailView("folders", "The user's folders", "Their names", "", l.take(LISTED).joinToString("\n") { w ->
        val numbers = w.state.numbers.filter { it.kind == "number" && it.sure }.take(3).joinToString(", ") { MailText.header(it.value) }
        "${w.id}: ${MailText.header(w.folder.name)}" + (if (w.folder.state == Folder.CLOSED) " (closed)" else "") + (if (w.state.inside.any { !it.own }) ", with ${MailText.header(w.state.they)}" else "") + (if (numbers.isEmpty()) "" else ", $numbers")
    } + if (l.size > LISTED) "\nand ${l.size - LISTED} more" else ""))

    private fun source(w: FolderWhole, e: FolderEntry): String = if (e.said) "the user said it on ${on(e.at, w.zone)}" else {
        val m = w.state.mail(e); (if (m?.own == true) "mail the user wrote on " else "mail from ${MailText.header(m?.let { it.senderName.ifBlank { it.sender } } ?: "an unknown sender")}, ") + on(e.at, w.zone) + (m?.subject?.ifBlank { null }?.let { ", \"${MailText.header(it)}\"" } ?: "")
    }

    private val kinds = mapOf("deadline" to "promised", "person" to "contact", Leg.KIND to "booking")
    private fun line(w: FolderWhole, e: FolderEntry, quotes: Boolean): String = buildString {
        val s = w.state
        append("- ").append(if (e.kind == "step") (if (e.who == "person") "step, the user" else "step, the others") else kinds[e.kind] ?: e.kind)
        if (e.kind == "number" && e.label.isNotEmpty()) append(" (").append(e.label).append(')')
        append(": ").append(MailText.header(e.words))
        FolderState.shown(e).let { if (it.isNotEmpty()) append(if (e.words.isEmpty()) "" else ": ").append(MailText.header(it)) }
        Leg.of(e)?.let { l -> listOf(l.from.address, l.from.phone, l.people.joinToString("; ") { "${it.name} ${it.seat}".trim() }).filter { it.isNotEmpty() }.forEach { append(", ").append(MailText.header(it)) } }
        FolderCheck.date(e.due)?.let { append(", by ").append(FolderState.on(it)) }
        append(" [").append(source(w, e)).append(']')
        if (e.mine && (!e.said || e.was.isNotEmpty())) append(" CORRECTED BY THE USER")
        if (e.kind != "step") s.before(e)?.let { append(" Before: ").append(MailText.header(FolderState.shown(it))).append('.') }
        if (!e.sure) append(when (e.doubt) {
            FolderEntry.NEW -> " NOT CHECKED: anybody can ask for this in a mail."
            FolderEntry.ASKS -> " UNDECIDED: it speaks against what the user said, and they have not decided."
            else -> " NOT CONFIRMED: it does not agree with its sentence in the mail."
        })
        if (quotes && e.kind != "person" && e.quote.isNotEmpty()) append(" Sentence: \"").append(MailText.header(e.quote)).append('"')
    }

    /** Lines of the copied mails that have one of [words], newest mail first. A line that talks to an assistant is left out. */
    fun found(w: FolderWhole, words: List<String>, room: Int): String {
        // Short words stand in every line.
        val want = words.map { it.trim().lowercase() }.filter { it.length > 1 }.let { l -> l.filter { it.length > 3 || it.any(Char::isDigit) }.ifEmpty { l } }
        if (want.isEmpty()) return ""
        val out = ArrayList<String>(); var left = room
        for (m in w.state.inside.sortedByDescending { it.at }) {
            val hit = FolderRead.fresh(m.text).lines().filter { l -> l.isNotBlank() && want.any { it in l.lowercase() } && !MailText.suspicious(l) }.take(LINES).joinToString("\n") { it.trim().take(400) }
            if (hit.isEmpty()) continue
            val s = MailText.wrap(MailView("${w.id}-${m.id}", if (m.own) "the user" else "${m.senderName} <${m.sender}>".trim(), m.subject, on(m.at, w.zone), hit))
            if (s.length > left || out.size == MAILS) break
            out += s; left -= s.length + 1
        }
        return out.joinToString("\n")
    }

    /** What the folder holds, in at most [room] characters. The newest and what holds now come first, so a small window loses the oldest. */
    fun page(w: FolderWhole, room: Int): String {
        val s = w.state
        val top = buildList {
            if (s.timeline.any { it.current }) add("Where it stands: " + MailText.header(w.folder.said.ifBlank { s.own() }))
            s.next?.let { n -> add((if (n.yours) "Whose turn: the user's. " else "Whose turn: the others'. ") + MailText.header(n.words) + (n.by?.let { ", by ${FolderState.on(it)}" } ?: "") + ", since ${FolderState.on(n.since)}" + (n.entry?.let { " [${source(w, it)}]" } ?: "")) }
        }
        val list = s.numbers + s.asks + s.timeline.filter { it.replacedBy == null || !it.sure }
        val old = s.timeline.filter { it.replacedBy != null && it.sure && it.kind != "step" && s.changed(it) != null }
        fun body(l: List<String>, o: List<String>) = (top + (if (l.isEmpty()) emptyList() else listOf("Entries:")) + l + (if (o.isEmpty()) emptyList() else listOf("No longer so:")) + o).joinToString("\n")
        fun fenced(b: String) = MailText.wrap(MailView(w.id, "The folder of the user, made from mails", w.folder.name, "", b))
        val frame = fenced("").length
        fun fits(b: String) = b.length + frame <= room
        val whole = body(list.map { line(w, it, true) }, old.map { line(w, it, false) }); if (fits(whole)) return fenced(whole)
        val bare = list.map { line(w, it, false) }; body(bare, emptyList()).let { if (fits(it)) return fenced(it) }
        var n = bare.size
        while (n > 0 && !fits(body(bare.take(n), emptyList()) + LEFT)) n--
        return fenced(body(bare.take(n), emptyList()) + LEFT)
    }
    private const val LEFT = "\n[Older entries are left out]"

    /** What the app knows about the folder besides its entries. [news]: how the look for new mails just now went. */
    fun about(w: FolderWhole, news: String, checked: String): String = listOfNotNull(
        if (w.folder.state == Folder.CLOSED) "The folder is closed, so it looks for no new mails." else null,
        if (w.folder.checkedAt > 0) "$checked." else null, news.ifBlank { null },
        w.state.waiting.size.let { if (it == 0) null else if (it == 1) "1 mail waits until the user says whether it belongs. It is not in here." else "$it mails wait until the user says whether they belong. They are not in here." },
    ).joinToString(" ")
}
