package app.caboose.folders

import app.caboose.mail.MailText
import app.caboose.mail.MailView
import app.caboose.net.Decide
import app.caboose.ui.FolderWords
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.serialization.json.*

/** One folder with all it holds, for a question about it. */
class FolderWhole(val folder: Folder, val mails: List<FolderMail>, entries: List<FolderEntry>, val zone: ZoneId = ZoneId.systemDefault()) {
    val entries: List<FolderEntry> = FolderPapers.counted(mails, entries)
    val state = FolderState(mails, this.entries, zone, cancels = FolderTold.of(folder).cancels, owed = FolderTold.of(folder).owed)
    /** The places that the person plans to go to, which are no bookings and count for nothing else. */
    val planned: List<PlannedStop> = FolderAsk.planned(state, entries)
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
        if (key.isEmpty()) return emptyList()
        all.firstOrNull { it.id.equals(key, true) }?.let { return listOf(it) }
        all.filter { label(it).equals(key, true) }.let { if (it.isNotEmpty()) return it }
        all.filter { it.folder.shown.equals(key, true) || it.folder.name.equals(key, true) }.let { if (it.isNotEmpty()) return it }
        val number = plain(key).takeIf { n -> n.length >= 4 && n.any(Char::isDigit) } ?: return emptyList()
        return all.filter { w -> w.folder.kind != Folder.HEALTH && (w.state.numbers.any { it.kind == "number" && it.sure && plain(it.value) == number } || w.state.inside.any { plain(it.number) == number }) }
    }

    private val day = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)
    private fun on(ms: Long, zone: ZoneId) = Instant.ofEpochMilli(ms).atZone(zone).format(day)

    /** The name with what tells two folders apart: open or closed, and the day of the last mail. The tool takes this label. */
    fun label(w: FolderWhole): String {
        if (w.folder.isPeople) return MailText.header(w.folder.shown) + ", people the user wrote about" + if (w.folder.state == Folder.CLOSED) " (closed)" else ""
        val numbers = w.state.numbers.filter { it.kind == "number" && it.sure && it.id !in w.state.heldAccounts }.take(3).joinToString(", ") { MailText.header(it.value) }
        val day = w.state.inside.maxOfOrNull { it.at }?.let { on(it, w.zone) }
        return MailText.header(w.folder.shown) +
            (if (w.state.inside.any { !it.own }) ", with ${MailText.header(w.state.they)}" else "") +
            (if (numbers.isEmpty()) "" else ", $numbers") +
            (if (w.folder.state == Folder.CLOSED) " (closed)" else " (open)") +
            (if (day == null) ", no mail" else ", last mail $day")
    }

    /** The names of [l], for the model to choose from or to ask the person about. */
    fun names(l: List<FolderWhole>): String = MailText.wrap(MailView("folders", "The user's folders", "Their names", "", l.take(LISTED).joinToString("\n") { label(it) } +
        if (l.size > LISTED) "\nand ${l.size - LISTED} more" else ""))

    internal fun source(w: FolderWhole, e: FolderEntry): String = when {
        e.added || e.said -> SourceLabel.edit(e.at, w.zone)
        e.source == FolderEntry.LETTER -> "letter on paper, ${on(e.at, w.zone)}"
        else -> w.state.mail(e)?.let { SourceLabel.of(it, w.zone) } ?: "an unknown sender, ${on(e.at, w.zone)}"
    }

    /** The merged terms of [w], checked against their papers. */
    fun terms(w: FolderWhole): AgreementTerms.Result = AgreementTerms.of(w.entries, w.mails, w.zone, FolderTold.of(w.folder).cancels)

    private fun termCardLines(w: FolderWhole): List<String> {
        val res = terms(w)
        val out = ArrayList<String>()
        for (a in res.agreements) {
            if (a.effective.isNotEmpty()) out += "Terms: " + a.effective.joinToString("; ") { "${it.fact.plainLabel}: ${it.fact.summary} [${it.source.name}, ${it.source.date}]" } + (if (a.cancelled) " (cancelled)" else "")
            for (c in a.conflicts) out += "Compare ${c.first.fact.plainLabel}: ${c.first.fact.summary} vs ${c.second.fact.summary} [${c.first.source.name}, ${c.first.source.date}; ${c.second.source.name}, ${c.second.source.date}]"
            for (line in a.asks) out += "Asks: ${line.fact.plainLabel}: ${line.fact.summary} [${line.source.name}, ${line.source.date}]"
            if (a.termsLink.isNotBlank()) out += "More rules on ${SourceLabel.host(a.termsLink)}"
            if (a.failedReads.isNotEmpty()) out += "Failed reads: " + a.failedReads.joinToString("; ") { "${it.name}, ${it.date}: ${it.reason}" }
            if (a.sources.isNotEmpty()) out += "Checked sources: " + a.sources.joinToString("; ") { "${it.name}, ${it.date}" }
        }
        for (line in res.unlinked) out += "Unlinked term: ${line.fact.plainLabel}: ${line.fact.summary} [${line.source.name}, ${line.source.date}]"
        return out
    }

    private fun termPageLines(w: FolderWhole): List<String> {
        val res = terms(w)
        val out = ArrayList<String>()
        for (a in res.agreements) {
            if (a.effective.isNotEmpty()) out += "- terms " + a.kind + (if (a.cancelled) " (cancelled)" else "") + ":"
            for (line in a.effective) {
                val f = line.fact
                var text = "  ${f.plainLabel}: ${f.summary} [${line.source.name}, ${line.source.date}]"
                if (line.before.isNotEmpty()) text += " Before: ${line.before.joinToString(", ") { it.fact.summary }}."
                if (f.quote.isNotEmpty()) text += " Quote: \"${MailText.header(f.quote)}\""
                out += text
            }
            for (c in a.conflicts) out += "  Compare ${c.first.fact.plainLabel}: ${c.first.fact.summary} [${c.first.source.name}, ${c.first.source.date}] vs ${c.second.fact.summary} [${c.second.source.name}, ${c.second.source.date}]. Quotes: \"${MailText.header(c.first.fact.quote)}\" and \"${MailText.header(c.second.fact.quote)}\""
            for (line in a.asks) out += "  Asks: ${line.fact.plainLabel}: ${line.fact.summary} [${line.source.name}, ${line.source.date}]"
            for (line in a.removed) out += "  Removed: ${line.fact.plainLabel}: ${line.fact.summary} [${line.source.name}, ${line.source.date}]"
            if (a.termsLink.isNotBlank()) out += "  More rules on ${SourceLabel.host(a.termsLink)}, not read"
            if (a.failedReads.isNotEmpty()) out += "  Failed reads: " + a.failedReads.joinToString("; ") { "${it.name}, ${it.date}: ${it.reason}" }
            if (a.sources.isNotEmpty()) out += "  Checked sources: " + a.sources.joinToString("; ") { "${it.name}, ${it.date}" }
        }
        for (line in res.unlinked) out += "  Unlinked term: ${line.fact.plainLabel}: ${line.fact.summary} [${line.source.name}, ${line.source.date}]"
        return out
    }

    /** The planned stops among [all] by day and time, without those that are booked by now. */
    fun planned(state: FolderState, all: List<FolderEntry>): List<PlannedStop> = TripStops.of(all).let { l -> if (l.isEmpty()) l else state.dayTrip?.stops.orEmpty().let { b -> l.filter { s -> b.none { (it.day == s.day) && TripStops.same(s, it.leg, it.entry.words) } } }.sortedWith(compareBy({ it.mark.on }, { it.mark.about.ifEmpty { "99" } })) }
    private const val PLANNED = "- planned by the user, not booked: "
    private fun plannedLines(w: FolderWhole): List<String> = w.planned.map { s ->
        PLANNED + "${FolderState.on(s.day)}, " + (if (s.about == null) "no time" else "about ${s.mark.about}") + ": " + MailText.header(listOf(s.name, s.address).filter { it.isNotEmpty() }.joinToString(", ")) + " [e${s.entry.id}]"
    }

    private val kinds = mapOf("deadline" to "promised", "person" to "contact", Leg.KIND to "booking")
    /** Where a car goes back when that is another branch. */
    private fun back(l: Leg): String = l.branch(true).let { b -> if (l.type != Leg.CAR || b == l.from) "" else "returned at " + listOf(b.shown, b.address, b.phone).filter { it.isNotEmpty() }.distinct().joinToString(", ") }
    private fun line(w: FolderWhole, given: FolderEntry, quotes: Boolean): String = buildString {
        val s = w.state; val e = s.whole(given)
        append("- ").append(if (e.kind == "step") (if (e.who == "person") "step, the user" else "step, the others") else kinds[e.kind] ?: e.kind)
        if (e.kind == "number" && e.label.isNotEmpty()) append(" (").append(e.label).append(')')
        append(": ").append(MailText.header(e.words))
        FolderState.shown(e).let { if (it.isNotEmpty()) append(if (e.words.isEmpty()) "" else ": ").append(MailText.header(it)) }
        Leg.of(e)?.let { l -> listOf(l.from.address, l.from.phone, back(l), l.people.joinToString("; ") { "${it.name} ${it.seat}".trim() }).filter { it.isNotEmpty() }.forEach { append(", ").append(MailText.header(it)) } }
        FolderCheck.date(e.due)?.let { append(", by ").append(FolderState.on(it)) }
        if (FolderBill.of(e)?.let(BillSide::asks) == true) append(" (nobody knows whether the person sent this invoice or has to pay it: not open, not late)")
        else if (e.id in s.unknownBills) append(" (nobody knows whether it is paid: not open, not late)")
        append(" [").append(source(w, e)).append("] [e").append(e.id).append(']')
        if (e.mine && (!e.said || e.was.isNotEmpty())) append(" CORRECTED BY THE USER")
        if (e.kind != "step") s.before(e)?.let { append(" Before: ").append(MailText.header(FolderState.shown(it))).append('.') }
        if (!e.sure) append(when (e.doubt) {
            FolderEntry.NEW -> " NOT CHECKED: anybody can ask for this in a mail."
            FolderEntry.ASKS -> " UNDECIDED: it speaks against what the user said, and they have not decided."
            else -> " NOT CONFIRMED: " + FolderWords.compare(s.from(e), s.dayless(e)).replaceFirstChar(Char::lowercaseChar)
        })
        if (e.id in s.heldAccounts) append(' ').append(BillsPage.WAITS)
        if (quotes && e.kind != "person" && e.quote.isNotEmpty()) append(" Sentence: \"").append(MailText.header(e.quote)).append('"')
    }

    /** Lines of the copied mails that have one of [words], newest mail first. A line that talks to an assistant is left out. */
    fun found(w: FolderWhole, words: List<String>, room: Int): String {
        // Short words stand in every line.
        val want = words.map { it.trim().lowercase() }.filter { it.length > 1 }.let { l -> l.filter { it.length > 3 || it.any(Char::isDigit) }.ifEmpty { l } }
        if (want.isEmpty()) return ""
        val out = ArrayList<String>(); var left = room
        val seen = HashSet<Long>()
        val sources = (w.state.inside + w.state.papers).map { if (it.isPaper) FolderPapers.speaker(it, w.state.mails) else it }.filter { seen.add(it.id) }.sortedByDescending { it.at }
        for (m in sources) {
            if (m.isPaper && !app.caboose.scan.PictureLook.usesWords(m.photoKind)) continue
            val hit = FolderRead.fresh(m.text).lines().filter { l -> l.isNotBlank() && want.any { it in l.lowercase() } && !MailText.suspicious(l) }.take(LINES).joinToString("\n") { it.trim().take(400) }
            if (hit.isEmpty()) continue
            val from = if (m.own) "the user" else if (m.added) "a paper that the user put in" else SourceLabel.name(m)
            val s = MailText.wrap(MailView("${tag(w)}-${m.id}", from, m.subject, on(m.at, w.zone), hit))
            if (s.length > left || out.size == MAILS) break
            out += s; left -= s.length + 1
        }
        return out.joinToString("\n")
    }

    /** A fence id that never collides: the model picks a folder by its name or label, never by this key. */
    private fun tag(w: FolderWhole) = "folder-${w.folder.id}"
    private fun fenced(w: FolderWhole, b: String) = MailText.wrap(MailView(tag(w), "The folder of the user, made from mails", w.folder.shown, "", b))
    /** Where it stands, and the next step. */
    private fun top(w: FolderWhole): List<String> = w.state.let { s -> buildList {
        if (s.timeline.any { it.current }) add(STANDS + MailText.header(FolderBill.line(w.folder, s, java.time.LocalDate.now(w.zone)) ?: w.folder.said.ifBlank { s.own() }))
        s.next?.let { n -> add((if (n.yours) "Whose turn: the user's. " else "Whose turn: the others'. ") + MailText.header(n.words) + (n.by?.let { ", by ${FolderState.on(it)}" } ?: "") + ", since ${FolderState.on(n.since)}" + (n.entry?.let { " [${source(w, it)}]" } ?: "")) }
    } }

    /** Your people in at most [room] characters: whole lines. Whose page the chat was begun on, [first], comes before those that [asked] is about, and they before the others. */
    private fun people(w: FolderWhole, room: Int, first: Long = 0, asked: String = "", /** Only these, for a chat that is not about the folder. */ only: List<Long> = emptyList(), private: List<String> = emptyList()): String {
        val book = People.Book(w.entries, java.time.LocalDate.now(w.zone), w.zone); val whose = book.person(first)?.takeIf { !it.away }
        fun put(l: List<String>) = MailText.wrap(MailView(tag(w), "The people of the user, written down by the user", w.folder.shown, "", l.joinToString("\n")))
        val all = listOfNotNull(whose?.let { "The user asks from the page of ${MailText.header(it.name)}." }) + private.map(MailText::header) + book.told(only.ifEmpty { listOf(first) + book.asked(asked) }, only.isNotEmpty()).map(MailText::header)
        val frame = put(emptyList()).length + maxOf(MORE_PEOPLE.length, ONLY.length); var left = room - frame; var n = 0
        for (l in all) { left -= l.length + 1; if (left < 0) break; n++ }
        return if (n == all.size) put(all) + (if (only.isEmpty()) "" else ONLY) else put(all.take(n) + MORE_PEOPLE)
    }
    /** Those of Your people that [text] names, by a name that stands in it as a name does: with a capital, and not only because a sentence begins. */
    fun named(w: FolderWhole, text: String): List<Long> = if (!w.folder.isPeople || w.folder.state != Folder.KEPT) emptyList() else People.Book(w.entries, java.time.LocalDate.now(w.zone), w.zone).let { b -> b.there(text).filter { b.written(it, text) }.map { it.id } }
    /** The card of [w] with those people alone. */
    fun people(w: FolderWhole, room: Int, only: List<Long>): String = people(w, room, 0, "", only)
    /** Behind a card that has only those the message names. */
    const val ONLY = "\n[Only who is named in the message. The folder has others]"
    private const val MORE_PEOPLE = "[The folder has more than this]"

    /** What the folder holds, in at most [room] characters. The newest and what holds now come first, so a small window loses the oldest. */
    fun page(w: FolderWhole, room: Int, /** Whom to look for, in Your people. */ search: String = "", /** What the chat reads of [PrivateNotes]. */ private: List<String> = emptyList()): String {
        if (w.folder.isPeople) return people(w, room, asked = search, private = private)
        val s = w.state; val top = top(w) + HealthFacts.lines(w, room * 2 / 3); val terms = termPageLines(w)
        val unbooked = TripTickets.missing(terms(w), s).map { "Not booked yet: ${TripTickets.line(it)}" } + plannedLines(w)
        val list = s.numbers + s.asks + s.timeline.filter { it.replacedBy == null || !it.sure }
        val old = s.timeline.filter { it.replacedBy != null && it.sure && it.kind != "step" && s.changed(it) != null }
        fun body(l: List<String>, o: List<String>, t: List<String> = terms) = (top + (if (t.isEmpty()) emptyList() else listOf("Terms:")) + t + unbooked + (if (l.isEmpty()) emptyList() else listOf("Entries:")) + l + (if (o.isEmpty()) emptyList() else listOf("No longer so:")) + o).joinToString("\n")
        fun fenced(b: String) = fenced(w, b)
        // What the papers say is among the entries. Their names are for a question about a paper itself; what a picture seems to show
        // is only what the look said, never a fact of the folder. One speaker row per paper is told.
        val seenPapers = HashSet<Long>()
        val paperRows = s.papers.map { FolderPapers.speaker(it, s.mails) }.filter { seenPapers.add(it.id) }.sortedByDescending { it.at }
        val papers = paperRows.let { l -> if (l.isEmpty()) "" else "\nPapers: " + l.take(LISTED).joinToString("; ") { p ->
            MailText.header(p.subject) + ", " + on(p.at, w.zone) + p.shows.takeIf { it.isNotBlank() }?.let { ", what the picture seems to show (not a fact of the folder): \"${MailText.header(it)}\"" }.orEmpty()
        } + if (l.size > LISTED) " and ${l.size - LISTED} more" else "" }
        val mailsLine = s.inside.sortedByDescending { it.at }.let { l -> if (l.isEmpty()) "" else "\nMails: " + l.take(LISTED).joinToString("; ") { "m${it.id}: ${MailText.header(it.subject.ifBlank { "No subject" })}, ${on(it.at, w.zone)}" } + if (l.size > LISTED) " and ${l.size - LISTED} more" else "" }
        val frame = fenced("").length
        fun fits(b: String) = b.length + frame <= room
        val whole = body(list.map { line(w, it, true) }, old.map { line(w, it, false) }); if (fits(whole + papers + mailsLine)) return fenced(whole + papers + mailsLine); if (fits(whole + papers)) return fenced(whole + papers); if (fits(whole)) return fenced(whole)
        val bare = list.map { line(w, it, false) }; body(bare, emptyList()).let { if (fits(it)) return fenced(it) }
        // Keep the key terms when a small window has to choose, then the entries.
        var n = bare.size
        while (n > 0 && !fits(body(bare.take(n), emptyList(), terms) + LEFT)) n--
        val withTerms = body(bare.take(n), emptyList(), terms)
        if (fits(withTerms + LEFT)) return fenced(withTerms + LEFT)
        var t = terms.size
        while (t > 0 && !fits(body(bare.take(n), emptyList(), terms.take(t)) + LEFT)) t--
        return fenced(body(bare.take(n), emptyList(), terms.take(t)) + LEFT)
    }
    private const val LEFT = "\n[Older entries are left out]"

    /** The start of the fence around the card or the page of [w]. */
    fun opens(w: FolderWhole) = "<email_data id=\"${tag(w)}\""

    /**
     * The short form for the tail of a message: where it stands, the next step, the bookings of a trip, the numbers and the last change, in at most [room] characters
     * with the fence. Nothing in it changes by itself, so that the same entries give the same card.
     */
    fun card(w: FolderWhole, room: Int, /** Whose page the chat was begun on, in Your people. */ person: Long = 0, /** The question, for the same. */ asked: String = "", /** What the chat reads of [PrivateNotes]. */ private: List<String> = emptyList()): String {
        if (w.folder.isPeople) return people(w, room, person, asked, private = private)
        val s = w.state; val stops = s.journey(w.folder)?.stops.orEmpty().sortedBy { it.start }.map { it.entry }
        val last = s.timeline.firstOrNull { it.current && it.kind != "step" && it !in stops }
        val change = s.timeline.firstOrNull { it.sure && s.changed(it) != null && it.kind != "step" }?.let { old -> old to s.changed(old)!! }
        // The other entries that hold now, the newest first, such as a price or a visit.
        val rest = s.timeline.filter { it.current && it.sure && it.kind != "step" && it !in stops && it.id != last?.id && it.id != change?.second?.id }
        // All bookings and not what is next, which would change by itself.
        val lines = (if (stops.isEmpty()) top(w) else top(w).filter { !it.startsWith(STANDS) }) + HealthFacts.lines(w, room * 2 / 3) + stops.map { line(w, it, false) } + plannedLines(w) + termCardLines(w) + listOfNotNull(
            if (w.folder.kind == Folder.HEALTH) HealthPeople.cardLine(s.health + s.people) else null,
            s.numbers.filter { it.sure }.take(CARD_NUMBERS).joinToString("; ") { e -> MailText.header(listOf(e.label.ifEmpty { e.words }, FolderState.shown(e)).filter { it.isNotEmpty() }.joinToString(" ")) + if (e.id in s.heldAccounts) " (${BillsPage.WAITS})" else "" }.ifEmpty { null }?.let { "Numbers and people: $it" },
            change?.let { (old, new) -> "Last change: ${MailText.header(new.words)}: ${MailText.header(FolderState.shown(new))}, before ${MailText.header(FolderState.shown(old))} [${source(w, new)}]" },
            last?.takeIf { it.id != change?.second?.id }?.let { e -> "Newest: " + MailText.header(listOf(e.words, FolderState.shown(e)).filter { it.isNotEmpty() }.joinToString(": ")) + " [${source(w, e)}]" },
        ) + rest.map { line(w, it, false) } + listOfNotNull(
            (s.timeline + s.numbers + s.asks).count { !it.sure }.let { if (it == 0) null else if (it == 1) "1 entry is not confirmed and not in here" else "$it entries are not confirmed and not in here" })
        val frame = fenced(w, "").length + if (stops.isEmpty()) 0 else MORE.length; var left = room - frame
        // A line that does not fit is left out whole, so that no day or number is cut. Whose turn it is comes before all else.
        val fit = lines.sortedBy { !it.startsWith("Whose turn") }.filter { l -> (l.length + 1 <= left).also { if (it) left -= l.length + 1 } }.toSet()
        return fenced(w, lines.filter { it in fit }.joinToString("\n")) + if (stops.all { line(w, it, false) in fit }) "" else MORE
    }
    private const val CARD_NUMBERS = 6
    private const val STANDS = "Where it stands: "
    private const val MORE = "\n[The folder has more bookings]"

    /**
     * The folders that [text] brings up, by the whole name that the person sees, by a number in them or by who writes to them. True for a name
     * or a number. A sender counts when only one open folder has it. No part of a name is guessed from. A name is a hint: see [FolderMeant].
     */
    fun meant(text: String, all: List<FolderWhole>): Map<Long, Boolean> {
        val says = said(text)
        val sure = all.filter { w -> says(w.folder.shown) || numbered(w, says) }.map { it.folder.id }
        val open = all.filter { it.folder.state == Folder.KEPT && !it.folder.apart }
        fun senders(w: FolderWhole) = w.state.inside.filter { !it.own }.flatMap { m -> listOf(m.senderName) + FolderFit.sender(m.sender).let { d -> if ('@' in d) emptyList() else listOfNotNull(d.split('.').dropLast(1).maxByOrNull { it.length }) } }.toSet()
        val by = open.filter { w -> senders(w).any(says) }.map { it.folder.id }
        return sure.associateWith { true } + if (by.size == 1 && by[0] !in sure) mapOf(by[0] to false) else emptyMap()
    }
    /** Whether [text] has a number of [w], which only that matter has. */
    fun numbered(w: FolderWhole, text: String): Boolean = numbered(w, said(text))
    // A health folder is never meant by a sender or a number it holds, only by its name or its own chat.
    private fun numbered(w: FolderWhole, says: (String) -> Boolean) = w.folder.kind != Folder.HEALTH &&
        (w.state.numbers.filter { it.kind == "number" && it.sure }.map { it.value } + w.state.inside.map { it.number }).any { n -> n.count(Char::isDigit) >= 4 && says(n) }
    /** Whether something stands in [text] whole, word for word. */
    private fun said(text: String): (String) -> Boolean {
        val t = " " + word.findAll(text.lowercase()).joinToString(" ") { it.value } + " "
        return { s -> s.count(Char::isLetterOrDigit) >= 4 && " " + word.findAll(s.lowercase()).joinToString(" ") { it.value } + " " in t }
    }
    private val word = Regex("[\\p{L}\\p{N}]+")

    /** What the app knows about the folder besides its entries. [news]: how the look for new mails just now went. */
    fun about(w: FolderWhole, news: String, checked: String): String = listOfNotNull(
        if (w.folder.state == Folder.CLOSED && !w.folder.isPeople) "The folder is closed, so it looks for no new mails." else null,
        if (w.folder.checkedAt > 0 && !w.folder.isPeople) "$checked." else null, news.ifBlank { null },
        w.state.waiting.size.let { if (it == 0) null else if (it == 1) "1 mail waits until the user says whether it belongs. It is not in here." else "$it mails wait until the user says whether they belong. They are not in here." },
    ).joinToString(" ")
}

/**
 * Whether a message is about a folder whose name stands in it, and whether a mail of today matters to it. Both are asked of the decision model
 * together with the questions of [app.caboose.agent.Sensor]: "Lisbon" may be the trip, a vase, a street or a friend. See "Which folder is
 * meant" in docs/architecture/folders.md for how it was measured.
 */
object FolderMeant {
    private const val MOST = 3
    /** Characters of a message that the decision model gets. */
    const val READS = 1_500
    /** Low, as a wrong no costs the card and a wrong yes only some lines: of 120 tries that meant it 119 came above. */
    const val ABOUT_AT = 0.25
    /** Of the tried ones all that needed a new mail came above. */
    const val NEWS_AT = 0.25

    /** What the decision model said. Null where it was not asked or gave no answer. */
    data class Said(val about: Boolean? = null, val news: Boolean? = null)
    /** What is asked about the folder [id]: whether it is meant, when only its name says so, and whether a mail of today matters. [what]: its name, kind and days. */
    data class Ask(val id: Long, val what: String, val about: Boolean, val news: Boolean, val file: Boolean)
    /** A folder for the tail of a message, why it is there, and whether new mails are looked for first. */
    class Found(val w: FolderWhole, val why: FolderTail.Why, val looks: Boolean)

    /** The kind of [w] and its days, for the two questions. */
    fun what(w: FolderWhole): String = "\"${MailText.header(w.folder.shown)}\", with " + when {
        w.folder.isPeople -> "their notes about people they know"
        w.folder.kind == Folder.BILLS -> "their bills"
        else -> w.state.journey(w.folder)?.stops?.map { it.day to (it.endDay ?: it.day) }.orEmpty().let { d ->
            if (d.isNotEmpty()) "the mails about a trip of theirs from ${day(d.minOf { it.first })} to ${day(d.maxOf { it.second })}"
            else if (w.folder.kind == Folder.TRIP) "the mails about a trip of theirs"
            else "the mails about a matter of theirs" + (w.state.inside.maxOfOrNull { it.at }?.let { ", last mail on ${day(Instant.ofEpochMilli(it).atZone(w.zone).toLocalDate())}" } ?: "")
        }
    }
    private val days = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)
    private fun day(d: java.time.LocalDate) = d.format(days)

    /**
     * What to ask about [text], the typed words alone: what only a file says is not judged. [own]: the chat was begun about it. [due]: new mails
     * would be looked for now. [file]: the message has a picture or file of its own. Your health is meant by its name and by its own question.
     */
    suspend fun asks(text: String, all: List<FolderWhole>, own: (FolderWhole) -> Boolean, file: Boolean, due: suspend (Long) -> Boolean): List<Ask> {
        val t = text.take(READS); val named = FolderAsk.meant(t, all).filterValues { it }.keys
        return all.filter { own(it) || it.folder.id in named && it.folder.kind != Folder.HEALTH }.sortedBy { !own(it) }.take(MOST)
            .map { w -> Ask(w.folder.id, what(w), about = !own(w) && !FolderAsk.numbered(w, t), news = due(w.folder.id), file = file) }.filter { it.about || it.news }
    }

    private const val FILE = " The message came with a picture or file of its own."
    fun questions(l: List<Ask>): JsonObject = buildJsonObject {
        for (a in l) {
            val file = if (a.file) FILE else ""
            if (a.about) put("folder:${a.id}", Decide.noul("The user keeps a folder named ${a.what}. Can the message be about this matter of the user, such as their own bookings, times, costs or news of it? Something else that only has the same word in its name is not this matter.$file"))
            if (a.news) put("folder_news:${a.id}", Decide.noul("The user keeps a folder named ${a.what}. Does the user ask here for a time, a booking, a price, a reply or news of this matter, which a new mail could have changed?$file"))
        }
    }
    fun said(answers: JsonObject, l: List<Ask>): Map<Long, Said> {
        fun p(k: String) = ((answers[k] as? JsonObject)?.get("noul") as? JsonPrimitive)?.doubleOrNull
        return l.associate { a -> a.id to Said(p("folder:${a.id}")?.let { it >= ABOUT_AT }, p("folder_news:${a.id}")?.let { it >= NEWS_AT }) }.filterValues { it != Said() }
    }

    /**
     * Every folder of [all] with why it is there. A name counts as [FolderTail.Why.Named] when the decision model said so. Where nobody could
     * say, it is there like one whose sender is named: the model gets its card, nothing waits and no card stands under the answer. [health]: the
     * folder about the user's own health, when the message is about that.
     */
    fun of(text: String, all: List<FolderWhole>, own: (FolderWhole) -> Boolean, health: Long?, said: Map<Long, Said>, file: Boolean): List<Found> {
        val hits = FolderAsk.meant(text, all)
        return all.map { w ->
            val s = said[w.folder.id]; val hit = hits[w.folder.id]; val sick = w.folder.kind == Folder.HEALTH
            val why = if (own(w)) FolderTail.Why.Chat else when (if (hit == true && !sick && !FolderAsk.numbered(w, text)) s?.about else hit) {
                true -> FolderTail.Why.Named
                null -> if (hit != null) FolderTail.Why.Sender else if (w.folder.id == health) FolderTail.Why.Named else if (FolderAsk.named(w, text).isNotEmpty()) FolderTail.Why.Person else FolderTail.Why.Shown
                false -> if (hit == false) FolderTail.Why.Sender else if (FolderAsk.named(w, text).isNotEmpty()) FolderTail.Why.Person else FolderTail.Why.Shown
            }
            Found(w, why, when (why) { FolderTail.Why.Chat -> s?.news ?: !file; FolderTail.Why.Named -> sick || s?.news ?: (!file || FolderAsk.numbered(w, text)); else -> false })
        }
    }
}
