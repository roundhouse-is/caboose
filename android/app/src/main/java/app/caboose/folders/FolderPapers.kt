package app.caboose.folders

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * The papers of a folder, as rows of [FolderMail]. So their words are read, checked and shown like those of a mail, each entry points to the
 * paper it comes from, and **Not this** works the same. Free of Android. [FolderFiles] has the files.
 */
object FolderPapers {
    const val BOX = "paper"
    const val MAX_MB = 25
    /** For all papers of one folder. */
    const val ROOM_MB = 500
    const val PER_MAIL = 20
    /** Why a file of a mail is not on the phone. It stays in [FolderMail.why], and the page has the words. */
    const val BIG = "big"; const val FULL = "full"; const val MANY = "many"

    /** Two who write must not share a request, and papers of unknown origin are each of somebody else. */
    fun writer(m: FolderMail) = if (m.added) "paper ${m.id}" else m.sender

    /** True when [m] can be read for entries: a mail always, a paper when its words are there and its mail was read, so that nothing is noted twice. */
    fun ready(m: FolderMail, all: List<FolderMail>) = !m.isPaper || m.filesAt > 0 && m.text.isNotBlank() && (m.added || all.any { it.id == m.part && it.place == FolderMail.IN && it.readAt > 0 })

    /** The row for the file [name] of the mail [m]. */
    fun of(m: FolderMail, name: String, file: Long, why: String, now: Long) = FolderMail(folderId = m.folderId, account = "", box = BOX, uid = 0, sender = m.sender, senderName = m.senderName, subject = name, at = m.at, text = "",
        own = m.own, failed = m.failed, newsletter = m.newsletter, place = FolderMail.IN, why = why, readAt = if (why.isEmpty()) 0 else now, filesAt = if (why.isEmpty()) 0 else now, foundAt = m.foundAt, paper = FolderMail.ATTACHED, part = m.id, file = file)

    /** The row for a paper that the person puts in. It is their word that it belongs. */
    fun added(folder: Long, how: String, name: String, now: Long, text: String = "") = FolderMail(folderId = folder, account = "", box = BOX, uid = 0, sender = "", subject = name, at = now, text = text,
        place = FolderMail.IN, byPerson = true, paper = how, filesAt = if (text.isEmpty()) 0 else now)

    /**
     * The entries [l] of the paper [p] as they go into the folder. What the mail or another file of it said already is left out. In a paper
     * that the person found in a drawer, a day that has passed is history and asks for nothing.
     */
    fun fit(p: FolderMail, l: List<FolderEntry>, papers: List<FolderMail>, all: List<FolderEntry>, zone: ZoneId): List<FolderEntry> {
        if (p.added) {
            val day = Instant.ofEpochMilli(p.at).atZone(zone).toLocalDate()
            fun past(e: FolderEntry) = (when (e.kind) { "step" -> FolderCheck.date(e.due); "deadline" -> FolderCheck.date(e.value); else -> null })?.let { it < day } == true
            return l.map { e -> if (past(e)) e.copy(kind = "event", value = "", due = "", who = "", label = "") else e }
        }
        val with = papers.filter { it.part == p.part }.map { it.id }.toSet() + p.part
        val known = all.filter { it.source == FolderEntry.MAIL && it.sourceId in with && it.sourceId != p.id }
        return l.filter { e -> known.none { same(it, e) } }
            // The mail names another time for the same booking, and nobody can say which is right.
            .map { e -> if (e.kind == Leg.KIND && known.any { Leg.rank(it, e) > 0 }) e.copy(doubt = FolderEntry.COMPARE) else e }
    }

    private fun same(a: FolderEntry, b: FolderEntry): Boolean = a.kind == b.kind && when (a.kind) {
        Leg.KIND -> Leg.rank(a, b) > 0 && Bookings.sameStart(a.value, b.value)
        "money" -> FolderCheck.amount(a.value)?.let { x -> FolderCheck.amount(b.value)?.compareTo(x) == 0 } == true
        "step" -> a.who == b.who && a.due == b.due && (a.due.isNotEmpty() || a.label == b.label)
        "event" -> a.words.equals(b.words, true)
        "appointment" -> Bookings.sameStart(a.value, b.value)
        else -> a.value.filter(Char::isLetterOrDigit).equals(b.value.filter(Char::isLetterOrDigit), true)
    }

    /** A name for a page from the camera, which has none. [taken] are the names there are. */
    fun name(day: LocalDate, taken: Collection<String>): String { val base = "Scan of ${FolderTrip.short(day)} ${day.year}"; return generateSequence(2) { it + 1 }.map { "$base, $it" }.let { more -> (sequenceOf(base) + more).first { it !in taken } } }
}
