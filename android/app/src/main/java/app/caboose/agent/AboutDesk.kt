package app.caboose.agent

import android.content.Context
import app.caboose.data.AppDb
import app.caboose.data.Memory
import app.caboose.data.ModelJob
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.net.Decide
import app.caboose.net.Scored
import app.caboose.net.Word
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

/** What About me does with the store and the decision model. The rules are in [AboutMe]. */
class AboutDesk(private val db: AppDb, private val s: () -> Settings,
    private val ask: suspend (JsonObject, JsonObject, Long) -> Scored = { q, state, ms -> Decide.of(s()).scores(q, state, ms, "interactive") },
    /** The chat model for short jobs, where no decision model answers. */
    private val word: suspend (String, String) -> Word? = { q, data -> Decide(s().of(ModelJob.Chat), null).word(Router.pick(Action.Background, s(), "").model, q, data, WORD_MS, "about-me", "interactive") },
    /** Keeps what was deleted of what was counted. */
    private val save: ((Settings) -> Settings) -> Unit = {}) {
    constructor(ctx: Context) : this(AppDb.get(ctx), { Prefs.get(ctx).value }, save = { Prefs.get(ctx).update(it) })

    private val dao get() = db.dao()

    // ---- what a message brings ----

    /** The part of a message's tail that is from About me. [start] is the fixed start of the chat and [chat] names it, for what earlier messages brought. [asked]: the message itself, which may have an answer already. The next one does not see what that one got. */
    suspend fun tail(chat: String, text: String, start: String, room: Int, asked: Long = 0): Tail {
        val ends = ends(chat, asked)
        if (s().aboutOff) return Tail(emptyList(), AboutMe.offLine(start, ends))
        val all = dao.memoriesOnce(); val waiting = AboutMe.waiting(all, start, ends)
        return Tail(AboutMe.along(waiting, text, fit(all, waiting, text, room), room).map { AboutMe.atEnd(AboutMe.words(it)) }, note(all, start, ends))
    }
    private suspend fun ends(chat: String, asked: Long = 0) = db.turns().of(chat).filter { asked <= 0 || it.messageId < asked }.joinToString("\n") { it.tail }
    private fun note(all: List<Memory>, start: String, ends: String) = listOf(AboutMe.onLine(ends), AboutMe.goneLine(AboutMe.gone(all, start, ends))).filter { it.isNotEmpty() }.joinToString(" ")
    data class Tail(val known: List<String>, val note: String)

    private suspend fun fit(all: List<Memory>, waiting: List<Memory>, text: String, room: Int): Map<Long, Double>? {
        // Without a decision model a chat has them in its start. One that began while there was a model gets them here.
        if (!tells(s())) return AboutMe.start(all, room, false).associate { it.id to 1.0 }
        // A photo without words: nobody can tell.
        if (text.isBlank()) return null
        val q = AboutMe.questions(waiting, room)
        if (q.isEmpty()) return emptyMap()
        return AboutMe.fitting(waiting, ask(q, buildJsonObject { put("message", text.take(1_500)) }, FIT_MS))
    }

    /** For a session that hears a message only after it was sent: everything that counts and is not in its start. */
    suspend fun beside(chat: String, start: String, room: Int): String {
        val ends = ends(chat)
        if (s().aboutOff) return AboutMe.offLine(start, ends).let { if (it.isEmpty()) "" else "\n\n" + it }
        val all = dao.memoriesOnce(); val note = note(all, start, ends)
        val more = AboutMe.waiting(all, start, ends).filter { !AboutMe.packs(it) }.sortedByDescending { it.pinned }.take(room)
        return (if (more.isEmpty()) "" else "\n\nAlso known about the user, use it only where it fits:\n" + more.joinToString("\n") { "- " + AboutMe.atEnd(AboutMe.words(it)) }) + if (note.isEmpty()) "" else "\n\n" + note
    }

    // ---- what a chat wants to keep ----

    data class Kept(val told: String, /** The words of the new thing, or null when nothing new is there. */ val text: String?, /** What the person is asked instead. */ val offer: MemoryOffer? = null)

    /** A fact that the model of [chat] wants to keep. [message] is what the person wrote last. With [outside] the fact may be from others: then only what the person said or asked for is kept at once. */
    suspend fun learn(fact: String, topic: String, chat: String, message: String, outside: Outside? = null, now: Long = System.currentTimeMillis()): Kept = lock.withLock {
        if (s().aboutOff) return Kept(AboutMe.OFF, null)
        if (app.caboose.folders.PrivateNotes.of(dao.conversation(chat)) > 0) return Kept(AboutMe.PRIVATE, null)
        val all = dao.memoriesOnce(); val flat = AboutMe.flat(fact)
        all.firstOrNull { !it.never && AboutMe.flat(it.text) == flat }?.let { return Kept(AboutMe.KNOWN_ALREADY + it.text, null) }
        val turned = all.filter { it.never }.sortedByDescending { it.chat == chat }.take(COMPARED); val forgot = dao.conversation(chat)?.forgot == true
        val guarded = turned.isNotEmpty() || forgot; val exact = turned.firstOrNull { AboutMe.flat(it.text) == flat }
        // What this chat asked about or kept before: the paper is read again with each message, and the model finds other words for the same.
        val held = if (outside == null) emptyList() else dao.messagesOnce(chat).mapNotNull(MemoryOffer::of).takeLast(HELD) + all.filter { !it.never && it.chat == chat }.take(HELD).map { MemoryOffer(it.text, state = HERE) }
        val said = judge(fact, message, turned, guarded, outside, held)
        val own = outside == null || theirs(fact, message, outside, said)
        val asked = guarded && (said?.p("asked")?.let { it >= SURE || outside != null && Outside.theirs(null, said.p("wanted")) == true } ?: (word(ASKED, message.take(1_500)) == Word.Yes))
        val likest = exact ?: turned.maxByOrNull { said?.p("same:${it.id}") ?: -1.0 }
        val same = if (exact != null) AboutMe.Same.Yes else if (turned.isEmpty()) AboutMe.Same.No
            else if (turned.all { said?.p("same:${it.id}") != null }) AboutMe.same(said?.p("same:${likest!!.id}")) else bySmall(fact, turned)
        val m = Memory(text = fact, source = "learned", createdAt = now, topic = AboutMe.topic(topic).takeIf { it in AboutMe.topics }.orEmpty().ifEmpty { said?.let(::sorted).orEmpty() }, chat = chat,
            said = said?.p("said")?.let { it >= SURE } ?: AboutMe.saidIn(fact, message))
        val verdict = AboutMe.verdict(same, asked, forgot, turned.isEmpty(), AboutMe.near(fact, chat, turned))
        if (!own && verdict != AboutMe.Verdict.Refuse) {
            val before = held.withIndex().lastOrNull { (i, o) -> AboutMe.flat(o.text) == flat || (said?.p("held:$i")?.let { AboutMe.same(it) == AboutMe.Same.Yes } ?: AboutMe.saidIn(fact, o.text)) }?.value
            if (before?.state == MemoryOffer.NO) return Kept(AboutMe.REFUSED, null)
            if (before?.state == HERE) return Kept(AboutMe.KNOWN_ALREADY + before.text, null)
            return Kept(AboutMe.offered(outside!!.from), null, MemoryOffer(fact, m.topic, outside.from).takeIf { before == null })
        }
        when (verdict) {
            AboutMe.Verdict.Refuse -> Kept(if (forgot && same != AboutMe.Same.Yes) AboutMe.FORGOT else AboutMe.REFUSED, null)
            // The words of the person stand in the place of what was turned down. Where no model names it, that stays where it is.
            AboutMe.Verdict.Back -> { val old = likest?.takeIf { it === exact || said != null }; if (old != null) dao.update(m.copy(id = old.id, key = old.key, topic = m.topic.ifEmpty { old.topic })) else dao.insert(m); Kept(AboutMe.KEPT + fact, fact) }
            AboutMe.Verdict.Keep -> { dao.insert(m); Kept(AboutMe.KEPT + fact, fact) }
        }
    }

    /** Whether [fact] is from the person and not from what the chat has read. */
    suspend fun theirs(fact: String, message: String, outside: Outside): Boolean = theirs(fact, message, outside, if (tells(s())) ask(Outside.questions(fact), outside.state(message), LEARN_MS) as? Scored.Of else null)
    private suspend fun theirs(fact: String, message: String, outside: Outside, said: Scored.Of?): Boolean = Outside.theirs(said?.p("said"), said?.p("wanted"))
        ?: when (word(Outside.either(fact), outside.state(message).toString())) { Word.Yes -> true; Word.No, Word.Unsure -> false; else -> AboutMe.saidIn(fact, message + "\n" + outside.earlier) }

    private suspend fun judge(fact: String, message: String, turned: List<Memory>, guarded: Boolean, outside: Outside?, held: List<MemoryOffer>): Scored.Of? {
        if (!tells(s())) return null
        val q = buildJsonObject {
            put("said", Decide.noul("Does the user themselves say this in their message, in whatever words or language: \"${fact.take(300)}\"?"))
            put("topic", topicOf(fact))
            if (outside != null) Outside.questions(fact).forEach { (k, v) -> put(k, v) }
            if (guarded) put("asked", Decide.noul(ASKED))
            fun same(text: String) = Decide.noul("Do these two say the same about a person? One: \"${text.take(300)}\" The other: \"${fact.take(300)}\"")
            turned.forEach { put("same:${it.id}", same(it.text)) }
            held.forEachIndexed { i, o -> put("held:$i", same(o.text)) }
        }
        return ask(q, outside?.state(message) ?: buildJsonObject { put("message", message.take(1_500)) }, LEARN_MS) as? Scored.Of
    }
    private suspend fun bySmall(fact: String, turned: List<Memory>): AboutMe.Same =
        when (word("Does the new fact say the same about a person as one of the old ones?", "New fact: $fact\nOld ones:\n" + turned.joinToString("\n") { "- ${it.text.take(300)}" })) {
            Word.Yes -> AboutMe.Same.Yes; Word.No -> AboutMe.Same.No; Word.Unsure -> AboutMe.Same.Unsure; else -> AboutMe.Same.Silent
        }

    // ---- what the person does ----

    /** The person wants to keep what they were asked about. Their word brings it back when it was turned down. False when nothing may be kept. */
    suspend fun keep(o: MemoryOffer, chat: String, now: Long = System.currentTimeMillis()): Boolean = lock.withLock {
        if (s().aboutOff) return false
        val old = dao.memoriesOnce().firstOrNull { AboutMe.flat(it.text) == AboutMe.flat(o.text) }
        if (old != null && !old.never) return true
        val m = Memory(id = old?.id ?: 0, text = o.text, source = "learned", createdAt = now, topic = AboutMe.topic(o.topic).takeIf { it in AboutMe.topics }.orEmpty(), chat = chat)
        if (old != null) dao.update(m.copy(key = old.key)) else dao.insert(m)
        true
    }

    /** The person writes a thing on the page. It takes the same one off Not for me. */
    suspend fun add(text: String, now: Long = System.currentTimeMillis()): Boolean = lock.withLock {
        val t = text.trim().ifEmpty { return false }
        val old = dao.memoriesOnce().firstOrNull { AboutMe.flat(it.text) == AboutMe.flat(t) && !AboutMe.packs(it) }
        when {
            old == null -> dao.insert(Memory(text = t, source = "you", createdAt = now))
            old.never -> dao.update(old.copy(text = t, source = "you", counted = "", never = false, neverAt = 0))
            else -> return false
        }
        true
    }
    /** [text] is on the packing list of every trip from now on. Gives the thing, and what it was before when it was there already. */
    suspend fun pack(text: String, now: Long = System.currentTimeMillis()): Pair<Memory, Memory?>? = lock.withLock {
        val t = text.trim().ifEmpty { return null }
        val old = dao.memoriesOnce().firstOrNull { AboutMe.packs(it) && AboutMe.flat(it.text) == AboutMe.flat(t) }
        if (old != null) return (old.copy(pinned = true, never = false, neverAt = 0).also { if (it != old) dao.update(it) }) to old
        val m = Memory(text = t, source = "you", createdAt = now, topic = AboutMe.PACK, pinned = true)
        m.copy(id = dao.insert(m)) to null
    }
    /** Undo of [pack]. */
    suspend fun unpack(done: Pair<Memory, Memory?>) { val (m, old) = done; if (old != null) dao.update(old) else dao.deleteMemory(m.id) }
    /** The words of the person count from here on. With [topic] it also moves. */
    suspend fun change(m: Memory, text: String, topic: String) = text.trim().let { t ->
        dao.update(if (t == m.text || t.isEmpty()) m.copy(topic = topic, fresh = false) else m.copy(text = t, topic = topic, counted = "", fresh = false, source = "you", chat = "", said = false, createdAt = System.currentTimeMillis()))
    }
    /** The person keeps a new one that was counted. */
    suspend fun keep(m: Memory) = dao.update(m.copy(fresh = false))
    suspend fun set(m: Memory, lever: String) = dao.update(AboutMe.set(m, lever, System.currentTimeMillis()))
    /** Puts things back as they were, also those that are gone. Like [delete] it goes on when the page is left meanwhile, so that nothing is half done. */
    suspend fun back(old: List<Memory>, forgot: Map<String, Boolean> = emptyMap()): Unit = withContext(NonCancellable) {
        val here = dao.memoriesOnce().map { it.id }.toSet()
        old.forEach { if (it.id in here) dao.update(it) else dao.insert(it) }
        forgot.forEach { (c, on) -> dao.setForgot(c, on) }
        old.map { it.key }.filter { it.isNotEmpty() }.toSet().let { keys -> if (keys.any { it in s().aboutGone }) save { it.copy(aboutGone = it.aboutGone - keys) } }
    }
    /** Deletes the words. Their chats note that something went, so that it does not come back from there. Returns what [back] needs for that. */
    suspend fun delete(l: List<Memory>): Map<String, Boolean> = withContext(NonCancellable) {
        val chats = l.filter { it.source != "you" && it.chat.isNotEmpty() }.map { it.chat }.distinct().mapNotNull { dao.conversation(it) }.associate { it.id to it.forgot }
        val now = System.currentTimeMillis(); val keys = l.map { it.key }.filter { it.isNotEmpty() }
        if (keys.isNotEmpty()) save { it.copy(aboutGone = it.aboutGone + keys.associateWith { now }) }
        l.forEach { dao.deleteMemory(it.id) }; chats.keys.forEach { dao.setForgot(it, true) }
        chats
    }
    /** Undo of the note in a chat. */
    suspend fun undo(text: String, chat: String) {
        val m = dao.memoriesOnce().filter { !it.never && it.text == text }.let { l -> l.firstOrNull { it.chat == chat } ?: l.firstOrNull() } ?: return
        delete(listOf(m)); if (m.source != "you") dao.setForgot(chat, true)
    }

    // ---- topics ----

    /** Finds a topic for what has none. What the model does not place stands under Other; without an answer it is tried again the next time. */
    suspend fun sort() {
        if (s().aboutOff || !tells(s()) || !sorting.tryLock()) return
        try {
            for (some in dao.memoriesOnce().filter { it.topic.isEmpty() && !it.never }.chunked(BATCH)) {
                val q = buildJsonObject { some.forEach { put("topic:${it.id}", topicOf(it.text)) } }
                val said = try { ask(q, buildJsonObject { put("task", "Sort facts for a list") }, SORT_MS) as? Scored.Of } catch (e: CancellationException) { throw e } catch (_: Exception) { null } ?: return
                some.forEach { m -> if (said.odds("topic:${m.id}") != null) dao.sortMemory(m.id, sorted(said, "topic:${m.id}").ifEmpty { AboutMe.OTHER }) }
            }
        } finally { sorting.unlock() }
    }

    companion object {
        private val lock = Mutex(); private val sorting = Mutex()
        private const val FIT_MS = 3_000L; private const val LEARN_MS = 5_000L; private const val WORD_MS = 8_000L; private const val SORT_MS = 20_000L
        private const val SURE = 0.8; private const val TOPIC_AT = 0.6; private const val COMPARED = 60; private const val HELD = 6; private const val HERE = "kept"; private const val BATCH = 20
        private const val ASKED = "Does the user ask in this message to remember, note or save something about them?"

        /** A decision model is there and answers. */
        fun tells(s: Settings) = Decide.model(s) != null && !Decide.of(s).failed()
        /** For the words on the page: nothing is said about a server whose models are not known yet. */
        fun mayTell(s: Settings) = tells(s) || s.of(ModelJob.Chat).id !in Catalog.lists.value

        private fun topicOf(fact: String) = Decide.choice("What is this fact about a person useful for? \"${fact.take(300)}\"", linkedMapOf(
            "travel" to "Trips, getting about, tickets, places to stay", "food" to "What they eat, drink or cook, and places to eat", "shopping" to "Things to buy, sizes, brands, gifts",
            "home" to "Where they live, their home and things in it", AboutMe.OTHER to "Something else, or it is not clear"))
        internal fun sorted(said: Scored.Of, q: String = "topic") = said.odds(q)?.maxByOrNull { it.value }?.takeIf { it.value >= TOPIC_AT }?.key.orEmpty().let(AboutMe::topic)
    }
}
