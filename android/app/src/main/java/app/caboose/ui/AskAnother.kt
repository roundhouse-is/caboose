package app.caboose.ui

import app.caboose.net.told
import app.caboose.agent.AnswerTag
import app.caboose.agent.Fault
import app.caboose.agent.Ladder
import app.caboose.agent.ResearchJob
import app.caboose.agent.Router
import app.caboose.agent.SavedList
import app.caboose.agent.Tiles
import app.caboose.agent.Tri
import app.caboose.agent.replayable
import app.caboose.data.JobPick
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.Settings
import app.caboose.net.ServiceFault

/** The same question to one other model, once. The rules, apart from how they are drawn. */
object AskAnother {
    /** [answer] is the last one of the chat, or the fault that stands in its place. [by] are the models that were asked already. */
    data class Offer(val answer: Message, val photo: Boolean, val by: Set<JobPick>) { val failed get() = answer.kind == "error" }

    /** A model that can be asked. [can] holds only what its server says about it. */
    data class Choice(val server: String, val model: String, val on: String = "", val can: List<String> = emptyList(), val idle: Boolean = false, /** One of the four steps that Roundhouse documents. */ val step: Boolean = false) { val pick get() = JobPick(server, model) }

    /** Only for the end of the chat: the answer goes there, and nothing that was sent before changes. [chat] is the usual model. */
    fun offer(messages: List<Message>, chat: JobPick): Offer? {
        val at = messages.indexOfLast { it.role == "assistant" }
        val m = messages.getOrNull(at)?.takeIf { (it.kind == "text" || it.kind == "error") && it.content.isNotBlank() } ?: return null
        val u = messages.subList(0, at).indexOfLast { it.role == "user" }
        if (u < 0 || !replayable(messages[u]) || Tiles.countOf(messages[u].mediaPath) != null) return null
        val turn = messages.subList(u + 1, at + 1)
        // A report is the work of many calls, and one answer is no second opinion on it.
        if (turn.any { it.kind == ResearchJob.KIND }) return null
        val by = turn.filter { it.role == "assistant" && it.kind == "text" }.map { JobPick(AnswerTag.server(it.mediaPath) ?: chat.server, AnswerTag.model(it.mediaPath) ?: chat.model) }
        return Offer(m, messages[u].kind == "image", (if (by.isEmpty()) listOf(chat) else by).toSet())
    }

    /** Every chat model of every server that has its key, without those that answered and those known not to read a photo that was sent. */
    fun choices(s: Settings, lists: Map<String, SavedList>, o: Offer): List<Choice> = s.servers.filter { it.ready }.flatMap { sv ->
        val list = lists[sv.id]
        ServerLogic.options(sv, list, ModelJob.Chat).filter { JobPick(sv.id, it) !in o.by }.mapNotNull { id ->
            val sees = Router.vision(id, list); val m = list?.models?.firstOrNull { it.id == id }
            if (o.photo && sees == Tri.No) null
            else Choice(sv.id, id, s.label(sv), listOfNotNull("reads photos".takeIf { sees == Tri.Yes }, when (m?.tools) { true -> "uses tools"; false -> "no tools"; null -> null }), m?.loaded == false, m?.pool == true && id in Ladder.RUNGS)
        }
    }

    /** Whether the menu has the line at all. A list that has not loaded hides nothing. */
    fun offered(s: Settings, lists: Map<String, SavedList>, o: Offer): Boolean = s.servers.any { it.ready && it.id !in lists } || choices(s, lists, o).isNotEmpty()

    private const val SHORT = 5
    /** The first few: the one asked last time, then one of each server in turn. Known steps come first and models that have to be loaded last, else the order is that of the list. */
    fun short(all: List<Choice>, last: JobPick): List<Choice> {
        // One line behind a button is no shorter than the line itself.
        if (all.size <= SHORT + 1) return all.sortedBy { it.pick != last }
        val each = all.filter { it.pick != last }.sortedBy { if (it.step) 0 else if (it.idle) 2 else 1 }.groupBy { it.server }.values
        val turns = (0 until SHORT).flatMap { i -> each.mapNotNull { it.getOrNull(i) } }
        return (all.filter { it.pick == last } + turns).take(SHORT)
    }
    fun find(all: List<Choice>, words: String): List<Choice> = words.trim().split(Regex("\\s+")).let { w -> all.filter { c -> w.all { c.model.contains(it, true) || c.on.contains(it, true) } } }

    /** The line under a name. */
    fun about(c: Choice, last: JobPick): String =
        (listOf(c.on) + c.can + listOf(if (c.idle) "not loaded yet" else "", if (c.pick == last) "asked last time" else "")).filter { it.isNotBlank() }.joinToString(", ").let { if (c.on.isBlank()) it.replaceFirstChar { x -> x.uppercase() } else it }

    /** Who answers next, said once under an added answer at the end. */
    fun next(messages: List<Message>, chatModel: String): String {
        val at = messages.indexOfLast { it.role == "assistant" }
        if (at < 0 || AnswerTag.added(messages[at].mediaPath) == null) return ""
        val n = messages.subList(messages.subList(0, at).indexOfLast { it.role == "user" } + 1, at + 1).count { it.role == "assistant" && it.kind == "text" && it.content.isNotBlank() }
        return "Your next message goes to $chatModel, as always." + when { n < 2 -> ""; n == 2 -> " It reads both answers."; else -> " It reads all $n answers." }
    }

    /** Said when the service behind [model] gave a reason. It is said whole, because it names what to do. */
    fun refused(model: String, why: String, first: Boolean): String = "Asked $model. " + why.removeSuffix(ServiceFault.KEPT).trim() + if (first) " Your first answer stands." else ServiceFault.KEPT

    /** Said when [model] gave nothing. */
    fun failed(model: String, why: String?, first: Boolean): String = said("$model did not answer.", why, first)
    private fun said(what: String?, why: String?, first: Boolean) =
        listOfNotNull(what, why?.trim()?.ifBlank { null }?.take(160)?.let { if (it.last() in ".!?…") it else "$it." }, "Your first answer stands.".takeIf { first }).joinToString(" ")

    /** The row under an added answer that is not whole, or in its place when nothing came. [tag] is what that answer carries, or would have carried. */
    fun card(chat: String, tag: String, why: String?, partial: Boolean, first: Boolean, now: Long = System.currentTimeMillis(), service: ServiceFault? = null) =
        Message(conversationId = chat, role = "assistant", content = if (service != null) refused(AnswerTag.added(tag).orEmpty(), why.orEmpty(), first) else if (partial) said(null, why, first) else failed(AnswerTag.added(tag).orEmpty(), why, first), createdAt = now, kind = "error", mediaPath = Fault.mark(tag, partial, service))

    /**
     * The one card that an added answer leaves when it is not whole, null when there is none. [some]: part of it came. [failed]: nothing at all came.
     * Somebody who is looking is told of that by a line, and the chat stays as it was. Anybody else finds it in the chat, and so does everybody
     * when the service gave a reason, because that one needs its buttons.
     */
    suspend fun end(chat: String, tag: String, fault: Throwable?, cut: String?, some: Boolean, failed: Boolean, first: Boolean, away: suspend () -> Boolean): Message? {
        val why = fault?.told("The connection was lost.") ?: cut; val service = fault as? ServiceFault
        return when {
            some -> if (fault != null || cut != null) card(chat, tag, why, partial = true, first = first, service = service) else null
            failed && (service != null || away()) -> card(chat, tag, why, partial = false, first = first, service = service)
            else -> null
        }
    }

    /** Whether the last message of the user in [all] has a whole answer that another one can stand beside. */
    fun answered(all: List<Message>): Boolean {
        val turn = all.subList(all.indexOfLast { it.role == "user" } + 1, all.size).filter { it.role == "assistant" }
        return turn.any { it.kind != "error" && it.content.isNotBlank() } && turn.none { it.kind == "error" && Fault.asked(it) == null }
    }

    /** What an answer with [tag] takes the place of when it is asked for at [card]: that card, and the part that came when it is the same model again. */
    fun stale(all: List<Message>, card: Message, tag: String): List<Message> {
        val at = all.indexOfFirst { it.id == card.id }; val was = Fault.asked(card)
        // Words of one model do not go because another is asked.
        if (at < 0 || was == null || (Fault.isCut(card) && was != tag)) return emptyList()
        val part = if (Fault.isCut(card)) all.subList(0, at).indexOfLast { it.role == "user" || it.mediaPath == tag } else -1
        return if (part >= 0 && all[part].mediaPath == tag) all.subList(part, at + 1) else listOf(all[at])
    }
}
