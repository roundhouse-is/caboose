package app.caboose.agent

import app.caboose.data.Memory
import app.caboose.net.Decide
import app.caboose.net.Scored
import kotlinx.serialization.json.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The rules of About me: what goes along with a chat, what may be kept and how a thing says where it comes from. Pure, so both phones run
 * the same cases from `about-me.json`. See docs/design/about-me.md.
 */
object AboutMe {
    const val TITLE = "About me"
    const val OTHER = "other"
    /** The parts of the page in their order. A thing that nobody sorted stands under the last. */
    val topics = linkedMapOf("travel" to "Travel", "food" to "Food", "shopping" to "Shopping", "home" to "Home", OTHER to "Other")
    const val TOPIC_PARAM = "travel, food, shopping, home or other"
    /** The topic of the things of Always pack. They are on the packing list of each trip and never in the fixed start of a chat, so they stand on a page of their own and not among [topics]. */
    const val PACK = "pack"; const val ALWAYS_PACK = "Always pack"
    fun packs(m: Memory) = topic(m.topic) == PACK
    fun topic(t: String) = t.trim().lowercase().takeIf { it in topics || it == PACK }.orEmpty()

    const val ALWAYS = "Always"; const val FITS = "When it fits"; const val NEVER = "Never"
    val levers = listOf(ALWAYS, FITS, NEVER)
    fun lever(m: Memory) = if (m.never) NEVER else if (m.pinned) ALWAYS else FITS
    /** [now]: when it was turned down. A thing keeps its day while it stays under Not for me. */
    fun set(m: Memory, lever: String, now: Long) = m.copy(fresh = false, pinned = lever == ALWAYS, never = lever == NEVER, neverAt = if (lever != NEVER) 0 else if (m.never) m.neverAt else now)

    /** How much of a thing goes along: in the fixed start of a chat, and at the end of a message. */
    private const val START = 200; private const val END = 160
    private const val KNOWN = "\nKnown about the user:\n"
    fun atEnd(text: String) = text.replace('\n', ' ').take(END).trim().trimEnd('.')

    /** The words that go along. What was counted says its numbers too, as an answer needs them. */
    fun words(m: Memory): String = if (m.source != Insights.FOUND) m.text else Insights.counted(m).let { c -> (if (c == null || c.until.isEmpty()) "" else "Until ${c.day}: ") + listOfNotNull(m.text, c?.line).joinToString(". ") }
    /** Whether [told] is what was counted in [m], maybe with older numbers. */
    private fun same(m: Memory, told: String) = m.source == Insights.FOUND && (told == m.text || told.startsWith("${m.text}. "))

    // ---- what goes along ----

    /**
     * What the fixed start of a new chat holds, newest first and at most [room]: what counts always. [tells] is false where no decision model
     * can say when a thing fits. Then what counts when it fits goes in as well, as every memory did before there was a choice. What the person said
     * goes before what was counted.
     */
    fun start(all: List<Memory>, room: Int, tells: Boolean): List<Memory> {
        val (first, rest) = all.filter { !it.never && !packs(it) }.sortedWith(newest).partition { it.pinned }
        return (if (tells) first else first + rest.sortedBy { it.source == Insights.FOUND }).take(room)
    }
    private val newest = compareByDescending<Memory> { it.createdAt }.thenByDescending { it.id }

    /**
     * What a chat was told and what was taken back, in order, read from the [ends] of its messages. True is told. The things stand between
     * "; ", also the first and the last, so that "Likes tea" is not found in "Likes tea with milk".
     */
    private fun heard(ends: String): List<Pair<Boolean, String>> = said.findAll(ends).map { (it.groupValues[1] == TOLD) to "; ${it.groupValues[2]}; " }.toList()
    private const val TOLD = "Also known"; private const val BACK = "No longer counts for the user, do not use it"
    private val said = Regex("($TOLD|$BACK): (.*?)\\.(?= $BACK: | The user turned (?:off|on again) what you know| Write the reply, cards|]|\\n|$)")

    /**
     * What a message may still bring. The model reads the fixed [start] and the [ends] of the earlier messages again, so what it was told there
     * is not told twice. The last word counts: what was taken back and counts again is told again.
     */
    fun waiting(all: List<Memory>, start: String, ends: String): List<Memory> {
        val h = heard(ends); val first = "$start\n".substringAfterLast(KNOWN, "").let { "\n$it" }
        return all.filter { m -> !m.never && !(h.lastOrNull { "; ${atEnd(words(m))}; " in it.second }?.first ?: ("\n- ${words(m).take(START)}\n" in first)) }.sortedWith(newest)
    }

    private const val FIT_AT = 0.5
    /** Goes along with every message. A thing to pack goes along when the question is about packing. */
    private fun always(m: Memory) = m.pinned && !packs(m)
    /** One question for each topic that has something. A thing gets its own when it is under no topic, or when its topic has more than the [room]. */
    fun questions(waiting: List<Memory>, room: Int): JsonObject = buildJsonObject {
        val by = waiting.filter { !always(it) }.groupBy { m -> topic(m.topic).takeIf { it != OTHER }.orEmpty() }
        by.keys.filter { it.isNotEmpty() }.forEach { put("topic:$it", Decide.noul(asks.getValue(it))) }
        by.filter { it.key.isEmpty() || it.value.size > room }.values.flatten().forEach { put("thing:${it.id}", Decide.noul("Would a good answer to this message take into account that this is true of the user: \"${words(it).take(END)}\"?")) }
    }
    private val asks = mapOf(
        "travel" to "Is this message about a trip, getting somewhere, a ticket, a place to stay or a place to go to?",
        "food" to "Is this message about food, drink, cooking or a place to eat?",
        "shopping" to "Is this message about something to buy, wear or give?",
        "home" to "Is this message about where the user lives, their home, their area or things in it?",
        PACK to "Is this message about packing, or about what to take along on a trip?")

    /** Which of [waiting] the decision model finds fitting, by itself or by its topic, and how well. Null when it said nothing that can be read. */
    fun fitting(waiting: List<Memory>, said: Scored?): Map<Long, Double>? {
        if (said !is Scored.Of) return null
        return waiting.filter { !always(it) }.mapNotNull { m ->
            val own = said.p("thing:${m.id}"); val topic = said.p("topic:${m.topic}")
            if (maxOf(own ?: 0.0, topic ?: 0.0) >= FIT_AT) m.id to (own ?: topic!!) else null
        }.toMap()
    }

    /**
     * What goes with this message. What counts always goes without a question. Of the rest go those that share a word with it and those in [fit],
     * at most as many as the start of a chat takes, what fits best first. When nobody could say what fits, [fit] is null and the newest go along
     * too, so that a thing is rather once too often there than missing.
     */
    fun along(waiting: List<Memory>, text: String, fit: Map<Long, Double>?, room: Int): List<Memory> {
        val (first, rest) = waiting.partition(::always)
        val said = tailWords(text)
        val (shares, others) = rest.sortedBy { it.source == Insights.FOUND }.partition { m -> tailWords(m.text).any { it in said && (m.source != Insights.FOUND || it !in usual) } }
        val near = shares.map { it.id }.toSet()
        val go = if (fit == null) shares + others.filter { !packs(it) } else (shares + others.filter { it.id in fit }).sortedByDescending { maxOf(fit[it.id] ?: 0.0, if (it.id in near) FIT_AT else 0.0) }
        return first.take(room) + go.take(room)
    }

    /** Words of the sentences in [Insights] that say nothing about the subject. */
    private val usual = setOf("cost", "costs", "less", "when", "early", "more", "month", "since", "after", "before", "start", "pay", "until")

    /** What the fixed start or an earlier message names and what no longer counts, because it was turned down, changed or deleted. What was counted and still holds with new numbers counts. The start itself never changes. */
    fun gone(all: List<Memory>, start: String, ends: String): List<String> {
        val live = all.filter { !it.never }
        var rest = "$start\n"
        if (KNOWN in rest) live.map { "- ${words(it).take(START)}\n" }.sortedByDescending { it.length }.forEach { rest = rest.replace(it, "") }
        val known = rest.substringAfterLast(KNOWN, "").substringBefore("\n\n").lines().filter { it.startsWith("- ") }.map { it.drop(2) }
        val names = live.map { atEnd(words(it)) }.toSet(); val holds = live.filter { Insights.counted(it)?.until?.isEmpty() == true }
        val told = heard(ends).filter { it.first }.flatMap { p -> names.fold(p.second) { s, n -> s.replace("; $n; ", "; ") }.split("; ") }
        return (known + told).map(::atEnd).filter { t -> t.isNotEmpty() && t !in names && holds.none { same(it, t) } }.distinct()
    }
    fun goneLine(gone: List<String>) = if (gone.isEmpty()) "" else "$BACK: ${gone.joinToString("; ")}."
    const val ON_LINE = "The user turned on again what you know about them: what is listed as known about the user counts again."
    /** Said once when it is on again and the last word was [OFF_LINE]. */
    fun onLine(ends: String) = if (ends.lastIndexOf(OFF_LINE) > ends.lastIndexOf(ON_LINE)) ON_LINE else ""
    const val OFF_LINE = "The user turned off what you know about them: do not use what is listed as known about the user."
    fun offLine(start: String, ends: String) = if (KNOWN in "$start\n" || "Also known: " in ends) OFF_LINE else ""

    /** The things of [all] that went along with one message, read from its [end]. */
    fun sent(all: List<Memory>, end: String): List<Memory> = heard(end).filter { it.first }.joinToString("") { it.second }.let { told -> if (told.isEmpty()) emptyList() else told.split("; ").let { l -> all.filter { m -> "; ${atEnd(words(m))}; " in told || l.any { same(m, it) } } } }
    fun sentLine(n: Int) = "From About me: $n ${if (n == 1) "thing" else "things"}"

    // ---- what may be kept ----

    enum class Same { Yes, No, Unsure, Silent }
    enum class Verdict { Keep, Back, Refuse }
    fun same(p: Double?) = when { p == null -> Same.Silent; p >= 0.5 -> Same.Yes; p <= 0.2 -> Same.No; else -> Same.Unsure }

    /**
     * Whether a fact from a chat is kept. [asked]: the person asked to remember it, which always wins and brings a thing back that says the same.
     * [forgot]: something from this chat was deleted. Its words are gone, so nothing can be compared with them, and the chat keeps nothing more by itself.
     * [none]: nothing was turned down. [near]: it was turned down in this chat, or shares a word, for when no model could say whether it is the [same].
     */
    fun verdict(same: Same, asked: Boolean, forgot: Boolean, none: Boolean, near: Boolean): Verdict = when {
        asked -> if (!none && same == Same.Yes) Verdict.Back else Verdict.Keep
        forgot -> Verdict.Refuse
        none || same == Same.No -> Verdict.Keep
        same == Same.Silent -> if (near) Verdict.Refuse else Verdict.Keep
        else -> Verdict.Refuse
    }
    fun near(fact: String, chat: String, turned: List<Memory>): Boolean { val w = facts(fact); return turned.any { (chat.isNotEmpty() && it.chat == chat) || facts(it.text).any { x -> x in w } } }
    fun flat(s: String) = s.trim().trimEnd('.', '!').replace(Regex("\\s+"), " ").lowercase()

    /** Words that a model puts around a fact, which say nothing about where it comes from. */
    private val around = setOf("user", "users", "their", "they", "likes", "prefers", "wants", "always", "usually", "that", "with", "this", "when", "from", "have", "does")
    private fun facts(s: String) = tailWords(s) - around
    /** Without a model that can say it: at least half of the words of [fact] stand in what the person wrote. */
    fun saidIn(fact: String, message: String): Boolean { val w = facts(fact); val m = tailWords(message); return w.isNotEmpty() && w.count { it in m } * 2 >= w.size }

    const val REFUSED = "Not kept: the user turned this down before. Do not save it again unless they ask to remember it."
    const val FORGOT = "Not kept: the user deleted something from About me in this chat. Save something from it only when they ask to remember it."
    const val OFF = "Not kept: About me is turned off. The user can turn it on in About me."
    const val PRIVATE = "Not kept: this chat is about private notes, and About me goes with every chat."
    /** The fact is not the person's, see [Outside]. It is no error: the app asks them under the answer. */
    fun offered(from: String) = "$UNKEPT yet: it is from $from, and the user did not say it here or ask to remember it. The app asks them under your answer whether to keep it. Do not say that it is kept, noted or saved, and do not ask about it."
    private const val UNKEPT = "Not kept"
    /** Whether a call of [tool] ended without anything kept, so that an answer that says otherwise is wrong. [told] is what the model or the step got. */
    fun unkept(tool: String, told: String) = StepWords.name(tool) == "memory_save" && told.startsWith(UNKEPT)
    const val KNOWN_ALREADY = "Already in About me: "
    const val KEPT = "Kept in About me on this phone: "

    // ---- words on the page ----

    fun day(at: Long): String = SimpleDateFormat(if (SimpleDateFormat("yyyy", Locale.ENGLISH).let { it.format(Date(at)) == it.format(Date()) }) "d MMM" else "d MMM yyyy", Locale.ENGLISH).format(Date(at)).replace(' ', ' ')
    /** Where a thing comes from. Only what goes back to words of the person is called said. */
    fun proof(m: Memory, day: String = day(m.createdAt)) = when {
        m.source == Insights.FOUND -> Insights.counted(m)?.let { if (it.until.isEmpty()) it.proof else "Counted until ${it.day}" } ?: "Counted on this phone"
        m.source == "you" -> if (m.chat.isEmpty()) "You added this on $day" else "Saved from an answer on $day"
        m.said -> "You said this on $day"
        else -> "From a chat on $day"
    }
    /**
     * What a lever really does. [tells]: a decision model can say when a thing fits. [room]: how many things the fixed start of a chat takes.
     * [out]: this one is not among them, see [start].
     */
    fun does(lever: String, tells: Boolean, room: Int = 0, out: Boolean = false) = when (lever) {
        ALWAYS -> "Goes along in every new chat, and in an open one with your next message."
        NEVER -> "Caboose leaves it out and does not bring it up again."
        else -> if (tells) "Goes along when your question is about it, or when Caboose cannot tell." else "Goes along in every new chat, because your server has no model that can tell when it fits."
    } + if (out && lever != NEVER && (lever == ALWAYS || !tells)) " But your chat model has room for $room things at the start of a chat, and this one is older. It goes along when your question shares a word with it." else ""
    fun notForMe(things: Int, places: Int) = listOfNotNull(things.takeIf { it > 0 }?.let { "$it ${if (it == 1) "thing" else "things"}" }, places.takeIf { it > 0 }?.let { "$it ${if (it == 1) "place" else "places"}" }).joinToString(", ")

    /** The things of a topic in the order of the page: what counts always first, then the newest. */
    fun parts(all: List<Memory>): List<Pair<String, List<Memory>>> = all.filter { !it.never }.sortedWith(compareByDescending<Memory> { it.pinned }.then(newest)).groupBy { topic(it.topic).ifEmpty { OTHER } }.let { by -> topics.keys.mapNotNull { t -> by[t]?.let { t to it } } }

    /** What is under Always pack: what is on every list first, then in the order in which it came. */
    fun packing(all: List<Memory>): List<Memory> = all.filter { !it.never && packs(it) }.sortedWith(compareByDescending<Memory> { it.pinned }.thenBy { it.id })
    /** What a lever says of a thing of Always pack. */
    fun packs(lever: String) = when (lever) {
        ALWAYS -> "On the list of every trip."
        NEVER -> "On no list."
        else -> "On the list of each trip under Maybe for this trip. You decide each time."
    }

    /** All of it as plain text, for Save as a file. */
    fun file(all: List<Memory>, day: (Long) -> String = ::day): String = buildString {
        append(TITLE).append('\n')
        (parts(all).map { (t, l) -> topics[t] to l } + listOf(ALWAYS_PACK to packing(all)).filter { it.second.isNotEmpty() }).forEach { (t, l) -> append('\n').append(t).append('\n'); l.forEach { append("- ").append(words(it)).append(" (").append(if (it.pinned) "$ALWAYS. " else "").append(proof(it, day(it.createdAt))).append(")\n") } }
        all.filter { it.never }.sortedWith(newest).takeIf { it.isNotEmpty() }?.let { l -> append("\nNot for me\n"); l.forEach { append("- ").append(words(it)).append(" (").append(proof(it, day(it.createdAt))).append(")\n") } }
    }.replace(' ', ' ')
}
