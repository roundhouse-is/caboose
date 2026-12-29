package app.caboose.folders

import app.caboose.folders.Folder
import app.caboose.mail.*
import app.caboose.net.RhException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.ZonedDateTime

/** What a folder says by itself, and what the person answers: reminders and the follow-up mail. Free of Android like [FolderWork]. */
class FolderCare(private val work: FolderWork) {
    private companion object { val CLOSE_AT: java.time.LocalTime = java.time.LocalTime.of(9, 0) }
    private val dao = work.dao
    private fun now(): ZonedDateTime = Instant.ofEpochMilli(work.clock()).atZone(work.zone)

    private suspend fun state(id: Long): FolderState { val mails = dao.mailsOnce(id); val entries = dao.entriesOnce(id); val told = dao.one(id)?.let { FolderTold.of(it) }; return withContext(Dispatchers.Default) { FolderState(mails, entries, work.zone, cancels = told?.cancels, owed = told?.owed) } }
    /** Worked out beside the thread that draws, since the page asks for it when it opens and Your bills can hold many hundred bills. */
    private suspend fun rules(f: Folder): FolderRemind = withContext(Dispatchers.Default) {
        val s = state(f.id); val told = FolderTold.of(f)
        val journey = if (f.kind != Folder.TRIP) null else TripData.of(f.trip).let { d -> s.frame(d, f.shown, now().toLocalDate())?.let { Journey(it, told.receipts.size) } }
        val trips = if (f.kind == Folder.HEALTH && s.patient.isEmpty()) PackDesk.away(dao, now().toLocalDate(), work.zone) else emptyList()
        FolderRemind(s, told, f.seenAt, now(), work.cards(f.id), journey = journey, trips = trips)
    }

    /** The day a trip folder closes by itself, or null when it does not: another kind, closed already, or still open for what is open. */
    private suspend fun endDay(f: Folder): java.time.LocalDate? {
        if (f.kind != Folder.TRIP || f.state != Folder.KEPT) return null
        val data = TripData.of(f.trip); if (data.closed) return null
        val s = state(f.id); val last = s.frame(data, f.shown, now().toLocalDate())?.last ?: return null
        return TripClose.day(last, (s.openSteps.map { it.due } + s.promisedAll.map { it.value }).map { FolderCheck.date(it) }, FolderTold.of(f).receipts.isNotEmpty())
    }

    /** Closes the trip folders whose time has come. Gives the ones that closed. */
    suspend fun closeAfterTrips(folders: List<Folder>): List<Long> = folders.mapNotNull { f ->
        FolderWork.writing.withLock {
            val g = dao.one(f.id) ?: return@withLock null; val d = endDay(g)?.takeIf { !now().toLocalDate().isBefore(it) } ?: return@withLock null
            dao.setState(g.id, Folder.CLOSED)
            dao.setTrip(g.id, TripData.of(g.trip).copy(closed = true).text)
            dao.setTold(g.id, FolderTold.write(FolderTold.of(g).copy(closedOn = now().toLocalDate().toString())))
            g.id
        }
    }
    private suspend fun note(id: Long, to: (FolderTold) -> FolderTold) { val f = dao.one(id) ?: return; val old = FolderTold.of(f); val new = to(old); if (new != old) dao.setTold(id, FolderTold.write(new)) }
    internal suspend fun looked(id: Long, l: Map<Long, Long>) = note(id) { it.copy(looked = l) }
    suspend fun tell(id: Long, to: (FolderTold) -> FolderTold) = FolderWork.writing.withLock { note(id, to) }
    /** The person says whether the two payments of [key] are one, see [FolderExpenses.twins]. Null takes the answer back. */
    suspend fun samePayment(id: Long, key: String, yes: Boolean?) = tell(id) { t -> t.copy(movedSame = if (yes == null) t.movedSame - key else t.movedSame + (key to yes)) }

    /** A notice for a folder: its [lines], the first [lead] is what it opens at and what its buttons mean. [mail]: a follow-up can be read. [quiet]: it takes the place of the one that is out. [write]: a follow-up can be written. [keys]: the notices it says. */
    class Notice(val folder: Folder, val lines: List<String>, val lead: Nudge, val canMove: Boolean, val mail: Boolean, val quiet: Boolean, val write: Boolean, val keys: List<String> = emptyList())

    /**
     * What has to be said about the folder now, marked as said. Null when there is nothing, in the quiet hours, and after the one notice of the
     * day, unless that one is still [out] and takes in the rest. A booking that changed in its last day may speak up once more, and what the
     * person moved to the evening does. With [mark] false nothing is marked, for [mark].
     */
    suspend fun notice(id: Long, out: Boolean, mark: Boolean = true): Notice? {
        val t = now(); if (FolderRemind.asleep(t)) return null
        val f = dao.one(id)?.takeIf { it.state == Folder.KEPT } ?: return null
        val today = "${t.toLocalDate()}"
        /** What may be said beside the one notice of the day [told]. */
        fun soon(n: Nudge, told: FolderTold) = n.evening || told.more != today && n.urgent(t)
        if (!out && FolderTold.of(f).let { it.day == today && rules(f).due.none { n -> soon(n, it) } }) return null
        return FolderWork.writing.withLock {
            val g = dao.one(id)?.takeIf { it.state == Folder.KEPT } ?: return null; val told = FolderTold.of(g); val r = rules(g)
            val again = told.day == today; val once = again && r.due.any { soon(it, told) }; if (again && !out && !once) return null
            // Beside the one notice of the day only what cannot wait is said once more.
            val l = r.notice.filter { !again || out || soon(it, told) }; if (l.none { it in r.due }) return null
            val all = (r.all.filter { out && again && it.key in told.out } + l).distinctBy { it.about }.sortedBy { it.kind }
            val keys = all.map(Nudge::key)
            if (mark) note(id) { it.say(keys, t.toLocalDate()).copy(day = today, out = keys, more = if (once && l.any { n -> n.urgent(t) }) today else it.more) }
            Notice(g, r.lines(all), all.first(), r.canMove(all.first()), r.ready(all.first()), again && !once, FolderFollow.answered(dao.mailsOnce(id), dao.entriesOnce(id)) != null, keys)
        }
    }

    /** Marks [keys] of a notice as said on today. With [whole] it is also the folder's notice for today and takes the rest with it. */
    suspend fun mark(id: Long, keys: Collection<String>, whole: Boolean) = FolderWork.writing.withLock {
        if (keys.isEmpty()) return@withLock
        val t = now(); val g = dao.one(id)?.takeIf { it.state == Folder.KEPT } ?: return@withLock; val r = rules(g); val today = "${t.toLocalDate()}"
        val marked = r.together(keys)
        val again = FolderTold.of(g).day == today; val once = again && FolderTold.of(g).more != today && r.due.any { it.key in marked && it.urgent(t) }
        note(id) { old ->
            val s = old.say(marked, t.toLocalDate())
            if (whole) s.copy(day = today, out = marked.toList(), more = if (once) today else old.more) else s
        }
    }

    /**
     * Writes the follow-up for a silence that is there now, once, so that it can be read when the person looks. Nobody is called for it. The
     * mailbox was asked just now, because only then can anybody say that no answer came. When the server is away the page writes it.
     */
    suspend fun prepare(id: Long) {
        val f = dao.one(id)?.takeIf { it.state == Folder.KEPT } ?: return; if (FolderRemind.asleep(now())) return
        val new = rules(f).waiting.filter { it.kind == Nudge.Kind.Silence && !it.told }.ifEmpty { return }
        if (dao.mailsOnce(id).any { it.place == FolderMail.IN && !it.own && it.readAt == 0L }) return
        try { draft(id) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        tell(id) { it.say(new.map(Nudge::key), now().toLocalDate()) }
    }

    /** The keys that [keys] speak for, see [FolderRemind.together]. */
    suspend fun together(id: Long, keys: Collection<String>): Set<String> = dao.one(id)?.let { rules(it).together(keys) } ?: keys.toSet()

    /** The notice that was out before the phone was started anew, or null. */
    suspend fun lost(id: Long): Notice? {
        val f = dao.one(id)?.takeIf { it.state == Folder.KEPT } ?: return null; val r = rules(f); val keys = FolderTold.of(f).out
        val l = r.all.filter { it.key in keys && it.due(now()) }.ifEmpty { return null }
        return Notice(f, r.lines(l), l.first(), r.canMove(l.first()), r.ready(l.first()), true, FolderFollow.answered(dao.mailsOnce(id), dao.entriesOnce(id)) != null)
    }

    /** When the folder has the next thing to say. */
    suspend fun next(id: Long): ZonedDateTime? = dao.one(id)?.takeIf { it.state == Folder.KEPT }?.let { f ->
        val close = endDay(f)?.atTime(CLOSE_AT)?.atZone(work.zone)?.takeIf { it > now() }
        listOfNotNull(rules(f).next, close).minOrNull()
    }

    /** The page was opened. What it shows now needs no notice any more. */
    suspend fun seen(id: Long) = FolderWork.writing.withLock {
        val f = dao.one(id)?.takeIf { it.state == Folder.KEPT } ?: return@withLock; val r = rules(f)
        note(id) { it.say(r.due.map(Nudge::key), now().toLocalDate()).copy(out = emptyList()) }
    }

    /**
     * The person did one step, or the next one when [step] is null. A step that they name may also be a bill of which nobody knows whether it is
     * paid. Gives the entry that says so, for [FolderWork.untell], or null when nothing was kept: then nobody may say Done.
     */
    suspend fun done(id: Long, step: Long? = null): Long? = FolderWork.writing.withLock {
        val f = dao.one(id)?.takeIf { it.state == Folder.KEPT } ?: return null
        val s = state(id)
        val e = (if (step != null) s.stepCards.firstOrNull { it.id == step && it.who == "person" && it.sure } else s.next?.takeIf { it.yours }?.entry?.takeIf { it.sure }) ?: return null
        val at = work.clock()
        val done = FolderEntry(folderId = f.id, kind = "event", label = FolderEntry.DONE, words = FolderState.did(e.words), quote = "Done", source = FolderEntry.SAID, sourceId = -at, at = at, fix = FolderEntry.MINE, fixedAt = at, plan = BillMail.paidPlan(e))
        dao.insertEntries(listOf(done)).first().also { work.settled(id); note(id) { it.copy(out = emptyList(), replies = it.replies.filterNot { r -> r.step == e.id }) } }
    }

    /**
     * The person closed the moment of [card]: Picked up, Returned, Done. Gives the entry that says so, for [reopen], or null when it is closed
     * already or gone. Nothing else of the folder changes, so no server is asked.
     */
    suspend fun close(id: Long, card: app.caboose.calendar.MomentCard.Card): Long? = FolderWork.writing.withLock {
        val s = state(id); val word = card.closing.ifEmpty { return null }; val role = Closing.role(card.role); val e = s.given.firstOrNull { it.id == card.entryId } ?: return null
        val stop = FolderTrip.of(s, work.zone, 1)?.stops?.firstOrNull { it.entry.id == e.id }
        val leg = if (card.legType == Closing.APPOINTMENT) Leg(type = Closing.APPOINTMENT, name = e.words) else stop?.leg ?: return null
        val day = (if (role == "end") stop?.endDay else stop?.day) ?: card.day; val time = (if (stop == null) card.time else if (role == "end") stop.endTime else stop.time)?.toString()
        val ids = s.given.filter { it.id in card.sources }.flatMap(s::chain).map { it.id }.distinct()
        if (s.closings.any { it.holds(role, leg, day, time, e.words, ids) }) return null
        val at = work.clock()
        dao.insertEntries(listOf(FolderEntry(folderId = id, kind = Closing.KIND, label = role, words = e.words, value = "$day" + (time?.let { "T$it" } ?: ""), quote = word, source = FolderEntry.SAID, sourceId = -at, at = at,
            fix = FolderEntry.MINE, fixedAt = at, plan = Closing(role, leg, ids).text))).first()
    }

    /** Undo of [close]: the word of the person goes, and all else is as it was. */
    suspend fun reopen(id: Long, closing: Long) = FolderWork.writing.withLock { dao.dropEntries(dao.entriesOnce(id).filter { it.id == closing && it.kind == Closing.KIND }.map { it.id }) }

    /** The person ordered a medicine from its notice: stage collect and ordered today. */
    suspend fun medicineOrdered(id: Long, entryId: Long): FolderEntry? = work.medicineOrdered(id, entryId)?.also { note(id) { it.copy(out = emptyList()) } }

    /** Moves what the reminder is [about], or without it all that the notice says: what ends today to the evening, and all else to tomorrow. */
    suspend fun later(id: Long, about: Collection<String>? = null) = FolderWork.writing.withLock {
        val f = dao.one(id) ?: return@withLock; val r = rules(f); val keys = FolderTold.of(f).out; val at = now().toLocalDateTime()
        val l = about ?: r.all.filter { it.key in keys && r.canMove(it) }.map { it.about }.distinct()
        note(id) { l.fold(it) { t, a -> t.later(a, r.all.firstOrNull { n -> n.about == a }?.let(r::ends), at) } }
    }

    /** The person needs no news of what is open now. It is asked again only about what a later mail brings. Gives what held before, for [neededAgain]. */
    suspend fun notNeeded(id: Long): Long? = FolderWork.writing.withLock {
        val f = dao.one(id)?.takeIf { it.state == Folder.KEPT } ?: return null; val to = rules(f).heard; val was = FolderTold.of(f).unneeded
        note(id) { it.copy(unneeded = to, out = emptyList()) }
        was
    }
    /** Undo of [notNeeded]. */
    suspend fun neededAgain(id: Long, was: Long) = tell(id) { it.copy(unneeded = was) }

    // ---- the reply mail to a question ----

    /** The reply for [stepId] with [option] and the person's own [words]. Kept until the step or the choice changes. */
    suspend fun replyDraft(id: Long, stepId: Long, option: ReplyOption?, words: String): ReplyDraft {
        val f = dao.one(id)?.takeIf { it.state == Folder.KEPT } ?: throw RhException("This folder is closed.")
        val s = state(id); val e = dao.entriesOnce(id).firstOrNull { it.id == stepId } ?: throw RhException("That step is no longer here.")
        val m = FolderReply.source(s, e) ?: throw RhException("That step cannot be answered by mail.")
        val choices = FolderReply.options(e)
        val picked = if (option == null) null else choices.firstOrNull { it.words.equals(option.words, true) && it.quote == option.quote } ?: throw RhException("That choice is no longer in the mail.")
        val said = words.trim().take(1_000)
        val key = FolderReply.choiceKey(picked, said)
        FolderTold.of(f).replies.firstOrNull { it.step == e.id && it.choice == key && it.mail == m.id }?.let { return it }
        val thread = FolderReply.thread(s, m); val input = FolderReply.input(thread, picked, said, work.zone)
        val model = work.model()
        val source = thread.joinToString("\n") { it.text } + "\n" + picked?.words.orEmpty() + "\n" + picked?.quote.orEmpty()
        suspend fun ask() = model.ask(FolderReply.ASK, input).let { FolderReply.taken(it, source, said) }
        val body = ask() ?: ask() ?: throw RhException("Your server wrote nothing that agrees with this mail. Write it yourself or try again.")
        val d = ReplyDraft(e.id, key, m.id, m.sender, FolderReply.subject(m.subject), body)
        note(id) { t -> t.copy(replies = (t.replies.filterNot { it.step == e.id } + d).takeLast(20)) }
        return d
    }

    /** [d] as the call of a mail tool, with the mailbox that received the mail and the thread of that mail. */
    suspend fun replyCall(id: Long, d: ReplyDraft): JsonObject {
        val m = dao.mailsOnce(id).firstOrNull { it.id == d.mail } ?: throw MailToolException("The mail that this answers is no longer in the folder.")
        val l = work.accounts().firstOrNull { it.id == m.account } ?: throw MailToolException("The mailbox of this folder is no longer on this phone.")
        l.trouble?.let { throw MailToolException("${l.name} $it.") }
        val ref = when {
            m.messageId.isBlank() -> null
            m.uid > 0 -> MsgId(l.id, if (m.box == "all") "all" else "inbox", m.uid)
            else -> listOf("inbox", "all").firstNotNullOfOrNull { box -> l.open().list(box, ImapSearch.byId(m.messageId), 1).firstOrNull { it.header.messageId == m.messageId }?.let { MsgId(l.id, box, it.header.uid) } }
        }
        return JsonObject((mapOf("to" to d.to, "subject" to d.subject, "body" to d.body, "account" to l.address) + if (ref == null) emptyMap() else mapOf("reply_to_id" to "$ref")).mapValues { JsonPrimitive(it.value) })
    }

    /** The reply went out, as [messageId]. The folder has it at once, and the step is answered by that mail. */
    suspend fun replySent(id: Long, d: ReplyDraft, messageId: String) = FolderWork.writing.withLock {
        val all = dao.mailsOnce(id); val m = all.firstOrNull { it.id == d.mail } ?: return@withLock
        val own = work.accounts().firstOrNull { it.id == m.account }?.address.orEmpty()
        val at = work.clock()
        val mailId = (if (messageId.isBlank()) null else all.firstOrNull { it.own && it.messageId == messageId }?.id)
            ?: dao.insertMails(listOf(FolderMail(folderId = id, account = m.account, box = "all", uid = 0, messageId = messageId, refs = m.messageId, sender = own, subject = d.subject, at = at,
                text = d.body, own = true, place = FolderMail.IN, byPerson = true, foundAt = at))).single()
        val step = dao.entriesOnce(id).firstOrNull { it.id == d.step }
        if (step != null && step.kind == "step" && step.who == "person" && step.label != "visit" && FolderBill.of(step) == null) {
            val mailAt = dao.mailsOnce(id).firstOrNull { it.id == mailId }?.at ?: at
            val doneAt = maxOf(mailAt, step.at + 1, if (step.mine) step.fixedAt + 1 else 0)
            val done = FolderEntry(folderId = id, kind = "event", label = FolderEntry.DONE, words = FolderState.did(step.words), quote = FolderEntry.ANSWERED, source = FolderEntry.MAIL, sourceId = mailId, at = doneAt)
            if (dao.entriesOnce(id).none { it.label == FolderEntry.DONE && it.source == FolderEntry.MAIL && it.sourceId == mailId && it.words == done.words }) {
                dao.insertEntries(listOf(done))
            }
        }
        work.settled(id); note(id) { it.copy(replies = it.replies.filterNot { r -> r.step == d.step }, out = emptyList()) }
    }

    // ---- the follow-up mail ----

    /** The follow-up for the silence there is now, kept until something changes. Null when there is none, or nobody to write to. */
    suspend fun draft(id: Long): FolderDraft? {
        val f = dao.one(id)?.takeIf { it.state == Folder.KEPT } ?: return null; val s = state(id); val r = rules(f)
        val n = r.open(Nudge.Kind.Silence) ?: return null
        val to = FolderFollow.answered(s.mails, dao.entriesOnce(id)) ?: return null; val facts = FolderFollow.facts(s, f.shown, r.quiet(), r.late); val mark = facts.hashCode()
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
