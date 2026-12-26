package app.caboose.folders

import android.content.Context
import app.caboose.agent.AgentEvent
import app.caboose.agent.ToolEnv
import app.caboose.data.AppDb
import app.caboose.data.Message
import app.caboose.data.Prefs
import app.caboose.net.Decide
import app.caboose.net.Scored
import app.caboose.ui.GatewayLink
import app.caboose.ui.Link
import app.caboose.agent.StepText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.LocalDate

/** Writes what a chat tells about somebody of Your people onto their page, see [PeopleNote]. */
object PeopleDesk {
    /** No answer waits for these, so they leave room for a server that answers one after the other. */
    private const val JUDGE_MS = 10_000L; private const val READ_MS = 60_000L
    /** So long the folder tool waits for a message that is still being read. */
    private const val ASKED_MS = 15_000L
    /** So long an opening waits for a server. After that the next opening tries. */
    private const val SERVER_MS = 60_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /** What came of reading one: null [cards] when it is not worth reading, and [failed] when nobody answered. */
    private class Read(val cards: List<PeopleCard>?, val failed: Boolean = false)
    /** The last messages that were read or still are, by chat and message. */
    private val going = LinkedHashMap<Pair<String, Long>, Deferred<Read>>()
    /** The cards as they come into a chat, for Live, which shows what it is handed. */
    val placed = MutableSharedFlow<Message>(extraBufferCapacity = 8)

    private suspend fun open(work: FolderWork): Folder? = work.dao.allOnce().firstOrNull { it.isPeople && it.state == Folder.KEPT }
    private suspend fun book(work: FolderWork, f: Folder) = People.Book(work.dao.entriesOnce(f.id), LocalDate.now(work.zone), work.zone)

    /** The cards that the message [m] of the user led to, so that a second try neither notes nor asks twice. */
    private suspend fun cards(db: AppDb, m: Message): List<PeopleCard> = db.dao().messagesOnce(m.conversationId).filter { it.kind == FolderTool.KIND }.mapNotNull { PeopleCard.of(it.content) }.filter { it.message == m.id }

    /**
     * Has the newest message [m] of a chat read beside the answer, and gives the lines for its tail: what came of the messages before, and which people
     * of the list this one names. No server is asked for them. Blank when it is about none of them.
     */
    suspend fun hear(ctx: Context, db: AppDb, chat: String, m: Message?): String {
        if (m == null || m.kind != "text") return ""
        val work = FolderDesk.work(ctx); val f = open(work) ?: return ""; val today = LocalDate.now(work.zone)
        val text = FolderTool.lines(listOf(m)).singleOrNull()?.takeIf { !it.pasted }?.text ?: return ""
        val cards = cards(db, m); if (cards.isEmpty()) reading(ctx, db, m, work, f, text, asked = false)
        val msgs = db.dao().messagesOnce(chat); val before = msgs.lastOrNull { it.role == "user" && it.id < m.id }?.id ?: 0
        val news = msgs.filter { it.kind == FolderTool.KIND && it.id in before..m.id }.mapNotNull { PeopleCard.of(it.content)?.news(today) }
        val said = news + cards.map { it.tail(today) }.ifEmpty { listOf(PeopleNote.beside(book(work, f).there(text).take(3).map { it.name })).filter { it.isNotEmpty() } }
        return said.joinToString("") { "\n\n[$it]" }
    }

    /** Reads [m] and puts what comes of it into its chat. It goes on when the answer has ended. A message that is not read to its end waits in [PeopleWaits], unless this is the second time. */
    private fun reading(ctx: Context, db: AppDb, m: Message, work: FolderWork, f: Folder, text: String, asked: Boolean, again: Boolean = false): Deferred<Read> = synchronized(going) {
        val key = m.conversationId to m.id
        going[key]?.takeIf { it.isActive } ?: scope.async {
            PeopleWaits.put(ctx, PeopleWaits.One(m.conversationId, m.id, asked, again))
            val got = read(ctx, work, f, text, asked, m) { db.dao().messagesOnce(m.conversationId).any { it.id == m.id } }
            got.cards?.forEach { c ->
                app.caboose.agent.MadeRows.row(AgentEvent.Offer(c.text()), m.conversationId, System.currentTimeMillis())?.let { placed.tryEmit(it.copy(id = db.dao().insert(it))) }
            }
            if (!got.failed || again) PeopleWaits.drop(ctx, m.conversationId, m.id)
            got
        }.also { d -> going[key] = d; if (going.size > 20) going -= going.keys.first() }
    }

    /** At the opening of the app: reads once more what was not read to its end, because the app was killed or no server answered. It waits for a server first. */
    fun open(ctx: Context) {
        val left = PeopleWaits.all(ctx); if (left.isEmpty()) return
        scope.launch {
            withTimeoutOrNull(SERVER_MS) { GatewayLink.chat().first { it.link == Link.Ok } } ?: return@launch
            val db = AppDb.get(ctx); val work = FolderDesk.work(ctx)
            for (one in left) {
                if (synchronized(going) { going[one.chat to one.message]?.isActive == true } || one !in PeopleWaits.all(ctx)) continue
                val m = db.dao().messagesOnce(one.chat).firstOrNull { it.id == one.message }; val text = m?.let { FolderTool.lines(listOf(it)).singleOrNull() }?.text; val f = open(work)
                if (one.again || text == null || f == null || cards(db, m).isNotEmpty()) PeopleWaits.drop(ctx, one.chat, one.message) else reading(ctx, db, m, work, f, text, one.asked, again = true).await()
            }
        }
    }

    /** The folder tool was asked to note [said]. What the message led to already stands. Blank when it says nothing about anybody. */
    suspend fun asked(env: ToolEnv, said: ChatLine): String {
        val m = env.db.dao().messagesOnce(env.chat).firstOrNull { it.id == said.id } ?: return ""
        val work = FolderDesk.work(env.ctx); val f = open(work) ?: return ""
        env.progress("Looking at ${People.NAME}")
        val cards = withTimeoutOrNull(ASKED_MS) {
            val read = synchronized(going) { going[m.conversationId to m.id] }?.await()
            cards(env.db, m).ifEmpty { read?.cards ?: reading(env.ctx, env.db, m, work, f, said.text, asked = true).await().let { if (it.failed) null else it.cards.orEmpty() } }
        } ?: return LATER
        if (cards.isEmpty()) return ""
        env.acted(); val today = LocalDate.now(work.zone)
        return StepText.forModel(cards.joinToString("\n") { it.tail(today) })
    }

    private val LATER = StepText.forModel("The message is still being read. A card on the screen shows what is noted from it. Nothing is noted yet. Say so in one short sentence.")

    private suspend fun read(ctx: Context, work: FolderWork, f: Folder, text: String, asked: Boolean, m: Message, there: suspend () -> Boolean): Read = try {
        // "Tomorrow" is told from the day of the message.
        val book = book(work, f); val today = Instant.ofEpochMilli(m.createdAt).atZone(work.zone).toLocalDate()
        if (text.length > PeopleNote.LONGEST) Read(null) else {
            val decide = Decide.of(Prefs.get(ctx).value); val state = buildJsonObject { put("message", text) }
            val got = decide.scores(buildJsonObject { put("other", Decide.noul(PeopleNote.OTHER)); put("worth", Decide.noul(PeopleNote.WORTH)); put("private", Decide.noul(PeopleNote.PRIVATE)); put("doubt", Decide.noul(PeopleNote.DOUBT)); put("plain", Decide.noul(PeopleNote.PLAIN)) }, state, JUDGE_MS, "interactive")
            val say = (got as? Scored.Of)?.let { g -> PeopleNote.Say(g.p("other") ?: return@let null, g.p("worth") ?: return@let null, g.p("private") ?: return@let null, g.p("doubt") ?: return@let null, g.p("plain") ?: return@let null) }
            // Without a word of the decision model nobody knows whether somebody new is meant.
            if (!asked && !PeopleNote.reads(text, book, say)) Read(null, failed = got is Scored.Silent) else {
                val raw = withTimeoutOrNull(READ_MS) { work.model().ask(PeopleNote.SYSTEM, PeopleNote.input(text, today)) }.orEmpty()
                val found = PeopleNote.of(raw, text, book, today, say)
                if (found == null) Read(null, failed = true) else Read(found.map { x ->
                    if (x.options.isEmpty() || x.state == PeopleNote.WHICH) x else PeopleNote.settled(x, (decide.scores(buildJsonObject { put(Decide.ONE, PeopleNote.whose(x, today, PeopleNote.names(x, book))) }, state, JUDGE_MS, "interactive") as? Scored.Of)?.odds())
                }.let { l -> if (there()) l else emptyList() }.map {
                    // From a chat on private notes nothing goes to an open page without a tap.
                    if (it.state == PeopleNote.KEEP && PrivateNotes.of(ctx, m.conversationId) > 0) it.copy(state = PeopleNote.ASK) else it
                }.mapNotNull { x ->
                    val card = PeopleCard(f.id, f.createdAt, x.state, x.person, x.name, x.notes, x.options, x.secret, message = m.id)
                    if (x.state == PeopleNote.KEEP) keep(work, card, x.person) else card
                })
            }
        }
    } catch (e: CancellationException) { throw e } catch (_: Exception) { Read(null, failed = true) }

    /** Writes what [card] has onto the page of [person], 0 for somebody new of that name. Null when it cannot be written. */
    private suspend fun keep(work: FolderWork, card: PeopleCard, person: Long): PeopleCard? {
        val f = work.dao.one(card.folder)?.takeIf { it.createdAt == card.createdAt && it.state == Folder.KEPT } ?: return null
        val people = PeopleWork(work); val added = ArrayList<Long>(); val was = ArrayList<FolderEntry>()
        suspend fun save(change: List<FolderEntry> = emptyList(), add: List<FolderEntry> = emptyList()) = people.save(f.id, change, add)?.also { added += it.added; was += it.entries } != null
        val id = if (person > 0) person else { if (!save(add = listOf(FolderEntry(kind = People.PERSON, value = card.name, quote = "")))) return null; added.single() }
        val p = book(work, f).person(id) ?: return null
        if (card.secret) {
            for (n in card.notes) added += people.keepPrivate(f.id, id, n.words)?.newNotes.orEmpty().map { -it }
            if (added.none { it < 0 }) return null
            // Its words are behind the lock now, so the card has them no more.
            return card.copy(state = PeopleCard.KEPT, person = id, name = p.name, notes = emptyList(), options = emptyList(), added = added,
                wrote = work.dao.entriesOnce(f.id).filter { it.id in added } + work.dao.privateOnce(f.id).filter { -it.id in added }.map(PeopleCard::stands))
        }
        val (change, add) = PeopleNote.entries(card.notes, p, LocalDate.now(work.zone))
        if (change.isNotEmpty() && !save(change = change)) return null
        for (l in add) if (!save(add = l)) return null
        if (added.isEmpty() && was.isEmpty()) return null
        val ids = added + was.map { it.id }
        return card.copy(state = PeopleCard.KEPT, person = id, name = p.name, options = emptyList(), added = added, was = was, wrote = work.dao.entriesOnce(f.id).filter { it.id in ids })
    }

    /** A tap on the card [m]: what it has goes to [person], 0 for somebody new. Gives the message as it is now. */
    suspend fun choose(ctx: Context, db: AppDb, m: Message, person: Long): Message? {
        val card = PeopleCard.of(m.content)?.takeIf { it.state != PeopleCard.KEPT && it.state != PeopleCard.UNDONE } ?: return null
        val kept = keep(FolderDesk.work(ctx), card, person) ?: return null
        return m.copy(content = kept.copy(tapped = true).text()).also { db.dao().update(it) }
    }

    /** Takes back what the card [m] wrote and nobody changed since. Gives the message as it is now. */
    suspend fun undo(ctx: Context, db: AppDb, m: Message, tapped: Boolean = true): Message? {
        val card = PeopleCard.of(m.content)?.takeIf { it.state == PeopleCard.KEPT } ?: return null
        val back = PeopleWork(FolderDesk.work(ctx)).back(card) ?: return null
        return m.copy(content = card.copy(state = PeopleCard.UNDONE, added = emptyList(), was = emptyList(), wrote = emptyList(), tapped = tapped, stay = back.stay, all = back.all).text()).also { db.dao().update(it) }
    }
}
