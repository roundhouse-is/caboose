package app.caboose.calendar

import app.caboose.data.AppDb
import app.caboose.folders.Folder
import app.caboose.folders.FolderCheck
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderPapers
import app.caboose.folders.PlanCheck
import app.caboose.letters.LetterItem
import app.caboose.letters.LetterNote
import app.caboose.mail.MailText
import app.caboose.shop.ReturnDay
import app.caboose.shop.ShopOrders
import app.caboose.shop.ShopPage
import kotlinx.coroutines.CancellationException
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

/** The extra stores beside folders and calendar: letters, orders and reminders, one read for each source. */
object DaySources {
    const val REMINDER_UNREAD = "Reminders not read."
    const val LETTER_UNREAD = "Letters not read."
    const val ORDER_UNREAD = "Orders not read."
    const val FOLDER_UNREAD = "Folders not read."

    data class Extra(val rows: Map<String, Moments.Read>, val orderIds: Set<Long>)

    private class LetterSource(val messageId: Long, val chat: String, val note: LetterNote)

    private suspend fun letterSources(db: AppDb): List<LetterSource> =
        db.dao().ofKind(LetterNote.KIND).mapNotNull { m -> LetterNote.of(m)?.let { LetterSource(m.id, m.conversationId, it) } }

    private fun ownedReminders(letters: List<LetterSource>): Set<Long> {
        val out = HashSet<Long>()
        for (l in letters) l.note.reminders.forEach { out += it.id }
        return out
    }

    suspend fun reminderRows(db: AppDb, zone: ZoneId, fromMs: Long = Long.MIN_VALUE, toMs: Long = Long.MAX_VALUE,
                            skip: Set<Long> = emptySet()): List<Moments.Row> =
        (if (fromMs == Long.MIN_VALUE && toMs == Long.MAX_VALUE) db.reminders().allOnce() else db.reminders().between(fromMs, toMs))
            .filter { it.id !in skip }
            .map { r ->
                val t = Instant.ofEpochMilli(r.at).atZone(zone)
                Moments.Row(from = "reminder", what = r.text, role = "reminder",
                    start = t.toLocalDate().toString() + "T" + t.toLocalTime().toString().take(5), zoneFrom = "guessed")
            }

    fun hides(f: Folder, locked: (Folder) -> Boolean) = f.kind == Folder.HEALTH && (f.state == Folder.REMOVED || locked(f))

    private suspend fun letterRows(letters: List<LetterSource>, scan: DayLookup.Scan, locked: (Folder) -> Boolean, lockedChat: suspend (String) -> Boolean): List<Moments.Row> {
        val out = ArrayList<Moments.Row>()
        for (source in letters) {
            val m = source.messageId
            val note = source.note
            if (note.doneOn != null) continue
            // One that is only in a chat is as secret as that chat. One that was kept in a folder is told as what the folder holds, until that is removed.
            val kept = scan.folderAny(note.folder).takeIf { note.kept }
            val secret = if (kept != null) hides(kept) { false } else scan.folderAny(note.folder)?.let { hides(it, locked) } == true || lockedChat(source.chat)
            val folderEntries = if (note.kept && note.folder != 0L) scan.folders.flatMap { it.rawEntries } else emptyList()
            for (i in note.letter.items) {
                if (i.doneOn != null) continue
                if (i.kind != LetterItem.APPOINTMENT && i.kind != LetterItem.DAY && i.kind != LetterItem.DO && i.kind != LetterItem.MAY) continue
                if (i.kind != LetterItem.DAY && !i.open) continue
                val d = i.day ?: continue
                val value = i.value.ifBlank { d.toString() }
                if (folderEntries.any { it.source == FolderEntry.LETTER && it.sourceId == -m && (it.value == value || it.was == value) }) continue
                val sure = i.sure
                out += Moments.Row(from = "letter",
                    name = if (secret) "" else note.letter.sender,
                    kind = if (i.kind == LetterItem.APPOINTMENT) "event" else "deadline",
                    what = if (secret) "" else i.words.ifBlank { "Letter" },
                    role = i.kind, start = value,
                    place = if (secret) "" else i.place,
                    zone = "", zoneFrom = "guessed",
                    state = if (sure) "sure" else "unchecked",
                    doubt = if (sure) "" else i.doubt, grounded = true, secret = secret, folderId = if (note.kept) note.folder else 0)
            }
        }
        return out
    }

    private fun orderRows(scan: DayLookup.Scan, zone: ZoneId, now: ZonedDateTime, pages: List<ShopPage>): List<Moments.Row> {
        val today = now.toLocalDate().toString()
        val out = ArrayList<Moments.Row>()
        for (page in pages) {
            val view = scan.folder(page.folderId) ?: continue
            val f = view.folder
            if (f.state != Folder.KEPT && f.state != Folder.CLOSED) continue
            val state = view.state
            val stages = state.timeline.filter { it.kind == "stage" && it.current }
            val delivered = page.receivedAt > 0 || stages.any { it.value == "delivered" }
            val live = state.timeline.filter { it.kind == "expect" || it.kind == "act" || it.kind == "returns" }
                .filter { it.current || !it.sure }
            if (live.isEmpty()) continue
            val name = MailText.header(f.shown)
            // The shop stands only in the app's own name; a name the person gave is the order's title.
            val own = MailText.header(f.name)
            val shop = ShopOrders.shopOf(own).ifBlank { ShopOrders.named(page.shop) }
            val item = (if (f.given.isNotBlank()) name else own.substringAfter(": ", "").trim()).takeIf { it.isNotBlank() && it != page.number }.orEmpty()
            val base = item.ifBlank { shop.ifBlank { "Order" } }
            val rowName = shop.ifBlank { name }
            fun stateOf(e: FolderEntry) = if (e.sure) "sure" else "unchecked"
            fun doubtOf(e: FolderEntry) = if (e.sure) "" else e.doubt
            val seen = HashSet<String>()
            for (e in live) {
                if (!e.sure && e.doubt == FolderEntry.NEW) continue
                fun grounded(start: String) = e.sure || view.state.mail(e)?.let {
                    PlanCheck.dayIn(start, FolderPapers.speaker(it, view.state.mails).text)
                } != false
                if (e.kind != "returns" && !grounded(if (e.kind == "expect") e.value else e.due)) continue
                if (!seen.add(e.kind)) continue
                when (e.kind) {
                    "expect" -> {
                        if (delivered) continue
                        val d = FolderCheck.date(e.value) ?: continue
                        val end = e.due.takeIf { FolderCheck.date(it) != null && it.take(10) != e.value.take(10) }.orEmpty()
                        out += Moments.Row(from = "order", name = rowName, kind = "window",
                            what = e.words.ifBlank { "$base delivery" }, role = "delivery",
                            start = e.value, end = end, zone = "", zoneFrom = "guessed",
                            state = stateOf(e), doubt = doubtOf(e), grounded = grounded(e.value),
                            folderId = f.id, entryId = e.id)
                    }
                    "act" -> {
                        if (delivered) continue
                        val due = e.due.takeIf { FolderCheck.date(it) != null } ?: continue
                        val what = e.words.ifBlank {
                            when (e.value) {
                                "pickup" -> "Pick up $base"
                                "customs" -> "Pay customs for $base"
                                "sign" -> "Sign for $base"
                                else -> "$base needs you"
                            }
                        }
                        out += Moments.Row(from = "order", name = rowName, kind = "deadline",
                            what = what, role = "deadline", start = due, zone = "", zoneFrom = "guessed",
                            state = stateOf(e), doubt = doubtOf(e), grounded = grounded(due),
                            folderId = f.id, entryId = e.id)
                    }
                    "returns" -> {
                        if (page.keepingAt > 0) continue
                        val ordered = stages.filter { it.value == "ordered" }.minByOrNull { it.at }
                            ?.let { Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate().toString() }
                            ?: Instant.ofEpochMilli(f.createdAt).atZone(zone).toLocalDate().toString()
                        val arrival = if (page.receivedAt > 0) Instant.ofEpochMilli(page.receivedAt).atZone(zone).toLocalDate().toString()
                            else stages.filter { it.value == "delivered" }.maxByOrNull { it.at }?.let { Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate().toString() } ?: ""
                        val returns = ReturnDay.Returns(e.value.toIntOrNull() ?: 0, if (e.label == "order") "order" else "delivery", e.label == "none")
                        val ret = ReturnDay.of(returns, ordered, arrival.ifBlank { null }, Locale.getDefault().country, today, page.keepingAt > 0, shop)
                        if (ret.lastDay.isNotBlank()) out += Moments.Row(from = "order", name = rowName, kind = "deadline",
                            what = "Return $base", role = "return", start = ret.lastDay, zone = "", zoneFrom = "guessed",
                            state = stateOf(e), doubt = doubtOf(e),
                            folderId = f.id, entryId = e.id)
                    }
                }
            }
        }
        return out
    }

    suspend fun orderRows(db: AppDb, zone: ZoneId, now: ZonedDateTime): List<Moments.Row> {
        val scan = DayLookup.scan(db, zone)
        return orderRows(scan, zone, now, db.shop().orderPagesOnce())
    }

    /** [lockedChat]: whether a letter of this chat is told without its words. */
    suspend fun extra(db: AppDb, zone: ZoneId, locked: (Folder) -> Boolean, now: ZonedDateTime, scan: DayLookup.Scan?, lockedChat: suspend (String) -> Boolean,
                      fromMs: Long = Long.MIN_VALUE, toMs: Long = Long.MAX_VALUE,
                      before: (suspend (String) -> Unit)? = null): Extra {
        val out = HashMap<String, Moments.Read>()
        var orderIds: Set<Long> = emptySet()
        var letters: List<LetterSource> = emptyList()
        try {
            letters = letterSources(db)
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            out["letter"] = Moments.Read.Unread(LETTER_UNREAD)
        }
        val skip = ownedReminders(letters)
        out["reminder"] = try {
            before?.invoke("reminder")
            Moments.Read.Rows(reminderRows(db, zone, fromMs, toMs, skip + app.caboose.folders.BillPaid.quiet(db)))
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) { Moments.Read.Unread(REMINDER_UNREAD) }
        if (scan == null) {
            out["letter"] = Moments.Read.Unread(LETTER_UNREAD)
            out["order"] = Moments.Read.Unread(ORDER_UNREAD)
            return Extra(out, emptySet())
        }
        if (out["letter"] !is Moments.Read.Unread) {
            out["letter"] = try {
                before?.invoke("letter")
                Moments.Read.Rows(letterRows(letters, scan, locked, lockedChat))
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { Moments.Read.Unread(LETTER_UNREAD) }
        }
        out["order"] = try {
            before?.invoke("order")
            val pages = db.shop().orderPagesOnce()
            orderIds = pages.map { it.folderId }.toSet()
            Moments.Read.Rows(orderRows(scan, zone, now, pages))
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) { Moments.Read.Unread(ORDER_UNREAD) }
        return Extra(out, orderIds)
    }
}
