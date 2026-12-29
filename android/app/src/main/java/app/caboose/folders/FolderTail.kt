package app.caboose.folders

import android.content.Context
import app.caboose.agent.AgentEvent
import app.caboose.agent.KeepRules
import app.caboose.agent.ToolRegistry
import app.caboose.data.ChatDao
import app.caboose.mail.MailTaint
import app.caboose.mail.MailText
import app.caboose.turns.Turns
import app.caboose.ui.FolderWords

/**
 * The cards of the folders that a message is about, for the tail of that message. So a question about a folder is answered without a call
 * first, also by a model that calls no tools. Nothing of it is ever in front of the prompt.
 */
class FolderTail internal constructor(private val cards: List<Card>, internal val active: String? = null, private val exchange: Boolean = false, /** The name of the folder about the user's own health, where the chat can read it. */ private val health: String? = null, /** The name of Your people, for the same. */ private val people: String? = null,
    /** The message came with a picture, and the chat can put it into a folder. */ private val picture: Boolean = false) {
    /** [body] is all that decides whether the folder changed. [head] has the time of the last look, which moves by itself. */
    internal class Card(val w: FolderWhole, val why: Why, val head: String, val body: String)
    /** Why a folder is meant. [Sender]: only who writes to it is named, or its name where nobody could say what is meant. [Person]: the message names somebody of Your people. [Shown]: only an earlier message of the chat had its card. */
    enum class Why { Chat, Named, Sender, Person, Shown }

    /** The words of the cards, for the links in them. */
    val words: List<String> get() = cards.map { it.body }
    /** A folder came for this message. Each other one of the person is here too, for when its card changed. */
    val meant: Boolean get() = cards.any { it.why != Why.Shown }

    /** What goes out with the newest message. [tails] are those of the messages before it, as the model still sees them, and a card that stands there unchanged is not sent again. */
    fun of(tails: List<String>): String = buildString {
        cards.mapNotNull { c ->
            val last = tails.lastOrNull { FolderAsk.opens(c.w) in it }
            if (last == null && c.why == Why.Shown || last != null && c.body in last) return@mapNotNull null
            // A card with a few of the people says nothing about the others, so nothing of it can have changed.
            if (c.why == Why.Shown && c.w.folder.isPeople && FolderAsk.ONLY in last!!) return@mapNotNull null
            if (c.why == Why.Person && last != null && c.body.removeSuffix(FolderAsk.ONLY).lines().all { it in last }) return@mapNotNull null
            "\n\n[" + when { c.why == Why.Person -> "The message may be about somebody in this folder of the user."; last != null -> "This folder of the user has changed since its card above."; c.why == Why.Chat -> "The user is asking about this folder of theirs."; else -> "The message may be about this folder of the user." } + " ${c.head}]\n${c.body}"
        }.forEach(::append)
        // No id: the folder tool takes this folder by itself, and an id the model has is an id it may write into the answer.
        if (active != null) append(if (exchange) "\n\n[The user is asking from the page of this folder. This trip, this folder and here mean it.]"
            else "\n\n[The user is in a chat about this folder. This trip, this folder and here mean it.]")
        if (picture && meant) append(ChatPictures.TAIL)
        // Once in what the model sees, and not beside the folder itself.
        if (health != null && active == null) HealthFacts.hint(health).let { h -> if (cards.none { it.why != Why.Shown && it.w.folder.kind == Folder.HEALTH } && tails.none { h in it }) append(h) }
        if (people != null && active == null) People.hint(people).let { h -> if (cards.none { it.why != Why.Shown && it.w.folder.isPeople } && tails.none { h in it }) append(h) }
    }

    companion object {
        val None = FolderTail(emptyList())
        /** Characters of one card in a window of [ctx] tokens. */
        fun room(ctx: Int) = if (ctx > 8_192) 1_200 else 600
        private const val MOST = 2
        /** Fixed guidance at the tail for every folder: name the source, never show an email, and never turn a missing fact into a "no". */
        const val TERMS_RULE = "Use the merged terms from all its papers, naming the source and date for each rule. Never show an email address. Only say not included or 0 when a term entry carries a verbatim quote printing it; if no entry exists, say it was not found, list the checked sources, and offer to read the paper again. Name any failed read with the paper, what cannot be confirmed from it, and offer to try again. Separate general knowledge from facts in the papers."

        /** [tool]: the chat can ask the folder for more. [work] is the line of what runs in it now, see [Exchanges.workLine]. */
        internal fun card(w: FolderWhole, why: Why, news: String, ctx: Int, tool: Boolean, work: String = "", person: Long = 0, asked: String = "", only: List<Long> = emptyList(), private: List<String> = emptyList(), noted: Boolean? = null): Card {
            // What earlier questions decided reaches a new one as the person's notes, and both go in the card's own room.
            // The answer is mostly given from the card alone, so all medicines and allergies should fit.
            val room = room(ctx) * if (w.folder.kind == Folder.HEALTH || private.isNotEmpty()) 2 else 1
            val extra = Exchanges.extras(listOfNotNull(work.ifBlank { null }) + notes(w), room)
            val tail = extra.joinToString("") { "\n" + it }
            return Card(w, why,
                FolderAsk.about(w, news, FolderWords.checked(w.folder.checkedAt)) + (if (w.folder.kind == Folder.HEALTH) " ${HealthWords.FROM_HERE} Name where it comes from. " else " If the answer is in here, give it from this alone and name where it comes from. ") +
                    (if (!w.folder.isPeople) TERMS_RULE + " " else if (private.isEmpty()) PrivateNotes.elsewhere(noted) else "") +
                    (if (!tool) "If it is not, say so." else if (why == Why.Chat) "This is only a part of what the folder holds. For anything that is not in here call ${FolderTool.NAME} with no name, before you say that it was not found." else "This is only a part of what the folder holds. For anything that is not in here call ${FolderTool.NAME} with the name ${MailText.header(w.folder.shown)}, before you say that it was not found."),
                // Blanked as it would be when it is kept, so that the message has the same bytes in every later turn.
                KeepRules.result(FolderTool.NAME, (if (only.isEmpty()) FolderAsk.card(w, room - tail.length, person, asked, private) else FolderAsk.people(w, room - tail.length, only)) + tail))
        }

        /** What the person said into the folder and still holds, newest first, one line each. */
        internal fun notes(w: FolderWhole): List<String> = w.entries.filter { it.said && it.current && it.kind != "step" }.sortedByDescending { it.at }.map { e ->
            "You said: " + MailText.header(listOf(e.words, FolderState.shown(e)).filter { it.isNotBlank() }.distinct().joinToString(": "))
        }

        /**
         * What the decision model is asked about the folders that [text] names and the one that [chat] is about, see [FolderMeant]. [file]: the
         * message has a picture or file of its own.
         */
        suspend fun asks(ctx: Context, chats: ChatDao, chat: String, text: String, file: Boolean): List<FolderMeant.Ask> {
            if (!FolderDesk.dao(ctx).any()) return emptyList()
            val work = FolderDesk.work(ctx); val all = work.all(); val own = own(ctx, chats, chat, all)
            return FolderMeant.asks(text, all, { FolderTool.of(own, it.folder) }, file, work::due)
        }

        /** The card of the folder that [chat] is about. A question from the page of a folder is about it also after a restore that left the mark of the chat behind. */
        private suspend fun own(ctx: Context, chats: ChatDao, chat: String, all: List<FolderWhole>): String {
            val asked = chats.conversation(chat)?.folder ?: 0
            return FolderChats.of(ctx, chat).ifEmpty { all.firstOrNull { it.folder.id == asked }?.let { FolderTool.card(it.folder) }.orEmpty() }
        }

        /**
         * The folder that [chat] is about, and those that [text] names, by what the decision model [said]. Where a mail of today can matter the app
         * looks for new mails first, which a [voice] waits less for. A named folder that the chat does not show yet comes under the answer, so
         * that a tap leads to where it is from.
         */
        suspend fun of(tools: ToolRegistry, chats: ChatDao, chat: String, text: String, window: Int, tool: Boolean, voice: Boolean, emit: suspend (AgentEvent) -> Unit, /** The message is about the user's own health, see [app.caboose.agent.Sensor]. */ health: Boolean = false, /** They ask for their own notes. */ noted: Boolean? = null, said: Map<Long, FolderMeant.Said> = emptyMap(), /** The message has a picture or file of its own. */ file: Boolean = false): FolderTail {
            val ctx = tools.env.ctx; val dao = FolderDesk.dao(ctx)
            // Who turned the tool off wants no folder in a chat.
            if (!tools.enabled(FolderTool.def) || tools.perm(FolderTool.def) == "off" || !dao.any()) return None
            val work = FolderDesk.work(ctx); val all = work.all()
            val asked = chats.conversation(chat)?.folder ?: 0
            val own = own(ctx, chats, chat, all)
            val own1 = HealthFacts.own(all)?.takeIf { health || HealthFacts.names(it, text) }
            val found = FolderMeant.of(text, all, { FolderTool.of(own, it.folder) }, own1?.folder?.id, said, file)
            val first = found.filter { it.why != Why.Shown }.sortedBy { it.why }.take(MOST)
            val msgs = chats.messagesOnce(chat)
            val active = first.firstOrNull { it.why == Why.Chat }?.w?.id
            return FolderTail((first + found.filter { it.why == Why.Shown }).map { f ->
                val w = f.w; val y = f.why; val looks = f.looks; val id = w.folder.id
                if (looks && work.due(id)) emit(AgentEvent.Working("Looking for new mails in ${MailText.header(w.folder.shown)}"))
                val news = if (looks) FolderDesk.fresh(ctx, id, if (voice) FolderDesk.WAIT_LIVE_MS else FolderDesk.WAIT_MS) else ""
                if (y == Why.Named && msgs.none { it.kind == FolderTool.KIND && FolderTool.of(it.content, w.folder) }) emit(AgentEvent.Offer(FolderTool.card(w.folder), late = true))
                card(if (looks) work.whole(id) ?: w else w, y, news, window, tool, if (y == Why.Chat) working(chats, id, chat) else "", if (y == Why.Chat) FolderTool.person(own) else 0, text, if (y == Why.Person) FolderAsk.named(w, text) else emptyList(), if (y == Why.Chat) PrivateNotes.forChat(ctx, chat) else emptyList(), noted).also { if (y != Why.Shown) MailTaint.note(it.body) }
            }, active, exchange = asked != 0L, health = if (tool) HealthFacts.own(all)?.folder?.shown else null,
                people = if (tool) all.firstOrNull { it.folder.isPeople && it.folder.state == Folder.KEPT && it.entries.isNotEmpty() }?.folder?.shown else null,
                picture = tool && first.any { it.w.folder.state == Folder.KEPT && !it.w.folder.isPeople } && ChatPictures.newest(msgs).isNotEmpty())
        }
    }
}

/** The other questions of folder [id] whose answer is still being written, as the work line of its card. */
private suspend fun working(chats: ChatDao, id: Long, chat: String): String =
    Exchanges.workLine(chats.exchangesOnce(id).filter { it.id != chat && Turns.of(it.id)?.busy == true }.map { Exchanges.Row(it.id, it.title, "", Exchanges.State.Working, it.updatedAt) }, System.currentTimeMillis())

/** The folder that a chat was begun about, as [FolderTool.card] names it. It goes with the chat and is not a part of the prompt. */
object FolderChats {
    private fun sp(ctx: Context) = ctx.getSharedPreferences("folder_chats", Context.MODE_PRIVATE)
    fun of(ctx: Context, chat: String?): String = chat?.let { sp(ctx).getString(it, null) }.orEmpty()
    fun mark(ctx: Context, chat: String, card: String) = sp(ctx).edit().putString(chat, card).apply()
    fun forget(ctx: Context, chat: String) = sp(ctx).edit().remove(chat).apply()
    fun all(ctx: Context): Map<String, String> = sp(ctx).all.mapNotNull { (k, v) -> (v as? String)?.let { k to it } }.toMap()
    fun replace(ctx: Context, cards: Map<String, String>) = sp(ctx).edit().clear().apply { cards.forEach { (k, v) -> putString(k, v) } }.apply()
}
