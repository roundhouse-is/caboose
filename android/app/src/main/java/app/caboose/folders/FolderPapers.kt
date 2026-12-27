package app.caboose.folders

import app.caboose.mail.ParcelNumber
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
    /** A picture inside a mail from this size on is a photo that someone pasted, not a logo. */
    const val PHOTO = 100L * 1024

    /** The names of the files that came with a mail, as the model is told them. A picture that only makes up the mail's looks is left out. */
    fun attached(files: List<app.caboose.mail.MailFile>): List<String> = files.filter { !it.inline || it.bytes >= PHOTO }.map { app.caboose.mail.MailText.header(it.name).take(120) }.filter { it.isNotBlank() }.distinct().take(PER_MAIL)

    /** Two who write must not share a request, and papers of unknown origin are each of somebody else. */
    fun writer(m: FolderMail) = if (m.added) "paper ${m.id}" else m.sender

    /** True when [m] can be read for entries: a mail always, a paper when its words are there and its mail was read, so that nothing is noted twice. */
    fun ready(m: FolderMail, all: List<FolderMail>) = !m.isPaper || m.filesAt > 0 && m.text.isNotBlank() && (m.added || all.any { it.id == m.part && it.place == FolderMail.IN && it.readAt > 0 })

    /** The row that the file of the paper [m] names as its own, see [FolderFile.mailId]: the mail that it came with, or the paper itself. */
    fun home(m: FolderMail) = if (m.part != 0L) m.part else m.id

    /** The row for the file [name] of the mail [m]. */
    fun of(m: FolderMail, name: String, file: Long, why: String, now: Long) = FolderMail(folderId = m.folderId, account = "", box = BOX, uid = 0, sender = m.sender, senderName = m.senderName, subject = name, at = m.at, text = "",
        own = m.own, failed = m.failed, newsletter = m.newsletter, place = FolderMail.IN, why = why, readAt = if (why.isEmpty()) 0 else now, filesAt = if (why.isEmpty()) 0 else now, foundAt = m.foundAt, paper = FolderMail.ATTACHED, part = m.id, file = file)

    /** [m] as it is when a new picture has taken its place, or null when it is no paper that was read poorly. The person decided, so no rule brings it back. */
    fun leaving(m: FolderMail): FolderMail? = m.takeIf { it.isPaper && it.place == FolderMail.IN && it.reader == app.caboose.scan.Reader.POOR }?.copy(place = FolderMail.OUT, byPerson = true)

    /** The row for the file [name] of the mail [m] whose bytes the folder holds already as [file]. Its words were read with the first, so it is done. */
    fun twin(m: FolderMail, name: String, file: Long, now: Long) = of(m, name, file, "", now).copy(readAt = now, filesAt = now)
    fun speaker(m: FolderMail, papers: List<FolderMail>): FolderMail {
        if (!m.isPaper || m.file == 0L) return m
        val rows = papers.filter { it.isPaper && it.folderId == m.folderId && it.file == m.file && (it.id == m.id || it.place == FolderMail.IN) }.sortedBy { it.id }
        return rows.firstOrNull { it.lookedAt > 0 } ?: rows.firstOrNull { it.text.isNotBlank() } ?: m
    }
    /** The words of [m] as they count: none for a thing or unsure picture, otherwise the speaker row's words. */
    fun words(m: FolderMail, mails: List<FolderMail>): String {
        val p = speaker(m, mails)
        return if (app.caboose.scan.PictureLook.usesWords(p.photoKind)) p.text else ""
    }
    /**
     * True when [e] counts in a folder with [mails]. A person's entry always counts, but for a planned stop, which only the days of a trip
     * show, see [TripStops]; a picture's entry follows [PictureLook.keeps] for its speaker row.
     */
    fun counted(e: FolderEntry, mails: List<FolderMail>, /** The order number of the same digits as [e], when the folder holds one. */ order: String = ""): Boolean {
        if (StopMark.of(e) != null) return false
        if (e.source != FolderEntry.MAIL) return true
        val m = mails.firstOrNull { it.id == e.sourceId }
        // An earlier version kept the name of an article as a parcel number. It stays kept, and counts nowhere.
        if (e.kind == "number" && e.label == "tracking" && !ParcelNumber.good(e.value, m?.text.orEmpty(), order)) return false
        // Only a receipt or the person says that something is there.
        if (e.kind == "stage" && e.value == "received" && m?.isPaper == false) return false
        if (m == null || !m.isPaper) return true
        return app.caboose.scan.PictureLook.keeps(speaker(m, mails).photoKind, e)
    }
    fun counted(mails: List<FolderMail>, entries: List<FolderEntry>): List<FolderEntry> {
        val orders = entries.filter { it.kind == "number" && it.label == "order" }.associateBy { ParcelNumber.flat(it.value) }
        return entries.filter { counted(it, mails, if (it.kind == "number" && it.label == "tracking") orders[ParcelNumber.flat(it.value)]?.value.orEmpty() else "") }
    }
    /** Rows after words went from one to another. [handed] says from which to which. */
    class Hand(val rows: List<FolderMail>, val handed: Map<Long, Long>)
    /** True when [m] is in the folder, with the mail that it came with. */
    private fun here(m: FolderMail, rows: Map<Long, FolderMail>) = m.place == FolderMail.IN && (m.part == 0L || rows[m.part]?.place == FolderMail.IN)
    /** True when [m] has what the reading of its file gave. */
    internal fun told(m: FolderMail) = m.text.isNotBlank() || m.photoKind.isNotEmpty() || m.lookedAt > 0
    /** True when the file of [m] is still to be read for words, or was being read when that broke off. */
    private fun wordless(m: FolderMail) = !told(m) && (m.filesAt == 0L || m.lookedAt in -2L..-1L)
    /** [m] as a copy: done, and without words. */
    internal fun emptied(m: FolderMail, filesAt: Long = m.filesAt): FolderMail { val at = maxOf(filesAt, 1)
        return m.copy(text = "", reader = "", title = "", photoKind = "", shows = "", lookedAt = 0, photoBy = "", filesAt = at, readAt = if (m.readAt == 0L) at else m.readAt) }
    private fun carried(to: FolderMail, from: FolderMail) = to.copy(text = from.text, reader = from.reader, title = from.title, photoKind = from.photoKind, shows = from.shows, lookedAt = from.lookedAt, photoBy = from.photoBy, codes = from.codes.ifEmpty { to.codes },
        filesAt = maxOf(to.filesAt, from.filesAt), readAt = if (from.readAt == 0L) 0 else maxOf(to.readAt, from.readAt), termsAt = from.termsAt, termsWhy = from.termsWhy, hintAt = from.hintAt)

    /**
     * Of the [rows] of one file, one that is in the folder has the words and the marks of what was read, whatever way the others went. When only
     * rows that are out have them, they go to the first that is in, and the row that gave them up is a copy. A copy that an earlier version left
     * as unread is done, since there is nothing to read in it.
     */
    fun handOff(rows: List<FolderMail>): Hand {
        val byId = rows.associateByTo(HashMap()) { it.id }; val handed = LinkedHashMap<Long, Long>()
        for (l in rows.filter { it.isPaper && it.file != 0L }.groupBy { it.folderId to it.file }.values) {
            val (inside, out) = l.sortedBy { it.id }.partition { here(it, byId) }
            val to = inside.firstOrNull() ?: continue
            if (inside.any(::told)) for (r in inside) if (!told(r) && !wordless(r) && r.readAt == 0L) byId[r.id] = emptied(r)
            if (inside.any { told(it) || wordless(it) }) continue
            val from = out.firstOrNull { it.lookedAt > 0 } ?: out.firstOrNull(::told) ?: out.firstOrNull(::wordless) ?: continue
            byId[to.id] = if (told(from)) carried(to, from) else to.copy(filesAt = 0, readAt = 0, lookedAt = from.lookedAt)
            byId[from.id] = emptied(from, to.filesAt.takeIf { !told(from) } ?: from.filesAt)
            handed[from.id] = to.id
        }
        return Hand(rows.map { byId.getValue(it.id) }, handed)
    }

    /**
     * The rows that **Undo** writes to put [old] back into a folder that is [now]. Where a paper is and whose word that is comes back as it was.
     * What was read since stays read, so nothing is read twice and no better words are lost.
     */
    fun putBack(now: List<FolderMail>, old: List<FolderMail>): Hand {
        val byId = now.associateBy { it.id }; val back = old.associateBy { it.id }; val out = LinkedHashMap<Long, FolderMail>(); val handed = LinkedHashMap<Long, Long>()
        for (o in old) {
            val cur = byId[o.id]
            if (!o.isPaper || cur == null) { out[o.id] = o; continue }
            val rows = if (cur.file == 0L) listOf(cur) else now.filter { it.isPaper && it.folderId == cur.folderId && it.file == cur.file }.sortedBy { it.id }
            val has = cur.takeIf(::told) ?: rows.firstOrNull { told(it) && here(it, byId) } ?: rows.firstOrNull(::told)
            val another = rows.any { r -> r.id != o.id && back[r.id]?.let(::told) == true }
            out[o.id] = when {
                has == null -> o
                told(o) || has.id == o.id && !another -> since(o, has)
                wordless(o) -> emptied(o, has.filesAt)
                else -> o
            }
            if (told(o) && has != null && has.id != o.id) { handed[has.id] = o.id; if (has.id !in back) out[has.id] = emptied(has) }
        }
        return Hand(out.values.toList(), handed)
    }
    private fun since(o: FolderMail, has: FolderMail): FolderMail {
        val row = o.copy(why = if (o.why != FolderMail.READING) o.why else if (has.id == o.id) has.why else "")
        val same = o.text == has.text && o.photoKind == has.photoKind && o.termsAt == has.termsAt && (o.readAt == 0L) == (has.readAt == 0L)
        return if (same) row else carried(row.copy(readAt = 0, filesAt = 0), has)
    }

    /** The row [m] of a file whose words another of the [rows] has, with those words and done, for a folder of its own. Any other row as it is. */
    fun worded(m: FolderMail, rows: List<FolderMail>, now: Long): FolderMail {
        if (!m.isPaper || m.file == 0L || told(m) || wordless(m)) return m
        val has = speaker(m, rows).takeIf { it.id != m.id && told(it) } ?: return m
        return carried(m, has).copy(readAt = maxOf(m.readAt, has.readAt).takeIf { it > 0 } ?: now)
    }

    /** The row for which the facts count that were read from the words of [m]: itself, the row that has these words now, or null when they were read already or are no longer its words. */
    fun reader(m: FolderMail, rows: List<FolderMail>): FolderMail? {
        val cur = rows.firstOrNull { it.id == m.id } ?: return null
        if (!m.isPaper) return cur
        if (cur.text == m.text) return cur.takeIf { it.readAt == 0L }
        val byId = rows.associateBy { it.id }
        return rows.firstOrNull { it.isPaper && it.file != 0L && it.file == cur.file && it.id != cur.id && here(it, byId) && it.text == m.text && it.readAt == 0L }
    }

    /** What [facts] found: the entries that go to another row, and the ids of those that this row had already. */
    class Facts(val moved: List<FolderEntry>, val dropped: List<Long>)
    /** The facts of a paper stand on the row that has its words, see [handOff]. One that both rows have stays once, with what the person made of it. */
    fun facts(entries: List<FolderEntry>, rows: List<FolderMail>): Facts {
        val byId = rows.associateBy { it.id }; val moved = ArrayList<FolderEntry>(); val dropped = LinkedHashSet<Long>()
        val homes = HashMap<Long, Long?>()
        fun home(id: Long): Long? = homes.getOrPut(id) {
            val m = byId[id]?.takeIf { it.isPaper && it.file != 0L } ?: return@getOrPut null
            if (told(m) && here(m, byId)) null else rows.filter { it.isPaper && it.folderId == m.folderId && it.file == m.file && it.id != id && told(it) && here(it, byId) }.minByOrNull { it.id }?.id
        }
        fun heard(e: FolderEntry) = if (e.was.isEmpty()) e else if (e.value.isEmpty()) e.copy(words = e.was) else e.copy(value = e.was)
        for (e in entries) {
            if (e.source != FolderEntry.MAIL) continue
            val to = home(e.sourceId) ?: continue
            val twin = entries.firstOrNull { it.source == FolderEntry.MAIL && it.sourceId == to && it.id !in dropped && it.label == e.label && (e.value.isNotEmpty() || it.quote == e.quote) && same(heard(it), heard(e)) }
            if (twin != null && (twin.fix.isNotEmpty() || twin.confirmed || e.fix.isEmpty() && !e.confirmed)) { dropped += e.id; continue }
            if (twin != null) dropped += twin.id
            moved += e.copy(sourceId = to)
        }
        return Facts(moved, dropped.toList())
    }

    /** The same paper, from one or more mails: [rows] newest first. [file] is null when it is not on the phone. */
    class Group(val rows: List<FolderMail>, val file: FolderFile?) {
        val first get() = rows.last()
        val latest get() = rows.first()
        /** How many mails it came with. Papers that the person put in count as one each. */
        val mails get() = rows.map { if (it.part != 0L) it.part else -it.id }.distinct().size
        val speaker get() = FolderPapers.speaker(latest, rows)
        val words get() = speaker.takeIf { app.caboose.scan.PictureLook.usesWords(it.photoKind) && it.text.isNotBlank() }
    }

    /**
     * [papers] with the same file once: the same row of [files], or for files kept before they were shared, the same name, kind and size.
     * The order of the newest row stays.
     */
    fun groups(papers: List<FolderMail>, files: List<FolderFile>): List<Group> {
        val byId = files.associateBy { it.id }
        return papers.sortedWith(compareByDescending<FolderMail> { it.at }.thenByDescending { it.id })
            .groupBy { p -> byId[p.file]?.let { "${it.size} ${it.mime} ${it.name.lowercase()}" } ?: "row ${p.id}" }
            .values.map { Group(it, byId[it.first().file]) }
    }

    /** True when [a] and [b] are the same name with or without an ending. */
    fun sameName(a: String, b: String): Boolean {
        fun stem(s: String) = s.substringBeforeLast('.').trim()
        return a.trim().equals(b.trim(), true) || stem(a).equals(stem(b), true)
    }

    fun title(m: FolderMail): String? = when (m.photoKind) {
        app.caboose.scan.PictureLook.THING, app.caboose.scan.PictureLook.UNSURE -> m.shows.trim().ifBlank { "Picture" }
        app.caboose.scan.PictureLook.SCREEN -> "Picture of a screen"
        app.caboose.scan.PictureLook.LABEL -> m.shows.trim().ifBlank { "Label" }
        else -> m.title.trim().takeIf { it.isNotEmpty() && !sameName(it, m.subject) }
    }

    fun columns(m: FolderMail): Boolean = app.caboose.scan.PictureLook.columns(m.photoKind)
    fun terms(m: FolderMail): Boolean = m.photoKind != app.caboose.scan.PictureLook.LABEL && m.photoKind != app.caboose.scan.PictureLook.THING && m.photoKind != app.caboose.scan.PictureLook.UNSURE

    /** True when [name] says something: without its ending it has four letters or more, and is not a long run of hexadecimal digits and dashes, as an id is. */
    fun named(name: String): Boolean {
        val stem = name.substringBeforeLast('.').trim()
        return stem.count { it.isLetter() } >= 4 && !(stem.length >= 12 && stem.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' || it == '-' || it == '_' })
    }

    /** True when a paper that the person put in and that is still [FolderMail.IN] has the words [text], as the folder keeps them. */
    fun hasWords(papers: List<FolderMail>, text: String): Boolean { val t = app.caboose.mail.MailText.clean(text).trim(); return papers.any { it.added && it.place == FolderMail.IN && it.text.trim() == t } }

    /** The row for a paper that the person puts in. It is their word that it belongs. */
    fun added(folder: Long, how: String, name: String, now: Long, text: String = "") = FolderMail(folderId = folder, account = "", box = BOX, uid = 0, sender = "", subject = name, at = now, text = text,
        place = FolderMail.IN, byPerson = true, paper = how, filesAt = if (text.isEmpty()) 0 else now)

    /**
     * The entries [l] of the paper [p] as they go into the folder. What the mail or another file of it said already is left out. In a paper
     * that the person found in a drawer, a day that has passed is history and asks for nothing. In Your bills ([bills]) a bill is still owed after
     * its day, so it stays the bill that it is, see [FolderBill.owed].
     */
    fun fit(p: FolderMail, l: List<FolderEntry>, papers: List<FolderMail>, all: List<FolderEntry>, zone: ZoneId, bills: Boolean = false): List<FolderEntry> {
        if (p.added) {
            val day = Instant.ofEpochMilli(p.at).atZone(zone).toLocalDate()
            fun past(e: FolderEntry) = (when (e.kind) { "step" -> FolderCheck.date(e.due); "deadline" -> FolderCheck.date(e.value); else -> null })?.let { it < day } == true
            return l.map { e -> if (past(e) && !(bills && FolderBill.of(e)?.let(FolderBill::owed) == true)) e.copy(kind = "event", value = "", due = "", who = "", label = "") else e }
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
        "step" -> a.who == b.who && a.due == b.due && (a.due.isNotEmpty() || a.label == b.label) && FolderBill.sameBill(a, b)
        "event" -> a.words.equals(b.words, true)
        "appointment" -> Bookings.sameStart(a.value, b.value)
        else -> a.value.filter(Char::isLetterOrDigit).equals(b.value.filter(Char::isLetterOrDigit), true)
    }

    /** A name for a page from the camera, which has none. [taken] are the names there are. */
    fun name(day: LocalDate, taken: Collection<String>): String { val base = "Scan of ${FolderTrip.short(day)} ${day.year}"; return generateSequence(2) { it + 1 }.map { "$base, $it" }.let { more -> (sequenceOf(base) + more).first { it !in taken } } }
}

/**
 * Something of Library that goes into a folder as a copy: a file to keep at [path], or else the words [text]. Taking it out of the folder
 * leaves Library as it is.
 */
data class FolderThing(val name: String, val path: String = "", val text: String = "", /** The file of a chat that this is a copy of, see [PrivatePapers]. */ val from: String = "") {
    companion object {
        /** A document of the app, as the words a person reads in it. A table stays as it is written. */
        fun document(name: String, kind: String, text: String) =
            FolderThing(name, text = if (kind == app.caboose.documents.DocKind.CSV) text.trim() else app.caboose.documents.DocExport.text(name, kind, text).trim())
    }
}
