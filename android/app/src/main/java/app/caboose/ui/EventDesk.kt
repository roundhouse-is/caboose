package app.caboose.ui

import android.content.Context
import app.caboose.calendar.CalendarAdd
import app.caboose.calendar.CalendarChange
import app.caboose.calendar.EventChange
import app.caboose.calendar.EventGroup
import app.caboose.calendar.EventResults
import app.caboose.calendar.EventStep
import app.caboose.calendar.KeptEvent
import app.caboose.calendar.Looked
import app.caboose.calendar.Occurrence
import app.caboose.calendar.Seen
import app.caboose.calendar.UndoChain
import app.caboose.calendar.Written
import app.caboose.data.AppDb
import app.caboose.data.Message
import app.caboose.net.RhException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.ZoneId

/** How one card of [EventGroup] stands now. [looked]: what the calendar says of each event, nothing while it was not asked. */
data class EventCardNow(val looked: Map<String, Looked> = emptyMap(), val saving: Boolean = false, val undoing: Boolean = false, val fault: Fault? = null, val held: Held? = null) {
    /** What was tapped and is not saved, by its event. */
    data class Fault(val key: String, val said: String, val again: (() -> Unit)?)
    /** A change of an event with other people, that waits for a word of the person. */
    data class Held(val key: String, val was: Looked.There, val now: Occurrence, val remind: Int?)
}

/** The result cards of one chat: reads their events again, saves what is tapped at once, and takes back one step at a time. */
internal class EventDesk(private val ctx: Context, private val scope: CoroutineScope, private val db: () -> AppDb, private val say: (String) -> Unit, /** Tells the kept turn and the steps what became of an undo. */ private val read: suspend (Written) -> Looked = { CalendarChange.look(ctx, it) }, private val clock: () -> Long = System::currentTimeMillis, private val anew: suspend (EventsOut, Message) -> Unit) {
    private val _now = MutableStateFlow<Map<Long, EventCardNow>>(emptyMap())
    val now: StateFlow<Map<Long, EventCardNow>> = _now
    private class CardLock { val mutex = Mutex(); var refs = 0 }
    private val locks = HashMap<Long, CardLock>()
    private val activeUndos = HashMap<Long, Int>()
    private fun isUndoing(id: Long): Boolean = synchronized(activeUndos) { (activeUndos[id] ?: 0) > 0 }
    /** One after the other per card, so unrelated cards do not wait for each other. */
    private suspend fun <T> one(g: EventGroup, block: suspend () -> T): T {
        val slot = synchronized(locks) { locks.getOrPut(g.id) { CardLock() }.also { it.refs++ } }
        return try {
            slot.mutex.withLock { block() }
        } finally {
            synchronized(locks) { if (--slot.refs == 0 && locks[g.id] === slot) locks.remove(g.id) }
        }
    }
    private fun set(g: EventGroup, f: (EventCardNow) -> EventCardNow) = _now.update { it + (g.id to f(it[g.id] ?: EventCardNow())) }
    private val here get() = ZoneId.systemDefault()

    /** Reads the events of [g] as they are now. */
    suspend fun look(g: EventGroup) {
        val fresh = EventResults.fresh(g.rows.last(), System.currentTimeMillis(), here)
        val all = g.events.associate { e -> e.key to if (e.gone) Looked.Gone else read(e.last) }
        // What stands at the same time matters while the event is new, and not each time an old chat is opened.
        val seen = all.values.filterIsInstance<Looked.There>().map { it.o }
        val far = if (!fresh || seen.isEmpty()) emptyList() else CalendarAdd.far(ctx, seen.map { it.begin to it.end })
        val now = if (!fresh) all else all.mapValues { (_, l) -> if (l is Looked.There) l.copy(clash = clash(l.o, far) ?: l.clash) else l }
        set(g) { it.copy(looked = now) }
    }
    private suspend fun clash(o: Occurrence, far: List<Occurrence>): String? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        CalendarAdd.clash(CalendarAdd.event(o, here), CalendarAdd.near(ctx, o.begin, o.end, far).filter { if (o.event != 0L) it.event != o.event else it.uid != o.uid }, here) }

    fun change(g: EventGroup, keys: List<String>, c: EventChange) { scope.launch { save(g, keys, c) } }
    fun takeOut(g: EventGroup, key: String) { scope.launch { save(g, listOf(key), null) } }
    fun undo(g: EventGroup) { scope.launch { back(g) } }
    fun leave(g: EventGroup) = set(g) { it.copy(held = null) }
    fun send(g: EventGroup) { val h = _now.value[g.id]?.held ?: return; scope.launch { one(g) { put(g, listOf(h.key), listOf(EventStep(h.was.o, h.now, h.was.facts ?: return@one, remind = h.remind, had = h.was.remind))) { send(g) } } } }

    /** Saves [c] for the events [keys] of the card, or takes them out when it is null. */
    internal suspend fun save(g: EventGroup, keys: List<String>, c: EventChange?) = one(g) {
        val s = _now.value[g.id] ?: return@one; val again = { if (c == null) takeOut(g, keys.single()) else change(g, keys, c) }
        set(g) { it.copy(fault = null) }
        val steps = ArrayList<EventStep>()
        for (key in keys) {
            val e = g.events.firstOrNull { it.key == key } ?: continue; val shown = s.looked[key] as? Looked.There ?: continue
            val held = s.held?.takeIf { it.key == key }
            val fresh = read(e.last)
            if (fresh is Looked.There && fresh.seen != shown.seen || fresh is Looked.Gone) {
                set(g) { it.copy(looked = it.looked + (key to fresh), held = null, fault = EventCardNow.Fault(key, "It was changed in your calendar just now, so nothing is saved.", null)) }; return@one
            }
            val (now, remind) = try { if (c == null) null to null else EventResults.after(held?.now ?: shown.o, c, here, EventResults.open(e)) } catch (x: RhException) { set(g) { it.copy(fault = EventCardNow.Fault(key, x.message.orEmpty(), null)) }; return@one }
            if (fresh !is Looked.There) { fault(g, key, shown.seen, now?.let { Seen.of(it, remind) }, if (fresh == Looked.Blind) "Android does not let Caboose change your calendar." else AWAY, again); return@one }
            val f = fresh.facts ?: return@one
            val ring = remind ?: held?.remind
            if (now != null && f.guests > 0) { set(g) { it.copy(held = if (now == fresh.o && ring == null) null else EventCardNow.Held(key, fresh, now, ring)) }; return@one }
            if (now != null && now == fresh.o && (ring == null || ring == fresh.remind)) continue
            steps += EventStep(fresh.o, now, f, remind = ring, had = fresh.remind)
        }
        if (steps.isNotEmpty()) put(g, keys, steps, again)
    }

    private fun fault(g: EventGroup, key: String, was: Seen, now: Seen?, why: String, again: () -> Unit) =
        set(g) { it.copy(saving = isUndoing(g.id), held = null, fault = EventCardNow.Fault(key, "${if (now == null) "It is still there." else EventResults.wanted(was, now, clock(), here) + " is not saved."} $why", again)) }

    private suspend fun put(g: EventGroup, keys: List<String>, steps: List<EventStep>, again: () -> Unit) {
        set(g) { it.copy(saving = true) }
        val first = steps[0]
        val made = try { CalendarChange.write(ctx, steps, g.events.first { it.key == keys[0] }.last.call) }
            catch (e: CancellationException) { set(g) { it.copy(saving = isUndoing(g.id)) }; throw e }
            catch (e: Exception) { return fault(g, keys[0], Seen.of(first.was, first.had), first.now?.let { Seen.of(it, first.remind ?: first.had) }, if (e.message == CalendarChange.NO_ANSWER) AWAY else e.message.orEmpty(), again) }
        steps.zip(made).forEach { (s, w) -> CalendarChange.told(s, w, here) }
        val words = if (first.now == null) OUT else EventResults.saved(made[0].from!!, made[0].seen!!, clock(), here)
        // An event keeps its place on the card also when one day of a series became an event of its own.
        val by = g.events.filter { it.key in keys }
        write(g, words, made.map { w -> w.copy(instead = by.firstOrNull { it.last.key == w.key || it.last.uid.isNotEmpty() && it.last.uid == w.uid }?.key?.takeIf { it != w.key }.orEmpty()) })
    }

    /** The event is not in the calendar any more, and the person wants it back. */
    fun again(g: EventGroup, e: KeptEvent) { scope.launch { one(g) {
        val s = e.last.seen ?: return@one; set(g) { it.copy(saving = true, fault = null) }
        val w = try { CalendarAdd.again(ctx, e.last, s) } catch (x: CancellationException) { throw x }
            catch (x: Exception) { set(g) { it.copy(saving = isUndoing(g.id), fault = EventCardNow.Fault(e.key, "It is not added. ${x.message.orEmpty()}") { again(g, e) }) }; return@one }
        write(g, AGAIN, listOf(w.copy(seen = s, instead = e.key)))
    } } }

    private suspend fun write(g: EventGroup, words: String, made: List<Written>) {
        val row = Message(conversationId = g.rows[0].conversationId, role = "system", content = words, createdAt = System.currentTimeMillis(), kind = CalendarAdd.KIND, made = UndoChain.encode(made.map { it.copy(on = g.id) }))
        db().dao().insert(row)
        val fresh = made.associate { w -> w.instead.ifEmpty { w.key } to if (w.how == Written.OUT || w.how == Written.HIDDEN) Looked.Gone else read(w) }
        set(g) { it.copy(looked = it.looked + fresh, saving = isUndoing(g.id), fault = null, held = null) }
    }

    /** What one Undo said, and what it did to each of its rows. */
    internal class Back(val said: String, val outs: List<EventsOut>)
    /** Takes back the last step of [g]. What was tapped goes without a trace, and what the answer did leaves one note under it. Null when there was nothing. */
    internal suspend fun back(g: EventGroup): Back? {
        synchronized(activeUndos) { activeUndos[g.id] = (activeUndos[g.id] ?: 0) + 1 }
        set(g) { it.copy(saving = true, undoing = true, fault = null, held = null) }
        return try {
            one(g) {
                val dao = db().dao(); val tapped = g.tapped; val all = g.events; val outs = ArrayList<EventsOut>()
                var said = ""
                for (r in g.step) {
                    val u = undoEvents(ctx, dao, r) ?: continue; outs += u
                    if (tapped) { if (u.out) dao.messagesOnce(r.conversationId).firstOrNull { it.id == r.id && it.kind == CalendarAdd.OUT }?.let { dao.deleteMessage(it.id) } }
                    anew(if (tapped) EventsOut(u.said, u.out, others = u.others) else u, r)
                    // The rows before it are about the same events, and stay whole for the next try.
                    if (!u.out) break
                }
                if (outs.isEmpty()) return@one null
                val notes = if (tapped) emptyList() else dao.messagesOnce(g.rows[0].conversationId).filter { m -> m.kind == CalendarAdd.OUT && g.step.any { it.id == m.id } }.sortedBy { it.id }
                if (notes.size > 1) {
                    // One Undo, one note.
                    val clean = outs.none { CalendarAdd.LEFT in it.said } && outs.size == g.step.size; val n = all.size
                    val words = if (!clean) notes.map { it.content }.distinct().joinToString(" ") else if (g.whole && all.isNotEmpty() && all.all { it.first.how.isEmpty() }) CalendarAdd.outAgain(n) else CalendarAdd.BACK
                    notes.drop(1).forEach { dao.deleteMessage(it.id) }
                    dao.update(notes[0].copy(content = words, made = notes.flatMap { CalendarAdd.written(it.made) }.ifEmpty { null }?.let(UndoChain::encode)))
                    said = words; say(words)
                } else { said = outs.last().said; if (!tapped || CalendarAdd.LEFT in said || !outs.last().out) say(said) }
                // The card stays with what is left of it.
                EventResults.of(dao.messagesOnce(g.rows[0].conversationId)).firstOrNull { it.id == g.id }?.let { look(it) }
                Back(said, outs)
            }
        } finally {
            val left = synchronized(activeUndos) {
                val n = (activeUndos[g.id] ?: 1) - 1
                if (n > 0) { activeUndos[g.id] = n; n } else { activeUndos.remove(g.id); 0 }
            }
            if (left == 0) set(g) { it.copy(saving = false, undoing = false) }
        }
    }

    companion object {
        const val AWAY = "The calendar of your mail account cannot be reached."
        const val OUT = "Taken out"
        const val AGAIN = "Added again"
    }
}
