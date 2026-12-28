package app.caboose.folders

import app.caboose.mail.Mime
import app.caboose.share.Piece
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * A folder as one document for somebody else, such as a lawyer, a landlord or an insurance. It says only what the page says, names the mail
 * or paper behind every line by a number, and leaves out what the person has not checked.
 */
internal class FolderBook(private val name: String, said: String, private val s: FolderState, private val parts: Set<Part>, papers: Set<Long>, private val now: Instant, private val zone: ZoneId = ZoneId.systemDefault()) {
    enum class Part(val title: String, val note: String) {
        Dates("What is still to come", "Days, bookings and who has to act"),
        Numbers("Numbers and people", "Case and order numbers, names and phones"),
        Timeline("Timeline", "What happened when, and where it says so"),
        Mails("The mails, word for word", "Every mail of this folder as a text"),
    }

    private val today = now.atZone(zone).toLocalDate()
    private val sources = (s.inside + s.papers).sortedWith(compareBy({ it.at }, { it.part != 0L }, { it.id }))
    private val number = sources.withIndex().associate { (i, m) -> m.id to i + 1 }
    /** The chosen papers with their numbers, in the order of the list. */
    val chosen: List<Pair<Int, FolderMail>> = sources.filter { it.id in papers }.map { number.getValue(it.id) to it }
    private val own = said.trim().ifBlank { s.own(now) }
    private val left = s.timeline.count { !it.sure } + s.numbers.count { !it.sure }

    private fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().format(short)
    private fun day(value: String) = FolderCheck.date(value)?.let { d -> d.format(short) + (FolderCheck.time(value)?.let { ", $it" } ?: "") } ?: value
    private fun source(e: FolderEntry): String {
        val n = number[e.sourceId]?.takeIf { e.source == FolderEntry.MAIL }
        return if (e.source == FolderEntry.LETTER) "A letter on paper" + if (e.mine) ", corrected by hand" else "" else if (e.said || n == null) "Noted by hand on ${day(e.at)}" else if (e.mine) "$n, corrected by hand" else "$n"
    }
    private fun what(e: FolderEntry): String = Leg.of(s.whole(e))?.let { it.title(e.words) + if (it.cancelled) ", cancelled" else "" }
        ?: (e.words + (if (e.kind == "money") ": " + FolderState.shown(e) else if (e.kind == "step") " (${if (FolderBill.of(e)?.let(BillSide::asks) == true) "not known if the person sent it" else if (e.id in s.unknownBills) "not known if paid" else if (e.who == "person") "to do" else "the others do it"}${FolderCheck.date(e.due)?.let { ", by ${it.format(short)}" }.orEmpty()})" else if (FolderCheck.date(e.value) != null) ": " + day(e.value) else ""))

    /** What is ahead, soonest first. */
    private fun ahead(): List<List<String>> {
        val l = s.timeline.filter { it.sure && it.current && it.kind != "step" }.mapNotNull { e -> FolderCheck.date(e.value)?.takeIf { it >= today }?.let { Triple(e.value, Leg.of(e)?.let { _ -> what(e) } ?: e.words, source(e)) } }
        val step = s.next?.takeIf { it.entry?.sure == true }?.let { n -> Triple(n.by?.toString() ?: "", (if (n.yours) "To do: " else "The others: ") + n.words, source(n.entry!!)) }
        return (l + listOfNotNull(step)).sortedBy { it.first.ifEmpty { "9999" } }.map { (d, w, f) -> listOf(if (d.isEmpty()) "Open" else day(d), w, f) }
    }

    private fun from(m: FolderMail): String = when {
        !m.isPaper -> "Mail ${if (m.own) "to ${s.they}" else "from ${m.senderName.ifBlank { Mime.domain(m.sender) }}"}, ${day(m.at)}: ${m.subject}"
        m.part != 0L && number[m.part] != null -> "Paper: ${m.subject}, came with mail ${number[m.part]}"
        else -> "Paper: ${m.subject}, added ${day(m.at)}"
    }

    fun pieces(): List<Piece> = buildList {
        add(Piece.Head(name, 1))
        val mails = s.inside.size; val papers = s.papers.size
        add(Piece.Words("Put together with Caboose on ${today.format(short)} from ${if (mails == 1) "1 mail" else "$mails mails"}${if (papers == 0) "" else if (papers == 1) " and 1 paper" else " and $papers papers"}. The sentences are short versions and can be wrong, and \"you\" in them is the person who keeps the folder. What counts are the mails and papers themselves. The numbers under Source lead to the list at the end.", quiet = true))
        add(Piece.Head("Where it stands", 2)); add(Piece.Words(own))
        if (Part.Dates in parts) ahead().takeIf { it.isNotEmpty() }?.let { add(Piece.Head(Part.Dates.title, 2)); add(Piece.Table(listOf("When", "What", "Source"), it)) }
        if (Part.Numbers in parts) s.numbers.filter { it.sure }.takeIf { it.isNotEmpty() }?.let { l -> add(Piece.Head(Part.Numbers.title, 2)); add(Piece.Table(listOf("What", "Number or name", "Source"), l.map { listOf(app.caboose.ui.FolderWords.label(it), it.value, source(it)) })) }
        if (Part.Timeline in parts) s.timeline.filter { it.sure }.asReversed().takeIf { it.isNotEmpty() }?.let { l ->
            add(Piece.Head(Part.Timeline.title, 2))
            add(Piece.Table(listOf("Told on", "What", "Source"), l.map { e -> listOf(day(e.at), what(e) + (s.changed(e)?.takeIf { e.kind != "step" }?.let { ". Changed later" } ?: ""), source(e)) }))
        }
        if (left > 0) add(Piece.Words(if (left == 1) "1 entry is left out because it has not been checked yet." else "$left entries are left out because they have not been checked yet.", quiet = true))
        if (sources.isNotEmpty()) { add(Piece.Head("Sources", 2)); add(Piece.Table(listOf("No.", "Mail or paper"), sources.mapIndexed { i, m -> listOf("${i + 1}", from(m)) })) }
        if (Part.Mails in parts) { add(Piece.Head(Part.Mails.title, 2)); s.inside.sortedBy { it.at }.forEach { m -> add(Piece.Head("${number[m.id]}. ${m.subject.ifBlank { "No subject" }}", 3)); add(Piece.Words(from(m).substringBefore(": "), quiet = true)); add(Piece.Words(m.text.ifBlank { "This mail has no text." })) } }
        // A paper that is only words, such as the card of a bill.
        chosen.filter { (_, p) -> p.file == 0L && p.text.isNotBlank() }.forEach { (n, p) -> add(Piece.Head("$n. ${p.subject}", 3)); add(Piece.Words(p.text)) }
    }

    private companion object { val short: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH) }
}
