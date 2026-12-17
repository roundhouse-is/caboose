package app.caboose.folders

import android.content.Context
import app.caboose.agent.AgentEvent
import app.caboose.agent.Budget
import app.caboose.agent.ToolDef
import app.caboose.agent.ToolEnv
import app.caboose.data.Message
import app.caboose.mail.*
import app.caboose.net.RhException
import app.caboose.ui.FolderWords
import app.caboose.ui.Quote
import app.caboose.ui.splitDocs
import app.caboose.vision.Look
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

/**
 * The folders in a chat: asking one, telling it something, and starting one. The text is fixed and names no folder, so the front of the
 * prompt stays the same. What a folder holds comes only as a result, and what the person says is taken from their own message, not from the call.
 */
object FolderTool {
    const val NAME = "folder"
    /** The kind of the message that holds the card. */
    const val KIND = "folder"
    private const val READ = "read"; private const val NOTE = "note"; private const val START = "start"; private const val UNDO = "undo"

    private val schema = buildJsonObject {
        fun p(s: String, vararg of: String) = buildJsonObject { put("type", "string"); if (of.isNotEmpty()) put("enum", JsonArray(of.map(::JsonPrimitive))); put("description", s) }
        put("type", "object")
        put("properties", buildJsonObject {
            put("action", p("read: what a folder says. For every question, also about a day, an amount, a number or a booking in it. note: the user tells what happened, what was promised or what they did or decided, also when you do not know whether there is a folder for it. Never for a question. start: only when the user asks to keep track of a new matter, not when they tell what happened: that is note. It finds the mails itself and shows a card on which the user decides. undo: the user takes back what was noted last", READ, NOTE, START, UNDO))
            put("name", p("The folder: its name, its id or a case number. Leave it out to get all their names. For start a short name in the user's words, like Laptop repair"))
            put("search", p("For start: words to find its mails by, up to 4, with commas between them: sender, product or number, in the language of the mails. For read: words to find in its mails, when the folder itself does not say it"))
            put("words", p("For note: the sentence of the user, copied sign by sign"))
        })
        put("required", JsonArray(listOf(JsonPrimitive("action"))))
    }

    val def = ToolDef(NAME, NAME, "The user's folders, one for each matter that goes on for a while, like a repair, a claim or a trip. Use it when they ask where a matter stands or about a day, a number or a booking in it, such as when their flight leaves, when they tell what happened in it, and when they want to keep track of one, also before any search in their mails. " +
        "A folder holds what the mails about the matter and the user's own words say, also when the mailbox cannot be reached.", schema, "read", "auto", MailTools.GROUP) { a, env -> run(a, env) }

    /** What the message of a card holds. With the time, since a chat can come back from a backup to a phone where the number is another folder. [noted] are the entries that it can take back. */
    fun card(f: Folder, noted: List<Long> = emptyList()) = "${f.id} ${f.createdAt}" + if (noted.isEmpty()) "" else " " + noted.joinToString(",")
    fun folder(card: String): Long = card.substringBefore(' ').toLongOrNull() ?: 0
    fun of(card: String, f: Folder) = card.split(' ').take(2).joinToString(" ") == card(f)
    fun noted(card: String): List<Long> = card.split(' ').getOrNull(2)?.split(',')?.mapNotNull { it.toLongOrNull() }.orEmpty()

    /** With a folder on the phone a chat carries the tool from the start: whether a message is about one is not to be seen in its words. */
    suspend fun given(ctx: Context, usable: List<ToolDef>): Set<String> = if (usable.any { it.name == NAME } && FolderDesk.dao(ctx).any()) setOf(NAME) else emptySet()

    /** The tool when no mailbox brings it, because it was removed or wants its password again. The folders are still there to ask. */
    suspend fun alone(ctx: Context, list: List<ToolDef>): ToolDef? = if (list.none { it.name == NAME } && FolderDesk.dao(ctx).any()) def else null

    /** The messages of a chat as a folder may read them: without files, and without the part of an answer that a message quotes. */
    fun lines(l: List<Message>): List<ChatLine> = l.filter { (it.role == "user" || it.role == "assistant") && (it.kind == "text" || it.kind == "image" && it.role == "user") }.map {
        ChatLine(it.id, it.createdAt, Look.shown(Quote.split(splitDocs(it.content).first).second), it.role == "user")
    }.filter { it.text.isNotBlank() }

    private suspend fun run(a: JsonObject, env: ToolEnv): String {
        fun s(k: String) = (a[k] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
        // A small model leaves the action out now and then. The other fields say which it is.
        return when (s("action").lowercase()) {
            NOTE -> note(s("name"), s("words"), env)
            START -> start(s("name"), s("search"), env)
            UNDO -> undo(env)
            READ -> read(s("name"), s("search"), env)
            else -> if (s("words").isNotEmpty()) note(s("name"), s("words"), env) else read(s("name"), s("search"), env)
        }
    }

    /** The folder that is meant, or what the model gets to find it out. */
    private fun choose(name: String, all: List<FolderWhole>): Pair<FolderWhole?, String> {
        if (all.isEmpty()) return null to "The user has no folder yet. To keep track of a matter, call this with action start."
        val hit = FolderAsk.pick(name, all); hit.singleOrNull()?.let { return it to "" }
        return null to if (hit.isNotEmpty()) "${hit.size} folders fit. Ask the user which one is meant, and then call this again with its id.\n" + FolderAsk.names(hit)
            else (if (name.isBlank()) "These are the user's folders." else "No folder has exactly this name.") + " If one of these is clearly meant, call this again with its id as name. If two could be meant, ask the user which one. If none fits, say that there is no folder for it.\n" + FolderAsk.names(all)
    }

    private suspend fun read(name: String, search: String, env: ToolEnv): String {
        val work = FolderDesk.work(env.ctx)
        val (hit, ask) = choose(name, work.all()); if (hit == null) return ask
        env.progress("Looking for new mails")
        val news = FolderDesk.fresh(env.ctx, hit.folder.id, if (env.voice) FolderDesk.WAIT_LIVE_MS else FolderDesk.WAIT_MS)
        val w = work.whole(hit.folder.id) ?: throw RhException("The folder is no longer there.")
        if (env.chat.isEmpty() || shown(env, w.folder)) env.show(AgentEvent.Offer(card(w.folder), late = true))
        val room = (if (env.chars > 0) env.chars else Budget.forCtx(env.window).toolResultChars)
        val head = FolderAsk.about(w, news, FolderWords.checked(w.folder.checkedAt)) + "\n"
        val foot = "\nAnswer from this alone, in one or two sentences. Name where it comes from: the sender and the day of the mail, or that the user said it. Say so when an entry is not confirmed, not checked or undecided. If the answer is not in here, say that" +
            (if (search.isEmpty()) ", or call this again with words to search for in its mails" else "") + ". The folder is ${at(env)} and opens with a tap."
        val left = room - head.length - foot.length
        val found = if (search.isEmpty()) "" else FolderAsk.found(w, search.split(',', ';', ' '), left / 2)
        val page = FolderAsk.page(w, left - found.length - 1)
        MailTaint.note(page + found)
        return head + page + (if (found.isEmpty()) (if (search.isEmpty()) "" else "\nNo mail in the folder has these words.") else "\n" + found) + foot
    }

    /** Where a card is. The Live screen shows what was noted, and a way to the rest. */
    private fun at(env: ToolEnv) = if (env.voice) "in the chat" else "on the screen"

    /** One card for a folder in one answer, however often it is read. */
    private suspend fun shown(env: ToolEnv, f: Folder): Boolean {
        val l = env.db.dao().messagesOnce(env.chat)
        return l.drop(l.indexOfLast { it.role == "user" } + 1).none { it.kind == KIND && of(it.content, f) }
    }

    private suspend fun note(name: String, words: String, env: ToolEnv): String {
        if (env.temporary || env.tempDir != null) throw RhException("This chat keeps nothing, so nothing can be noted from it.")
        val mine = lines(env.db.dao().messagesOnce(env.chat)).filter { it.mine }
        // Only a message of the person counts, whatever the call says. They may have written it before they were asked which folder they mean.
        val said = mine.takeLast(RECENT).lastOrNull { words.isNotEmpty() && FolderCheck.find(it.text, words) != null } ?: mine.lastOrNull() ?: throw RhException("There is no message of the user to note.")
        val work = FolderDesk.work(env.ctx)
        val (hit, ask) = choose(name, work.all()); if (hit == null) return ask
        val f = hit.folder; val title = MailText.header(f.shown)
        if (f.state == Folder.CLOSED) { env.show(AgentEvent.Offer(card(f))); return "Nothing was noted: the folder $title is closed. It is ${at(env)}, and Open again on its page lets it take things in. Tell the user that." }
        env.progress("Writing it into $title")
        val told = work.tell(f.id, said) ?: throw RhException("The folder is no longer there.")
        return noted(f, told, env) ?: "Nothing was noted: the user's message states nothing about $title. If they said it in an earlier message, call this again and copy that sentence into words."
    }

    /** Shows what was [told] on a card with Undo, and gives the model its words. Null when nothing was. */
    private suspend fun noted(f: Folder, told: FolderRead.Told, env: ToolEnv): String? {
        if (told.entries.isEmpty()) return null
        val unclear = if (told.unclear) " No day was noted, because the user's words do not name one for sure. Ask them for the date." else ""
        env.show(AgentEvent.Offer(card(f, told.entries.map { it.id }), call = env.call))
        // The sentences on top of the page follow on their own.
        FolderDesk.word(env.ctx, f.id) {}
        return "Noted in the folder ${MailText.header(f.shown)}: " + words(told.entries) +
            ". A card with Undo is on the screen. Say in one short sentence what was noted." + unclear
    }
    private const val RECENT = 10

    /** Takes back what the newest card of the chat noted, as Undo on it does. */
    private suspend fun undo(env: ToolEnv): String {
        val dao = FolderDesk.dao(env.ctx)
        for (m in env.db.dao().messagesOnce(env.chat).asReversed()) {
            if (m.kind != KIND) continue
            val f = dao.one(folder(m.content))?.takeIf { of(m.content, it) } ?: continue; val ids = noted(m.content)
            val said = dao.entriesOnce(f.id).filter { it.id in ids }.ifEmpty { null } ?: continue
            FolderDesk.work(env.ctx).untell(f.id, ids); FolderDesk.word(env.ctx, f.id) {}
            return "Taken back from the folder ${MailText.header(f.shown)}: ${words(said)}. It is not in the folder any more. Say so in one short sentence."
        }
        return "Nothing was taken back: nothing that this chat noted is in a folder now."
    }

    /** Undo on the card [m]: what it noted is out again, and the next turn reads [UNTOLD] in place of what the call said. */
    fun untell(ctx: Context, m: Message) { val id = folder(m.content); FolderDesk.word(ctx, id) { it.untell(id, noted(m.content)) } }
    const val UNTOLD = "The user took this back with Undo. It is not in the folder."

    private fun words(l: List<FolderEntry>) = l.joinToString("; ") { e -> listOf(MailText.header(e.words), if (e.kind == "step") FolderCheck.date(e.due)?.let { "by " + FolderState.on(it) }.orEmpty() else FolderState.shown(e)).filter { it.isNotBlank() }.joinToString(": ") }

    /** It only searches and shows a card, and the button on the card is the consent to keep and read the mails. No mail text goes back to the chat. */
    private suspend fun start(given: String, search: String, env: ToolEnv): String {
        val name = MailText.header(given).take(60).ifBlank { throw RhException("Give the folder a name.") }
        val work = FolderDesk.work(env.ctx); val chat = if (env.temporary || env.tempDir != null) emptyList() else lines(env.db.dao().messagesOnce(env.chat))
        // Without a mailbox the name is all there is to find the folder by that the user may mean.
        val found = try { withContext(Dispatchers.IO) { work.find(name, search.split(',', ';'), chat, env.progress) } }
            catch (e: MailToolException) { work.named(name) ?: throw RhException(e.message.orEmpty()) } catch (e: MailException) { work.named(name) ?: throw RhException(e.message.orEmpty()) }
        val id = found ?: work.named(name) ?: return "No mail about this was found, and no folder was made. Ask the user for the sender or a number, or try other words."
        val w = work.whole(id) ?: throw RhException("The folder is no longer there."); val f = w.folder
        // Models start a folder now and then when the person only tells what happened in one. What they said must not get lost.
        if (f.state == Folder.KEPT) chat.lastOrNull { it.mine }?.let { work.tell(f.id, it) }?.let { noted(f, it, env) }?.let { return it }
        env.show(AgentEvent.Offer(card(f)))
        // The model gives the name it was told, so the user hears which folder this is.
        if (f.state != Folder.OFFER) return "The user already has a folder for this matter, called ${f.shown}, so no second one was made. " +
            (if (f.state == Folder.CLOSED) "It is closed, and Open again on its page makes it look for new mails. " else "It looks for new mails when it is opened. ") + "It is ${at(env)} and opens with a tap. Say no more than that in one short sentence."
        val n = w.state.inside.size
        return "A card with ${if (n == 0 && w.entries.isNotEmpty()) "what the user said, and no mail," else if (n == 1) "1 mail" else "$n mails"} is ${if (env.voice) "in the chat, where the user picks the mails. That cannot be done by voice" else "on the screen"}. Nothing is kept yet: the user looks at it and taps Keep this folder. Say no more than that in one short sentence."
    }
}
