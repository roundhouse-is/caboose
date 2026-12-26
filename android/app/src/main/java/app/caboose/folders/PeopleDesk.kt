package app.caboose.folders

import android.content.Context
import app.caboose.agent.AgentEvent
import app.caboose.agent.ToolEnv
import app.caboose.data.AppDb
import app.caboose.data.Message
import app.caboose.data.Prefs
import app.caboose.net.Decide
import app.caboose.net.Scored
import app.caboose.agent.StepText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.LocalDate

/** Writes what a chat tells about somebody of Your people onto their page, see [PeopleNote]. */
object PeopleDesk {
    /** No answer waits for these, so they leave room for a server that answers one after the other. */
    private const val JUDGE_MS = 10_000L; private const val READ_MS = 60_000L
    /** So long the folder tool waits for a message that is still being read. */
    private const val ASKED_MS = 15_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /** The last messages that were read or still are, by chat and message. */
    private val going = LinkedHashMap<Pair<String, Long>, Deferred<List<PeopleCard>?>>()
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

    /** Reads [m] and puts what comes of it into its chat. It goes on when the answer has ended. Null when the message is not worth reading. */
    private fun reading(ctx: Context, db: AppDb, m: Message, work: FolderWork, f: Folder, text: String, asked: Boolean): Deferred<List<PeopleCard>?> = synchronized(going) {
        val key = m.conversationId to m.id
        going[key]?.takeIf { it.isActive } ?: scope.async {
            read(ctx, work, f, text, asked, m.id) { db.dao().messagesOnce(m.conversationId).any { it.id == m.id } }?.onEach { c ->
                app.caboose.agent.MadeRows.row(AgentEvent.Offer(c.text()), m.conversationId, System.currentTimeMillis())?.let { placed.tryEmit(it.copy(id = db.dao().insert(it))) }
            }
        }.also { d -> going[key] = d; if (going.size > 20) going -= going.keys.first() }
    }

    /** The folder tool was asked to note [said]. What the message led to already stands. Blank when it says nothing about anybody. */
    suspend fun asked(env: ToolEnv, said: ChatLine): String {
        val m = env.db.dao().messagesOnce(env.chat).firstOrNull { it.id == said.id } ?: return ""
        val work = FolderDesk.work(env.ctx); val f = open(work) ?: return ""
        env.progress("Looking at ${People.NAME}")
        val cards = withTimeoutOrNull(ASKED_MS) {
            val read = synchronized(going) { going[m.conversationId to m.id] }?.await()
            cards(env.db, m).ifEmpty { if (read != null) read else reading(env.ctx, env.db, m, work, f, said.text, asked = true).await().orEmpty() }
        } ?: return StepText.forModel("The message is still being read. A card on the screen shows what is noted from it. Nothing is noted yet. Say so in one short sentence.")
        if (cards.isEmpty()) return ""
        env.acted(); val today = LocalDate.now(work.zone)
        return StepText.forModel(cards.joinToString("\n") { it.tail(today) })
    }

    private suspend fun read(ctx: Context, work: FolderWork, f: Folder, text: String, asked: Boolean, message: Long, there: suspend () -> Boolean): List<PeopleCard>? = try {
        val book = book(work, f); val today = LocalDate.now(work.zone)
        if (text.length > PeopleNote.LONGEST) null else {
            val decide = Decide.of(Prefs.get(ctx).value); val state = buildJsonObject { put("message", text) }
            val got = decide.scores(buildJsonObject { put("other", Decide.noul(PeopleNote.OTHER)); put("worth", Decide.noul(PeopleNote.WORTH)); put("private", Decide.noul(PeopleNote.PRIVATE)); put("doubt", Decide.noul(PeopleNote.DOUBT)) }, state, JUDGE_MS, "interactive") as? Scored.Of
            val say = got?.let { g -> PeopleNote.Say(g.p("other") ?: return@let null, g.p("worth") ?: return@let null, g.p("private") ?: return@let null, g.p("doubt") ?: return@let null) }
            if (!asked && !PeopleNote.reads(text, book, say)) null else {
                val raw = withTimeoutOrNull(READ_MS) { work.model().ask(PeopleNote.SYSTEM, PeopleNote.input(text, today)) }.orEmpty()
                PeopleNote.of(raw, text, book, today, say).orEmpty().map { x ->
                    if (x.options.isEmpty() || x.state == PeopleNote.WHICH) x else PeopleNote.settled(x, (decide.scores(buildJsonObject { put(Decide.ONE, PeopleNote.whose(x, today, x.options.mapNotNull { book.person(it)?.name })) }, state, JUDGE_MS, "interactive") as? Scored.Of)?.odds())
                }.let { l -> if (there()) l else emptyList() }.mapNotNull { x ->
                    val card = PeopleCard(f.id, f.createdAt, x.state, x.person, x.name, x.notes, x.options, x.secret, message = message)
                    if (x.state == PeopleNote.KEEP) keep(work, card, x.person) else card
                }
            }
        }
    } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }

    /** Writes what [card] has onto the page of [person], 0 for somebody new of that name. Null when it cannot be written. */
    private suspend fun keep(work: FolderWork, card: PeopleCard, person: Long): PeopleCard? {
        val f = work.dao.one(card.folder)?.takeIf { it.createdAt == card.createdAt && it.state == Folder.KEPT } ?: return null
        val people = PeopleWork(work); val added = ArrayList<Long>(); val was = ArrayList<FolderEntry>()
        suspend fun save(change: List<FolderEntry> = emptyList(), add: List<FolderEntry> = emptyList()) = people.save(f.id, change, add)?.also { added += it.added; was += it.entries } != null
        val id = if (person > 0) person else { if (!save(add = listOf(FolderEntry(kind = People.PERSON, value = card.name, quote = "")))) return null; added.single() }
        val p = book(work, f).person(id) ?: return null
        val (change, add) = PeopleNote.entries(card.notes, p)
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
