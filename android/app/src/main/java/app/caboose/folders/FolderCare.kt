package app.caboose.folders

import app.caboose.folders.Folder
import app.caboose.mail.*
import app.caboose.net.RhException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.ZonedDateTime

/** What a folder says by itself, and what the person answers: reminders and the follow-up mail. Free of Android like [FolderWork]. */
class FolderCare(private val work: FolderWork) {
    private val dao = work.dao
    private fun now(): ZonedDateTime = Instant.ofEpochMilli(work.clock()).atZone(work.zone)

    private suspend fun state(id: Long) = FolderState(dao.mailsOnce(id), dao.entriesOnce(id), work.zone)
    private suspend fun rules(f: Folder) = FolderRemind(state(f.id), FolderTold.of(f), f.seenAt, now(), work.cards(f.id))
    private suspend fun note(id: Long, to: (FolderTold) -> FolderTold) { val f = dao.one(id) ?: return; val old = FolderTold.of(f); val new = to(old); if (new != old) dao.setTold(id, FolderTold.write(new)) }
    suspend fun tell(id: Long, to: (FolderTold) -> FolderTold) = FolderWork.writing.withLock { note(id, to) }

    /** A notice for a folder: its [lines], the first [lead] is what it opens at and what its buttons mean. [mail]: a follow-up can be read. [quiet]: it takes the place of the one that is out. */
    class Notice(val folder: Folder, val lines: List<String>, val lead: Nudge, val canMove: Boolean, val mail: Boolean, val quiet: Boolean)

    /**
     * What has to be said about the folder now, marked as said. Null when there is nothing, in the quiet hours, and after the one notice of the
     * day, unless that one is still [out] and takes in the rest. A booking that changed in its last day may speak up once more. [looked]: the mailbox was asked just now, and only then can anybody say that no answer came.
     */
    suspend fun notice(id: Long, looked: Boolean, out: Boolean): Notice? {
        val t = now(); if (FolderRemind.asleep(t)) return null
        val f = dao.one(id)?.takeIf { it.state == Folder.KEPT } ?: return null
        val today = "${t.toLocalDate()}"
        if (!out && FolderTold.of(f).let { it.day == today && (it.more == today || rules(f).due.none { n -> n.urgent(t) }) }) return null
        val silent = rules(f).notice.any { it.kind == Nudge.Kind.Silence }
        val sure = looked && dao.mailsOnce(id).none { it.place == FolderMail.IN && !it.own && it.readAt == 0L }
        // Written before the notice, which says that it is ready. When the server is away the page writes it.
        if (silent && sure) try { draft(id) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        return FolderWork.writing.withLock {
            val g = dao.one(id)?.takeIf { it.state == Folder.KEPT } ?: return null; val told = FolderTold.of(g); val r = rules(g)
            val again = told.day == today; val once = again && told.more != today && r.due.any { it.urgent(t) }; if (again && !out && !once) return null
            // Beside the one notice of the day only what cannot wait is said once more.
            val l = r.notice.filter { (it.kind != Nudge.Kind.Silence || sure) && (!again || out || it.urgent(t)) }; if (l.none { it in r.due }) return null
            val all = (r.all.filter { out && again && it.key in told.out } + l).distinctBy { it.about }.sortedBy { it.kind }
            note(id) { it.say(all.map(Nudge::key), t.toLocalDate()).copy(day = today, out = all.map(Nudge::key), more = if (once) today else it.more) }
            Notice(g, r.lines(all), all.first(), r.canMove(all.first()), r.ready(all.first()), again && !once)
        }
    }

    /** The notice that was out before the phone was started anew, or null. */
    suspend fun lost(id: Long): Notice? {
        val f = dao.one(id)?.takeIf { it.state == Folder.KEPT } ?: return null; val r = rules(f); val keys = FolderTold.of(f).out
        val l = r.all.filter { it.key in keys && it.due(now()) }.ifEmpty { return null }
        return Notice(f, r.lines(l), l.first(), r.canMove(l.first()), r.ready(l.first()), true)
    }

    /** When the folder has the next thing to say. */
    suspend fun next(id: Long): ZonedDateTime? = dao.one(id)?.takeIf { it.state == Folder.KEPT }?.let { rules(it).next }

    /** The page was opened. What it shows now needs no notice any more. */
    suspend fun seen(id: Long) = FolderWork.writing.withLock {
        val f = dao.one(id)?.takeIf { it.state == Folder.KEPT } ?: return@withLock; val r = rules(f)
        note(id) { it.say(r.due.map(Nudge::key), now().toLocalDate()).copy(out = emptyList()) }
    }

    /** The person did what was asked of them. Gives the entry that says so, for [FolderWork.untell], or null when it was not their turn. */
    suspend fun done(id: Long): Long? = FolderWork.writing.withLock {
        val f = dao.one(id)?.takeIf { it.state == Folder.KEPT } ?: return null
        val step = state(id).next?.takeIf { it.yours }?.entry?.takeIf { it.sure } ?: return null; val at = work.clock()
        val e = FolderEntry(folderId = f.id, kind = "event", label = FolderEntry.DONE, words = FolderState.did(step.words), quote = "Done", source = FolderEntry.SAID, sourceId = -at, at = at, fix = FolderEntry.MINE, fixedAt = at)
        dao.insertEntries(listOf(e)).first().also { work.settled(id); note(id) { it.copy(out = emptyList()) } }
    }

    /** The person ordered a medicine from its notice: stage collect and ordered today. */
    suspend fun medicineOrdered(id: Long, entryId: Long): FolderEntry? = work.medicineOrdered(id, entryId)?.also { note(id) { it.copy(out = emptyList()) } }

    /** Moves what the reminder is [about] by [days], or without it all that the notice says. */
    suspend fun later(id: Long, about: String? = null, days: Long = 1) = FolderWork.writing.withLock {
        val f = dao.one(id) ?: return@withLock; val r = rules(f); val to = now().toLocalDate().plusDays(days); val keys = FolderTold.of(f).out
        val l = if (about != null) listOf(about) else r.all.filter { it.key in keys && r.canMove(it) }.map { it.about }.distinct()
        note(id) { l.fold(it) { t, a -> t.move(a, to) } }
    }

    // ---- the follow-up mail ----

    /** The follow-up for the silence there is now, kept until something changes. Null when there is none, or nobody to write to. */
    suspend fun draft(id: Long): FolderDraft? {
        val f = dao.one(id)?.takeIf { it.state == Folder.KEPT } ?: return null; val s = state(id); val r = rules(f)
        val n = r.notice.firstOrNull { it.kind == Nudge.Kind.Silence } ?: r.open(Nudge.Kind.Silence) ?: return null
        val to = FolderFollow.answered(s.mails) ?: return null; val facts = FolderFollow.facts(s, f.shown, r.quiet(), r.late); val mark = facts.hashCode()
        FolderTold.of(f).draft?.takeIf { it.about == n.about && it.facts == mark }?.let { return it }
        val m = work.model(); val input = MailText.wrap(MailView("folder", "The folder", f.shown, "", facts))
        suspend fun ask() = FolderFollow.taken(s, m.ask(FolderFollow.ASK, input))
        val body = ask() ?: ask() ?: throw RhException("Your server wrote nothing that agrees with this folder. Try again.")
        val subject = "Re: " + to.subject.replace(FolderWork.reply, "").trim(); val case = FolderFollow.case(s)
        val whole = if (case == null || FolderCheck.has(body, case)) body else "$body\n\n$case"
        val d = FolderDraft(n.about, mark, to.id, to.sender, subject, whole)
        tell(id) { it.copy(draft = d) }
        return d
    }

    /** [d] as the call of a mail tool, so that it goes the same way as every mail. The mail that it answers is looked up, since numbers change. */
    suspend fun call(id: Long, d: FolderDraft): JsonObject {
        val m = dao.mailsOnce(id).firstOrNull { it.id == d.mail } ?: throw MailToolException("The mail that this answers is no longer in the folder.")
        val l = work.accounts().firstOrNull { it.id == m.account } ?: throw MailToolException("The mailbox of this folder is no longer on this phone.")
        l.trouble?.let { throw MailToolException("${l.name} $it.") }
        val ref = if (m.messageId.isBlank()) null else listOf("inbox", "all").firstNotNullOfOrNull { box -> l.open().list(box, ImapSearch.byId(m.messageId), 1).firstOrNull { it.header.messageId == m.messageId }?.let { MsgId(l.id, box, it.header.uid) } }
        return JsonObject((mapOf("to" to d.to, "subject" to d.subject, "body" to d.body, "account" to l.address) + if (ref == null) emptyMap() else mapOf("reply_to_id" to "$ref")).mapValues { JsonPrimitive(it.value) })
    }

    /** The mail went out, as [messageId]. The folder has it at once, and the copy that a later look finds is known by that id. */
    suspend fun sent(id: Long, d: FolderDraft, messageId: String) = FolderWork.writing.withLock {
        val all = dao.mailsOnce(id); val m = all.firstOrNull { it.id == d.mail } ?: return@withLock; val own = work.accounts().firstOrNull { it.id == m.account }?.address.orEmpty()
        if (all.none { it.messageId == messageId }) dao.insertMails(listOf(FolderMail(folderId = id, account = m.account, box = "all", uid = 0, messageId = messageId, refs = m.messageId, sender = own, subject = d.subject, at = work.clock(),
            text = d.body, own = true, place = FolderMail.IN, foundAt = work.clock())))
        work.settled(id); note(id) { it.copy(draft = null, out = emptyList()) }
    }
}
