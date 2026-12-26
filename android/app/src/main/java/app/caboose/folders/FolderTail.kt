package app.caboose.folders

import android.content.Context
import app.caboose.agent.AgentEvent
import app.caboose.agent.KeepRules
import app.caboose.agent.ToolRegistry
import app.caboose.data.AppLock
import app.caboose.data.Prefs
import app.caboose.data.ChatDao
import app.caboose.mail.MailTaint
import app.caboose.mail.MailText
import app.caboose.turns.Turns
import app.caboose.ui.FolderWords

/**
 * The cards of the folders that a message is about, for the tail of that message. So a question about a folder is answered without a call
 * first, also by a model that calls no tools. Nothing of it is ever in front of the prompt.
 */
class FolderTail internal constructor(private val cards: List<Card>, internal val active: String? = null, private val exchange: Boolean = false) {
    /** [body] is all that decides whether the folder changed. [head] has the time of the last look, which moves by itself. */
    internal class Card(val w: FolderWhole, val why: Why, val head: String, val body: String)
    /** Why a folder is meant. [Shown]: only an earlier message of the chat had its card. */
    enum class Why { Chat, Named, Sender, Shown }

    /** The words of the cards, for the links in them. */
    val words: List<String> get() = cards.map { it.body }

    /** What goes out with the newest message. [tails] are those of the messages before it, as the model still sees them, and a card that stands there unchanged is not sent again. */
    fun of(tails: List<String>): String = buildString {
        cards.mapNotNull { c ->
            val last = tails.lastOrNull { FolderAsk.opens(c.w) in it }
            if (last == null && c.why == Why.Shown || last != null && c.body in last) return@mapNotNull null
            "\n\n[" + when { last != null -> "This folder of the user has changed since its card above."; c.why == Why.Chat -> "The user is asking about this folder of theirs."; else -> "The message may be about this folder of the user." } + " ${c.head}]\n${c.body}"
        }.forEach(::append)
        // No id: the folder tool takes this folder by itself, and an id the model has is an id it may write into the answer.
        if (active != null) append(if (exchange) "\n\n[The user is asking from the page of this folder. This trip, this folder and here mean it.]"
            else "\n\n[The user is in a chat about this folder. This trip, this folder and here mean it.]")
    }

    companion object {
        val None = FolderTail(emptyList())
        /** Characters of one card in a window of [ctx] tokens. */
        fun room(ctx: Int) = if (ctx > 8_192) 1_200 else 600
        private const val MOST = 2
        /** Fixed guidance at the tail for every folder: name the source, never show an email, and never turn a missing fact into a "no". */
        const val TERMS_RULE = "Use the merged terms from all its papers, naming the source and date for each rule. Never show an email address. Only say not included or 0 when a term entry carries a verbatim quote printing it; if no entry exists, say it was not found, list the checked sources, and offer to read the paper again. Name any failed read with the paper, what cannot be confirmed from it, and offer to try again. Separate general knowledge from facts in the papers."

        /** [tool]: the chat can ask the folder for more. [work] is the line of what runs in it now, see [Exchanges.workLine]. */
        internal fun card(w: FolderWhole, why: Why, news: String, ctx: Int, tool: Boolean, work: String = "", person: Long = 0, asked: String = ""): Card {
            // What earlier questions decided reaches a new one as the person's notes, and both go in the card's own room.
            val extra = Exchanges.extras(listOfNotNull(work.ifBlank { null }) + notes(w), room(ctx))
            val tail = extra.joinToString("") { "\n" + it }
            return Card(w, why,
                FolderAsk.about(w, news, FolderWords.checked(w.folder.checkedAt)) + " If the answer is in here, give it from this alone and name where it comes from. " +
                    (if (w.folder.isPeople) "" else TERMS_RULE + " ") +
                    (if (!tool) "If it is not, say so." else if (why == Why.Chat) "For anything else about it call ${FolderTool.NAME} with no name." else "For anything else about it call ${FolderTool.NAME} with the name ${MailText.header(w.folder.shown)}."),
                // Blanked as it would be when it is kept, so that the message has the same bytes in every later turn.
                KeepRules.result(FolderTool.NAME, FolderAsk.card(w, room(ctx) - tail.length, person, asked) + tail))
        }

        /** What the person said into the folder and still holds, newest first, one line each. */
        internal fun notes(w: FolderWhole): List<String> = w.entries.filter { it.said && it.current && it.kind != "step" }.sortedByDescending { it.at }.map { e ->
            "You said: " + MailText.header(listOf(e.words, FolderState.shown(e)).filter { it.isNotBlank() }.distinct().joinToString(": "))
        }

        /**
         * The folder that [chat] is about, and those that [text] names. With a name or a number the app looks for new mails first, which a
         * [voice] waits less for. A named folder that the chat does not show yet comes under the answer, so that a tap leads to where it is from.
         */
        suspend fun of(tools: ToolRegistry, chats: ChatDao, chat: String, text: String, window: Int, tool: Boolean, voice: Boolean, emit: suspend (AgentEvent) -> Unit): FolderTail {
            val ctx = tools.env.ctx; val dao = FolderDesk.dao(ctx)
            // Who turned the tool off wants no folder in a chat.
            if (!tools.enabled(FolderTool.def) || tools.perm(FolderTool.def) == "off" || !dao.any()) return None
            val work = FolderDesk.work(ctx); val allWork = work.all()
            val on = Prefs.get(ctx).value.lockOn
            val canLock = AppLock.hasScreenLock(ctx)
            val shut = AppLock.shut(ctx)
            // A question from the page of a folder is about that folder, also after a restore that left the mark of the chat behind.
            val asked = chats.conversation(chat)?.folder ?: 0
            val own = FolderChats.of(ctx, chat).ifEmpty { allWork.firstOrNull { it.folder.id == asked }?.let { FolderTool.card(it.folder) }.orEmpty() }
            // A health folder under the lock stays out of other chats; with the switch off or no screen lock it behaves as any folder.
            val all = allWork.filter { w ->
                w.folder.kind != Folder.HEALTH || AppLock.tailJoins(on, canLock, shut, HealthChats.begunOn(ctx, chat, w.folder.id), named = true)
            }
            val meant = FolderAsk.meant(text, all)
            val why = all.associateWith { w -> if (FolderTool.of(own, w.folder)) Why.Chat else meant[w.folder.id]?.let { if (it) Why.Named else Why.Sender } ?: Why.Shown }
            val first = why.filterValues { it != Why.Shown }.entries.sortedBy { it.value }.take(MOST).map { it.key }
            val msgs = chats.messagesOnce(chat)
            val active = first.firstOrNull { why[it] == Why.Chat }?.id
            return FolderTail((first + all.filter { why[it] == Why.Shown }).map { w ->
                val y = why.getValue(w); val looks = y == Why.Chat || y == Why.Named; val id = w.folder.id
                if (looks && work.due(id)) emit(AgentEvent.Working("Looking for new mails"))
                val news = if (looks) FolderDesk.fresh(ctx, id, if (voice) FolderDesk.WAIT_LIVE_MS else FolderDesk.WAIT_MS) else ""
                if (y == Why.Named && msgs.none { it.kind == FolderTool.KIND && FolderTool.of(it.content, w.folder) }) emit(AgentEvent.Offer(FolderTool.card(w.folder), late = true))
                card(if (looks) work.whole(id) ?: w else w, y, news, window, tool, if (y == Why.Chat) working(chats, id, chat) else "", if (y == Why.Chat) FolderTool.person(own) else 0, text).also { if (y != Why.Shown) MailTaint.note(it.body) }
            }, active, exchange = asked > 0)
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
