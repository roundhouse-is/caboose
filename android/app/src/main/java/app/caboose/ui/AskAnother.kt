package app.caboose.ui

import app.caboose.net.told
import app.caboose.agent.AnswerTag
import app.caboose.agent.Fault
import app.caboose.agent.Jobs
import app.caboose.agent.ResearchJob
import app.caboose.agent.Router
import app.caboose.agent.SavedList
import app.caboose.agent.Tiles
import app.caboose.agent.Tri
import app.caboose.agent.replayable
import app.caboose.computer.ComputerAsServer
import app.caboose.computer.ComputerWords
import app.caboose.data.JobPick
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Settings
import app.caboose.net.SameSign
import app.caboose.net.ServiceFault

/** The same question to one other model, once. The rules, apart from how they are drawn. */
object AskAnother {
    /** [answer] is the last one of the chat, or the fault that stands in its place. [by] are the models that were asked already. */
    data class Offer(val answer: Message, val photo: Boolean, val by: Set<JobPick>, /** The models that wrote the answers, as the server calls them. */ val wrote: Set<JobPick> = emptySet()) { val failed get() = answer.kind == "error" }

    /** A computer without a name. */
    const val YOURS = "your computer"
    /** What a person calls [model] of the server called [on]: a computer by its name, because the name of its row says nothing. */
    fun named(model: String, on: String) = if (ComputerAsServer.row(model)) on.ifBlank { YOURS } else model
    /** [name] at the beginning of a sentence. */
    private fun first(name: String) = if (name == YOURS) "Your computer" else name
    /** The name of a computer is needed also where there is no other server. */
    private fun on(s: Settings, sv: ModelServer) = if (sv.computer != null) sv.name else s.label(sv)

    /** A model that can be asked. [can] holds only what its server says about it. */
    data class Choice(val server: String, val model: String, val on: String = "", val can: List<String> = emptyList(), val idle: Boolean = false, /** Not a model but a group of them, and the server picks one. */ val pool: Boolean = false) { val pick get() = JobPick(server, model) }

    /** Only for the end of the chat: the answer goes there, and nothing that was sent before changes. [chat] is the usual model. */
    fun offer(messages: List<Message>, chat: JobPick): Offer? {
        val at = messages.indexOfLast { it.role == "assistant" }
        val m = messages.getOrNull(at)?.takeIf { (it.kind == "text" || it.kind == "error") && it.content.isNotBlank() } ?: return null
        val u = messages.subList(0, at).indexOfLast { it.role == "user" }
        if (u < 0 || !replayable(messages[u]) || Tiles.countOf(messages[u].mediaPath) != null) return null
        val turn = messages.subList(u + 1, at + 1)
        // A report is the work of many calls, and one answer is no second opinion on it.
        if (turn.any { it.kind == ResearchJob.KIND }) return null
        val texts = turn.filter { it.role == "assistant" && it.kind == "text" }
        val by = texts.map { JobPick(AnswerTag.server(it.mediaPath) ?: chat.server, AnswerTag.model(it.mediaPath) ?: chat.model) }
        return Offer(m, messages[u].kind == "image", (if (by.isEmpty()) listOf(chat) else by).toSet(), texts.mapNotNull { a -> a.model?.ifBlank { null }?.let { JobPick(AnswerTag.server(a.mediaPath) ?: chat.server, it) } }.toSet())
    }

    /** Every chat model of every server that has its key, without those that answered and those known not to read a photo that was sent. */
    fun choices(s: Settings, lists: Map<String, SavedList>, o: Offer): List<Choice> = s.servers.filter { it.ready }.flatMap { sv ->
        val list = lists[sv.id]
        ServerLogic.options(sv, list, ModelJob.Second).filter { JobPick(sv.id, it) !in o.by + o.wrote }.mapNotNull { id ->
            val sees = Router.vision(id, list); val m = list?.models?.firstOrNull { it.id == id }
            if (o.photo && sees == Tri.No) null
            else Choice(sv.id, id, on(s, sv), listOfNotNull("reads photos".takeIf { sees == Tri.Yes }, when (m?.tools) { true -> "uses tools"; false -> "no tools"; null -> null }), m?.loaded == false, m?.pool == true)
        }
    }

    /** What a tap does: it asks [ask] at once, or opens the list. [why] says why the model for second opinions is not asked. */
    data class Tap(val ask: Choice? = null, val why: String = "")

    /** [away] are the servers that do not answer. A list that has not loaded rules nothing out. */
    fun tap(s: Settings, lists: Map<String, SavedList>, o: Offer, away: Set<String> = emptySet()): Tap {
        val p = s.second ?: return Tap()
        val sv = s.server(p.server) ?: return Tap(); val on = on(s, sv); val m = named(p.model, sv.name)
        val failed = Fault.asked(o.answer)?.let { f -> AnswerTag.added(f)?.let { JobPick(AnswerTag.server(f) ?: s.pick(ModelJob.Chat).server, it) } }
        val why = when {
            p in o.by || p in o.wrote || p == failed -> "${first(m)} was asked this already."
            sv.notNow -> "The key of ${sv.name} does not open right now."
            !sv.ready -> "${sv.name} needs its key."
            p.server in away -> "${on.ifBlank { "Your server" }} is not answering."
            Jobs.use(s, ModelJob.Second, lists)?.gone?.isNotEmpty() == true -> if (ComputerAsServer.row(p.model)) ComputerWords.nobody(sv.name) else "${on.ifBlank { "Your server" }} does not list $m any more."
            o.photo && Router.vision(p.model, lists[sv.id]) == Tri.No -> "${first(m)} cannot read photos."
            else -> return Tap(Choice(sv.id, p.model, on))
        }
        return Tap(why = why)
    }

    /** Said under the action that asks [c]. The server has a name only when the chat leaves its own. */
    fun who(s: Settings, c: Choice) = named(c.model, c.on) + if (ComputerAsServer.row(c.model)) "" else if (c.on.isBlank() || c.server == s.of(ModelJob.Chat).id) "" else " on ${c.on}"

    /** The model that gave [m], when it can be offered as the one for second opinions: none is set. The ledger decides whether it is shown. */
    fun habit(s: Settings, m: Message): JobPick? =
        if (s.second != null || m.kind != "text") null else AnswerTag.server(m.mediaPath)?.let { JobPick(it, AnswerTag.added(m.mediaPath)!!) }

    /** What a second answer reads again, in pages of about 500 tokens. Nothing for a short chat, where it does not matter. */
    fun reread(tokens: Int): String = if (tokens < 2_000) "" else "It reads this chat again, about ${tokens / 500} pages."

    /** Whether the menu has the line at all. A list that has not loaded hides nothing. */
    fun offered(s: Settings, lists: Map<String, SavedList>, o: Offer): Boolean = s.servers.any { it.ready && it.id !in lists } || choices(s, lists, o).isNotEmpty()

    private const val SHORT = 5
    /** The first few: the one asked last time, then one of each server in turn. Models that have to be loaded come after the others and groups last, else the order is that of the list. */
    fun short(all: List<Choice>, last: JobPick): List<Choice> {
        // One line behind a button is no shorter than the line itself.
        if (all.size <= SHORT + 1) return all.sortedBy { it.pick != last }
        val each = all.filter { it.pick != last }.sortedBy { if (it.pool) 2 else if (it.idle) 1 else 0 }.groupBy { it.server }.values
        val turns = (0 until SHORT).flatMap { i -> each.mapNotNull { it.getOrNull(i) } }
        return (all.filter { it.pick == last } + turns).take(SHORT)
    }
    fun find(all: List<Choice>, words: String): List<Choice> = words.trim().split(Regex("\\s+")).let { w -> all.filter { c -> w.all { named(c.model, c.on).contains(it, true) || c.on.contains(it, true) } } }

    /** The line under a name. */
    fun about(c: Choice, last: JobPick): String { val on = if (ComputerAsServer.row(c.model)) "" else c.on
        return (listOf(on) + c.can + listOf(if (c.idle) "not loaded yet" else "", if (c.pick == last) "asked last time" else "")).filter { it.isNotBlank() }.joinToString(", ").let { if (on.isBlank()) it.replaceFirstChar { x -> x.uppercase() } else it }
    }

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
    fun failed(model: String, why: String?, first: Boolean): String = said("${first(model)} did not answer.", why, first)
    private fun said(what: String?, why: String?, first: Boolean) =
        listOfNotNull(what, why?.trim()?.ifBlank { null }?.take(160)?.let { if (it.last() in ".!?…") it else "$it." }, "Your first answer stands.".takeIf { first }).joinToString(" ")

    /** The row under an added answer that is not whole, or in its place when nothing came. [tag] is what that answer carries, or would have carried, and [called] who that is for the person. */
    fun card(chat: String, tag: String, why: String?, partial: Boolean, first: Boolean, now: Long = System.currentTimeMillis(), service: ServiceFault? = null, cut: Boolean = partial, called: String = named(AnswerTag.added(tag).orEmpty(), "")) =
        Message(conversationId = chat, role = "assistant", content = if (service != null) refused(called, why.orEmpty(), first) else if (partial) said(null, why, first) else failed(called, why, first), createdAt = now, kind = "error", mediaPath = Fault.mark(tag, partial, service, cut))

    /**
     * The one card that an added answer leaves when it is not whole, null when there is none. [some]: part of it came. [failed]: nothing at all came.
     * Somebody who is looking is told of that by a line, and the chat stays as it was. Anybody else finds it in the chat, and so does everybody
     * when the service gave a reason, because that one needs its buttons.
     */
    suspend fun end(chat: String, tag: String, fault: Throwable?, cut: String?, some: Boolean, failed: Boolean, first: Boolean, called: String = named(AnswerTag.added(tag).orEmpty(), ""), away: suspend () -> Boolean): Message? {
        val why = fault?.told("The connection was lost.") ?: cut; val service = fault as? ServiceFault
        return when {
            some -> if (fault != null || cut != null) card(chat, tag, why, partial = true, first = first, service = service, cut = fault !is SameSign, called = called) else null
            failed && (service != null || away()) -> card(chat, tag, why, partial = false, first = first, service = service, called = called)
            else -> null
        }
    }

    /** Whether the last message of the user in [all] has a whole answer that another one can stand beside. */
    fun answered(all: List<Message>): Boolean {
        val turn = all.subList(all.indexOfLast { it.role == "user" } + 1, all.size).filter { it.role == "assistant" }
        return turn.any { it.kind != "error" && it.content.isNotBlank() } && turn.none { it.kind == "error" && Fault.asked(it) == null }
    }

    /** The messages that answer somebody with no answer before them. */
    fun firsts(all: List<Message>): Set<Long> = all.zipWithNext().filter { (a, b) -> a.role == "user" && b.role == "assistant" }.map { it.second.id }.toSet()

    /** What an answer with [tag] takes the place of when it is asked for at [card]: that card, and the part that came when it is the same model again. */
    fun stale(all: List<Message>, card: Message, tag: String): List<Message> {
        val at = all.indexOfFirst { it.id == card.id }; val was = Fault.asked(card)
        // Words of one model do not go because another is asked.
        if (at < 0 || was == null || (Fault.isPartial(card) && was != tag)) return emptyList()
        val part = if (Fault.isPartial(card)) all.subList(0, at).indexOfLast { it.role == "user" || it.mediaPath == tag } else -1
        return if (part >= 0 && all[part].mediaPath == tag) all.subList(part, at + 1).filter { it.kind != app.caboose.computer.JobNote.KIND } else listOf(all[at])
    }
}
