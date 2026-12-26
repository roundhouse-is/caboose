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
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.LocalDate

/** Writes what a chat tells about somebody of Your people onto their page, see [PeopleNote]. */
object PeopleDesk {
    /** For the answer of the decision model, and for the reading of the sentence. The answer of the chat waits for both. */
    private const val JUDGE_MS = 3_000L; private const val READ_MS = 10_000L

    private suspend fun open(work: FolderWork): Folder? = work.dao.allOnce().firstOrNull { it.isPeople && it.state == Folder.KEPT }
    private suspend fun book(work: FolderWork, f: Folder) = People.Book(work.dao.entriesOnce(f.id), LocalDate.now(work.zone), work.zone)

    /** The cards that the message [m] of the user led to, so that a second try neither notes nor asks twice. */
    private suspend fun cards(db: AppDb, m: Message): List<PeopleCard> = db.dao().messagesOnce(m.conversationId).filter { it.kind == FolderTool.KIND }.let { l ->
        l.filter { it.id > m.id }.mapNotNull { PeopleCard.of(it.content) }
    }

    /**
     * Reads the newest message [m] of a chat and gives the lines for its tail: what was noted, that a card asks, what was tapped on the card before,
     * or which people of the list the message names. Blank when it is about none of them.
     */
    suspend fun hear(ctx: Context, db: AppDb, chat: String, m: Message?, voice: Boolean, emit: suspend (AgentEvent) -> Unit): String {
        if (m == null || m.kind != "text") return ""
        val work = FolderDesk.work(ctx); val f = open(work) ?: return ""; val today = LocalDate.now(work.zone)
        val text = FolderTool.lines(listOf(m)).singleOrNull()?.takeIf { !it.pasted }?.text ?: return ""
        val cards = cards(db, m).ifEmpty { read(ctx, work, f, text, asked = false) { emit(AgentEvent.Working(it)) }.onEach { emit(AgentEvent.Offer(it.text())) } }
        val msgs = db.dao().messagesOnce(chat); val before = msgs.lastOrNull { it.role == "user" && it.id < m.id }?.id ?: 0
        val news = msgs.filter { it.kind == FolderTool.KIND && it.id in before..m.id }.mapNotNull { PeopleCard.of(it.content)?.news(today)?.ifEmpty { null } }
        val said = news + cards.map { it.tail(today) }.ifEmpty {
            // Only the names that were typed. What is written on the pages stays there until the folder tool is asked.
            val book = book(work, f); book.there(text).take(3).map { "${it.name} is in the user's folder ${People.NAME}. If the answer depends on what the user wrote there, call ${FolderTool.NAME} with the name ${People.NAME} and search ${it.name}." }
        }
        return said.joinToString("") { "\n\n[$it]" }
    }

    /** The folder tool was asked to note [said]. What the message led to already stands. Blank when it says nothing about anybody. */
    suspend fun asked(env: ToolEnv, said: ChatLine): String {
        val m = env.db.dao().messagesOnce(env.chat).firstOrNull { it.id == said.id } ?: return ""
        val work = FolderDesk.work(env.ctx); val f = open(work) ?: return ""
        val cards = cards(env.db, m).ifEmpty { read(env.ctx, work, f, said.text, asked = true) { env.progress(it) }.onEach { env.show(AgentEvent.Offer(it.text())); env.acted() } }
        val today = LocalDate.now(work.zone)
        return cards.joinToString("\n") { it.tail(today) }.let { if (it.isEmpty()) "" else StepText.forModel(it) }
    }

    private suspend fun read(ctx: Context, work: FolderWork, f: Folder, text: String, asked: Boolean, working: suspend (String) -> Unit): List<PeopleCard> = try {
        val book = book(work, f); val today = LocalDate.now(work.zone)
        if (text.length > PeopleNote.LONGEST) emptyList() else {
            val decide = Decide.of(Prefs.get(ctx).value); val state = buildJsonObject { put("message", text) }
            val got = decide.scores(buildJsonObject { put("other", Decide.noul(PeopleNote.OTHER)); put("worth", Decide.noul(PeopleNote.WORTH)); put("private", Decide.noul(PeopleNote.PRIVATE)) }, state, JUDGE_MS, "interactive") as? Scored.Of
            val say = got?.let { g -> PeopleNote.Say(g.p("other") ?: return@let null, g.p("worth") ?: return@let null, g.p("private") ?: return@let null) }
            if (!asked && !PeopleNote.reads(text, book, say)) emptyList() else {
                working("Looking at ${People.NAME}")
                val raw = withTimeoutOrNull(READ_MS) { work.model().ask(PeopleNote.SYSTEM, PeopleNote.input(text, today)) }.orEmpty()
                PeopleNote.of(raw, text, book, today, say).orEmpty().map { x ->
                    if (x.options.isEmpty() || x.state == PeopleNote.WHICH) x else PeopleNote.settled(x, (decide.scores(buildJsonObject { put(Decide.ONE, PeopleNote.whose(x, today, x.options.mapNotNull { book.person(it)?.name })) }, state, JUDGE_MS, "interactive") as? Scored.Of)?.odds())
                }.mapNotNull { x ->
                    val card = PeopleCard(f.id, f.createdAt, x.state, x.person, x.name, x.notes, x.options, x.secret)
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
        return card.copy(state = PeopleCard.KEPT, person = id, name = p.name, options = emptyList(), added = added, was = was)
    }

    /** A tap on the card [m]: what it has goes to [person], 0 for somebody new. Gives the message as it is now. */
    suspend fun choose(ctx: Context, db: AppDb, m: Message, person: Long): Message? {
        val card = PeopleCard.of(m.content)?.takeIf { it.state != PeopleCard.KEPT && it.state != PeopleCard.UNDONE } ?: return null
        val kept = keep(FolderDesk.work(ctx), card, person) ?: return null
        return m.copy(content = kept.copy(tapped = true).text()).also { db.dao().update(it) }
    }

    /** Takes back what the card [m] wrote. Gives the message as it is now. */
    suspend fun undo(ctx: Context, db: AppDb, m: Message, tapped: Boolean = true): Message? {
        val card = PeopleCard.of(m.content)?.takeIf { it.state == PeopleCard.KEPT } ?: return null
        val work = FolderDesk.work(ctx); val f = work.dao.one(card.folder)?.takeIf { it.createdAt == card.createdAt } ?: return null
        PeopleWork(work).undo(f.id, FolderWork.Was(card.was, card.added))
        return m.copy(content = card.copy(state = PeopleCard.UNDONE, added = emptyList(), was = emptyList(), tapped = tapped).text()).also { db.dao().update(it) }
    }
}
