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
    /** A picture inside a mail from this size on is a photo that someone pasted, not a logo. */
    const val PHOTO = 100L * 1024

    /** The names of the files that came with a mail, as the model is told them. A picture that only makes up the mail's looks is left out. */
    fun attached(files: List<app.caboose.mail.MailFile>): List<String> = files.filter { !it.inline || it.bytes >= PHOTO }.map { app.caboose.mail.MailText.header(it.name).take(120) }.filter { it.isNotBlank() }.distinct().take(PER_MAIL)

    /** Two who write must not share a request, and papers of unknown origin are each of somebody else. */
    fun writer(m: FolderMail) = if (m.added) "paper ${m.id}" else m.sender

    /** True when [m] can be read for entries: a mail always, a paper when its words are there and its mail was read, so that nothing is noted twice. */
    fun ready(m: FolderMail, all: List<FolderMail>) = !m.isPaper || m.filesAt > 0 && m.text.isNotBlank() && (m.added || all.any { it.id == m.part && it.place == FolderMail.IN && it.readAt > 0 })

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
    /** True when [e] counts in a folder with [mails]. A person's entry always counts; a picture's entry follows [PictureLook.keeps] for its speaker row. */
    fun counted(e: FolderEntry, mails: List<FolderMail>): Boolean {
        if (e.source != FolderEntry.MAIL) return true
        val m = mails.firstOrNull { it.id == e.sourceId } ?: return true
        if (!m.isPaper) return true
        return app.caboose.scan.PictureLook.keeps(speaker(m, mails).photoKind, e)
    }
    fun counted(mails: List<FolderMail>, entries: List<FolderEntry>): List<FolderEntry> = entries.filter { counted(it, mails) }
    class Hand(val rows: List<FolderMail>, val handed: Map<Long, Long>)
    fun handOff(before: List<FolderMail>, after: List<FolderMail>): Hand {
        val byId = after.associateBy { it.id }.toMutableMap(); val beforeById = before.associateBy { it.id }; val handed = LinkedHashMap<Long, Long>()
        fun alive(m: FolderMail, rows: Map<Long, FolderMail>) = m.place == FolderMail.IN && (if (m.isPaper && m.part != 0L) rows[m.part]?.place == FolderMail.IN else true)
        for (old in before.filter { it.isPaper && alive(it, beforeById) && byId[it.id]?.let { !alive(it, byId) } == true }) {
            val current = byId[old.id] ?: continue
            if (current.file == 0L || (current.text.isBlank() && current.photoKind.isEmpty() && current.lookedAt <= 0)) continue
            val receiver = byId.values.filter { it.isPaper && alive(it, byId) && it.folderId == current.folderId && it.file == current.file && it.id != current.id }.minByOrNull { it.id } ?: continue
            val filesAt = maxOf(receiver.filesAt, current.filesAt)
            byId[receiver.id] = receiver.copy(text = current.text, reader = current.reader, title = current.title, photoKind = current.photoKind, shows = current.shows,
                lookedAt = current.lookedAt, photoBy = current.photoBy, filesAt = filesAt, readAt = if (current.text.isNotBlank() && current.readAt == 0L) 0 else maxOf(receiver.readAt, current.readAt),
                termsAt = maxOf(receiver.termsAt, current.termsAt, filesAt), termsWhy = if (current.termsAt >= receiver.termsAt) current.termsWhy else receiver.termsWhy)
            byId[current.id] = current.copy(text = "", reader = "", title = "", photoKind = "", shows = "", lookedAt = 0, photoBy = "")
            handed[current.id] = receiver.id
        }
        return Hand(after.map { byId.getValue(it.id) }, handed)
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

/**
 * Something of Library that goes into a folder as a copy: a file to keep at [path], or else the words [text]. Taking it out of the folder
 * leaves Library as it is.
 */
data class FolderThing(val name: String, val path: String = "", val text: String = "") {
    companion object {
        /** A document of the app, as the words a person reads in it. A table stays as it is written. */
        fun document(name: String, kind: String, text: String) =
            FolderThing(name, text = if (kind == app.caboose.documents.DocKind.CSV) text.trim() else app.caboose.documents.DocExport.text(name, kind, text).trim())
    }
}
