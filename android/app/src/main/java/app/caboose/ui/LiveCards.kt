package app.caboose.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.getTextLayoutResult
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import app.caboose.agent.Agent
import app.caboose.agent.AgentEvent
import app.caboose.agent.Jobs
import app.caboose.agent.SelfHelp
import app.caboose.agent.SelfHelpApp
import app.caboose.agent.ToolNames
import app.caboose.agent.ToolStep
import app.caboose.asks.*
import app.caboose.calendar.CalendarAdd
import app.caboose.calendar.EventResults
import app.caboose.cards.FactCard
import app.caboose.cards.FactCards
import app.caboose.computer.ComputerWebsites
import app.caboose.data.AppDb
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.Prefs
import app.caboose.data.SavedSteps
import app.caboose.net.Decide
import app.caboose.turns.Away
import kotlin.math.max
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** A card of a talk: one that asks, or what was done. [events]: the row in the chat of events that were written. [back]: what became of an undo. */
data class LiveCard(val step: ToolStep, val gate: GateReq? = null, val events: Message? = null, val facts: String = "", val at: LocalTime = LocalTime.now(), val back: String = "", val atMs: Long = System.currentTimeMillis()) {
    val id get() = step.id
    val asks get() = gate != null
    fun undoes(now: Long = System.currentTimeMillis()) = !asks && back.isEmpty() && step.status == "done" && (events != null || step.undo.isNotEmpty() || step.card?.let { it.kind == FactCard.REMINDER && FactCards.undoes(it, now) } == true)
    /** The line that stands over what was done. */
    val head: String get() = when {
        back.isNotEmpty() -> back
        step.status == "denied" -> NOT + when (step.name) { "calendar.add" -> "added"; "email.send" -> "sent"; else -> "done" }
        step.status == "failed" -> "${ToolNames.plain(step.name)}: failed"
        // Nobody can tell, so it is not told as done.
        step.status == app.caboose.agent.CutStep.UNSURE -> app.caboose.agent.CutStep.LINE
        step.status != "done" -> "One moment"
        step.name == "email.send" -> "Sent, ${clock.format(at)}"
        step.name == "calendar.add" && events != null -> "In your calendar" + if (step.decision == "auto") ", auto mode" else ""
        else -> receiptText(step.name, step.decision, step.result)
    }

    /** What stands under [head]. Once events are taken back it no longer says that they were added. */
    val lines: List<String> get() = facts.lines().filter { it.isNotBlank() }.map { it.removeSuffix("?") }.filter { it != head && (back.isEmpty() || events == null || app.caboose.calendar.CalendarAdd.added("$it.") == null) }

    companion object {
        private const val NOT = "Not "
        const val OUT = "Taken out again"
        private val clock = DateTimeFormatter.ofPattern("HH:mm")
        /** What a talk shows of [s]: what a card asked, and what was changed without one. */
        fun shows(s: ToolStep) = s.status != "waiting" && s.status != "running" && (s.decision.isNotBlank() || s.undo.isNotEmpty() || s.card?.kind == FactCard.REMINDER || s.acted == true && s.risk != "read")
    }
}

/** The cards of one talk, for both ways of Live: what asks is asked aloud and answered by voice or by a tap, and what was done stays with its Undo. */
internal class LiveCards(private val ctx: Context, private val prefs: Prefs, private val scope: CoroutineScope, private val db: () -> AppDb, private val chat: () -> String?, /** The loop makes a sound now. */ internal val loop: () -> Boolean) {
    private val _list = MutableStateFlow<List<LiveCard>>(emptyList())
    val list: StateFlow<List<LiveCard>> = _list
    /** How the way of Live that runs now speaks, and how it answers something else meanwhile. */
    @Volatile var mouth: suspend (String) -> Boolean = { false }
    @Volatile var aside: suspend (String) -> Unit = {}
    /** The same for the player of a session, which is another one. Null while the loop speaks. */
    @Volatile var session: (() -> Boolean)? = null
    val asks = LiveAsk(scope, { mouth(it) }, ::judge, { aside(it) }, { loop() || session?.invoke() == true })
    private val gates = HashMap<String, GateReq>()

    /** What the steps of events that were taken back say now, by their id. An answer that is saved later gets it from here. */
    private val anew = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val undoing = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    fun now(steps: List<ToolStep>) = steps.map { s -> anew[s.id]?.let { s.copy(result = it) } ?: s }
    fun clear() { _list.value = emptyList(); anew.clear() }
    /** The next request begins: what was done stays as lines, what was only looked up was never here. */
    private fun put(id: String, make: (LiveCard?) -> LiveCard?) = _list.update { l ->
        val i = l.indexOfFirst { it.id == id }; val now = make(l.getOrNull(i))
        if (now == null) l else if (i < 0) l + now else l.toMutableList().also { it[i] = now }
    }

    private fun word(s: app.caboose.data.Settings) = Decide(s.of(ModelJob.Chat), null)
    /** The model that the person chose, as for every other decision of the chat. The small one for side jobs missed more of the yes answers. */
    private fun small(s: app.caboose.data.Settings) = s.chatModel
    private suspend fun judge(asked: String, words: String, light: Boolean): Reply {
        val s = prefs.value; val d = word(s); val m = small(s)
        return SpokenJudge.ask(asked, words, light, SpokenJudge.Judges(
            { q, st, ms -> Decide.of(s).scores(q, st, ms, "interactive") }, { q, data, ms -> d.word(m, q, data, ms, "live.agrees", "interactive") },
            { sys, data, ms -> d.sort(m, sys, data, ms, "live.sorts", "interactive") }))
    }

    private inner class Voice(val g: GateReq, val locked: Boolean) : AskingCard {
        override val id get() = g.step.id
        /** What the card showed before the last change. */
        private var was: GateCall.Now? = null
        /** What the last spoken change did to an event, and the revision that it made. */
        private var moved: Pair<Int, String>? = null
        /** The revision that a spoken change makes, which is told by the voice itself. */
        @Volatile var told = -1; private set
        override fun asked(): AskedCard? {
            if (g.decide.isCompleted) return null
            val now = g.call?.state?.value; val rev = now?.revision ?: g.card?.state?.value?.revision ?: 0
            fun mute(words: String) = AskedCard(id, rev, words, "", ToolNames.plain(g.step.name), voice = false)
            // Under the lock only that a question waits, and what a person types is never spoken.
            if (locked && app.caboose.data.AppLock.applies(ctx) && app.caboose.data.AppLock.shut(ctx)) return mute(SpokenCard.LOCKED)
            if (g.secret != null) return mute(SpokenCard.PASSWORD)
            g.card?.let { return SpokenCard.event(id, rev, it, moved?.takeIf { (at, _) -> at == rev }?.second.orEmpty()) }
            val card = SpokenCard.of(id, rev, g.step.name, now?.args ?: ToolArgsOf(g.step), now?.summary ?: g.summary)
            val before = was
            return if (before != null && now != null && now.revision > before.revision) SpokenCard.changed(card, g.step.name, before.args, now.args) else card
        }
        /** By [CardChange] as arguments of the card, so a tap and a voice change it in one place. */
        private suspend fun changeEvent(card: app.caboose.calendar.EventCard, words: String): AskedCard? {
            val s = prefs.value; val seen = card.state.value.revision; val data = CardChange.eventState(card.summary(), card.question(), card.state.value.events.map { it.event.title }, words)
            val made = CardChange.parse(word(s).rewrite(small(s), CardChange.EVENT, data.toString(), CardChange.WAIT_MS, "live.change", "interactive")) ?: return null
            // It may have been changed or answered by hand meanwhile.
            if (card.state.value.revision != seen) return null
            val change = app.caboose.calendar.EventChange.of(CardChange.dated(made, words)); told = card.state.value.revision + 1
            val got = card.change(change) as? app.caboose.calendar.EventChanged.Taken
            if (got == null || got.said.isEmpty()) { told = -1; return null }
            moved = card.state.value.revision to got.said; card.look()
            return asked()
        }
        override suspend fun change(words: String): AskedCard? {
            g.card?.let { return changeEvent(it, words) }
            val call = g.call ?: return null; val def = call.def ?: return null; val now = call.state.value; val s = prefs.value
            val made = CardChange.read(word(s).rewrite(small(s), CardChange.SYSTEM, CardChange.state(def, now.given, words).toString(), CardChange.WAIT_MS, "live.change", "interactive"), def, now.given)?.let { CardChange.dated(it, words, now.given) } ?: return null
            was = now
            return if (call.change(made) == null) asked() else null
        }
        override fun allow(version: Int): Boolean {
            if (g.call != null && g.call.take(version) == null || g.card != null && g.card.add(version) == null) return false
            return g.decide.complete(true)
        }
        override fun deny() { g.card?.close(); g.decide.complete(false) }
    }

    /** A tool asks: its card stands in Live, and its question is spoken. */
    suspend fun ask(ev: AgentEvent.Gate) {
        val g = GateReq(ev.step, ev.summary, ev.decide, ev.tool, ev.yes, ev.card, ev.saves, ev.own, ev.work, ev.secret, ev.call); val id = ev.step.id
        put(id) { LiveCard(ev.step, g, facts = ev.summary) }
        val voice = Voice(g, Away.underLock(ctx, chat()))
        asks.ask(voice)
        // A change by hand is said too. One by voice is told by the voice itself.
        val hand = g.card?.let { p -> scope.launch { p.state.map { it.revision to it.closed }.distinctUntilChanged().drop(1).collect { (rev, closed) -> if (!closed && rev != voice.told) asks.changed(id) } } }
        ev.decide.invokeOnCompletion {
            hand?.cancel(); asks.done(id)
            put(id) { c -> c?.copy(gate = null, facts = ev.card?.summary() ?: ev.call?.state?.value?.summary ?: c.facts) }
        }
    }
    /** A tap on the card. */
    fun resolve(id: String, allow: Boolean, always: Boolean) {
        val g = _list.value.firstOrNull { it.id == id }?.gate ?: return
        if (allow && (g.card?.let { it.add() == null } == true || g.secret?.ready == false)) return
        if (!allow) g.card?.close()
        if (allow && always) rememberApproval(prefs, g)
        g.decide.complete(allow)
    }
    /** The lock opened or shut, so another part of the card may be said. */
    fun unlocked() { _list.value.filter { it.asks }.forEach { asks.changed(it.id) } }

    fun stepped(steps: List<ToolStep>) {
        // Some servers give every round the same ids: a call that begins is a new one, and an undo before it says nothing of it.
        steps.filter { it.status == "running" || it.status == "waiting" }.forEach { s -> anew -= s.id; _list.update { l -> l.filterNot { it.id == s.id && it.back.isNotEmpty() } } }
        steps.filter { LiveCard.shows(it) || _list.value.any { c -> c.id == it.id } }.forEach { s ->
            if (_list.value.none { it.id == s.id }) scope.launch {
                // Nothing asked about it, so the card gets the words that a question would have had.
                val words = runCatching { Agent(ctx, db()).summary(s) }.getOrNull().orEmpty()
                put(s.id) { c -> c?.copy(facts = c.facts.ifBlank { words }) }
            }
            put(s.id) { c -> if (c == null) LiveCard(s) else if (c.step == s) null else c.copy(step = s, at = if (c.step.status == s.status) c.at else LocalTime.now()) }
        }
    }
    /** The row of events that the running call wrote. */
    fun wrote(m: Message, steps: List<ToolStep>) { steps.lastOrNull { it.name.startsWith("calendar.") }?.let { s -> put(s.id) { (it ?: LiveCard(s)).copy(events = m, facts = m.content) } } }

    /** The events of this talk, changed and taken back on their card as in the chat. */
    val events = EventDesk(ctx, scope, db, {}) { u, m ->
        val dao = db().dao()
        fun of(row: Message) = _list.value.firstOrNull { it.events?.id == row.id }?.id
        if (u.out && u.call != null) of(m)?.let { id -> put(id) { it?.copy(back = if (u.gone > 0) LiveCard.OUT else u.step.removeSuffix(".")) } }
        if (u.call != null) { anew[u.call] = u.step; answerAnew(db(), m, u.call, u.told); stepAnew(dao, m, u.call, u.step) }
        for (o in u.others) {
            answerAnew(db(), o.card, o.call, o.told); if (o.step.isNotEmpty()) { anew[o.call] = o.step; stepAnew(dao, o.card, o.call, o.step) }
            of(o.card)?.let { id -> put(id) { x -> if (o.row == null) x?.copy(back = o.step.removeSuffix(".")) else x?.copy(events = o.row, facts = o.row.content) } }
        }
    }
    fun rows(chat: String) = db().dao().messages(chat)

    /** Takes back what the card [id] did. Returns what is said about it, null when there was nothing to take back. */
    suspend fun undo(id: String): String? = if (!undoing.add(id)) null else try { takeBack(id) } finally { undoing -= id }
    private suspend fun takeBack(id: String): String? {
        val c = _list.value.firstOrNull { it.id == id }?.takeIf { it.undoes() } ?: return null; val db = db()
        var said: String; val out: Boolean; var head = LiveCard.OUT
        when {
            c.events != null -> {
                val g = EventResults.of(db.dao().messagesOnce(c.events.conversationId)).firstOrNull { g -> g.rows.any { it.id == c.events.id } } ?: return null
                val tapped = g.tapped; val b = events.back(g) ?: return null
                // The card stays, one step back.
                if (tapped) return if (b.outs.single().out && CalendarAdd.LEFT !in b.said) CalendarAdd.STEP_BACK else b.said
                val gone = b.outs.sumOf { it.gone }; return if (b.outs.size == 1 && gone == 1) BACK else if (b.outs.all { it.gone > 0 }) ALL_BACK else b.said
            }
            c.step.undo.isNotEmpty() -> { out = SelfHelp.readUndo(c.step.undo)?.let { SelfHelpApp.undo(ctx, it) } != null; said = if (out) BACK else FactCards.SINCE }
            else -> { val now = ReminderTaps.undo(ctx, c.step.card!!, System.currentTimeMillis()); out = now != null; said = if (now == null) FactCards.SINCE else if (now.state == FactCard.OUT) BACK else CalendarAdd.STEP_BACK
                // One that was changed is still set, as it was before.
                if (now != null) { if (now.state != FactCard.OUT) head = CalendarAdd.STEP_BACK.removeSuffix("."); put(id) { it?.copy(step = it.step.copy(card = now)) } } }
        }
        if (out) put(id) { it?.copy(back = head) }
        return said
    }
    /** What a spoken "undo that" is about: the last thing done in this talk. */
    private fun last() = _list.value.lastOrNull { !it.asks && it.step.status == "done" && it.back.isEmpty() }?.takeIf { it.undoes() }
    /** When [words] take back the last thing, it is taken back and the answer is returned. */
    suspend fun undoes(words: String): String? {
        val c = last() ?: return null; val s = prefs.value
        val asked = SpokenUndo.ask(ToolNames.plain(c.step.name), words, { q, st, ms -> Decide.of(s).scores(q, st, ms, "interactive") }) { q, data, ms -> word(s).word(small(s), q, data, ms, "live.undo", "interactive") }
        return if (asked) undo(c.id) else null
    }

    /** Live ends. What still asks gets a no, and the chat says that nothing was done. */
    fun end(chat: String?, db: AppDb) {
        val open = _list.value.filter { it.asks }
        open.forEach { it.gate?.decide?.complete(false) }
        if (chat != null && open.isNotEmpty()) CoroutineScope(Dispatchers.IO).launch { open.forEach { c ->
            val step = c.step.copy(status = "denied", decision = "skipped", result = ENDED)
            db.dao().insert(Message(conversationId = chat, role = "assistant", content = ENDED + "\n" + c.facts.lineSequence().first(), createdAt = System.currentTimeMillis(), toolJson = SavedSteps.encode(listOf(step))))
        } }
        clear()
    }

    companion object {
        const val BACK = "It is out again."
        const val ALL_BACK = "They are out again."
        const val ENDED = "Live ended before you answered, so this was not done."
        private fun ToolArgsOf(s: ToolStep) = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(s.args) as? kotlinx.serialization.json.JsonObject }.getOrNull() ?: kotlinx.serialization.json.JsonObject(emptyMap())
    }
}

internal const val CARD_TAP_GUARD_MS = 300L
/** Under this height at large text, stacked 2x buttons leave no room for the card's words. */
internal const val TIGHT_CARD_DP = 260f
private const val LOW_CARD_DP = 200f

/** Under this portrait window height, GateCard stays in its compact low layout even after font scaling. */
private const val LOW_WINDOW_DP = 560

/** True when the tap may go through: [CARD_TAP_GUARD_MS] guards Allow taps so a tap meant for Undo cannot allow a new card. */
internal fun allowCardTap(allow: Boolean, shownAtMs: Long, nowMs: Long): Boolean =
    !allow || nowMs - shownAtMs >= CARD_TAP_GUARD_MS

/** Scales a tight Live ask card down in a portrait window under [LOW_WINDOW_DP] so GateCard stays compact and keeps room for its words. */
internal fun cardFontScale(fontScale: Float, maxHeightDp: Float, windowHeightDp: Int, short: Boolean): Float = when {
    short || windowHeightDp >= LOW_WINDOW_DP -> fontScale
    !Adaptive.bigFont(fontScale) || maxHeightDp >= TIGHT_CARD_DP -> fontScale
    maxHeightDp < LOW_CARD_DP -> 1f
    else -> Adaptive.navFontScale(fontScale)
}

/** The card that stands on the buttons of Live until it is answered. The question is spoken by Live, so a screen reader does not say it a second time by itself. */
@Composable
internal fun LiveAsks(id: String, g: GateReq, answer: (id: String, allow: Boolean, always: Boolean) -> Unit) {
    val shownAt = remember(id) { System.nanoTime() / 1_000_000L }
    val guarded: (String, Boolean, Boolean) -> Unit = { cardId, allow, always ->
        if (allowCardTap(allow, shownAt, System.nanoTime() / 1_000_000L)) answer(cardId, allow, always)
    }
    if (g.secret != null && bigText()) SecretCard(g, g.secret, { guarded(id, true, false) }, { guarded(id, false, false) })
    else BoxWithConstraints(Modifier.fillMaxWidth()) {
        val own = LocalDensity.current; val window = LocalConfiguration.current; val win = rememberWin()
        val scale = if (constraints.hasBoundedHeight) cardFontScale(own.fontScale, maxHeight.value, win.heightDp, win.short) else own.fontScale
        if (scale == own.fontScale) {
            GateCard(g, { guarded(id, true, false) }, { guarded(id, false, false) }, { guarded(id, true, true) }, stealFocus = false, fits = true)
        } else {
            CompositionLocalProvider(
                LocalDensity provides Density(own.density, scale),
                LocalConfiguration provides remember(window, scale) { android.content.res.Configuration(window).apply { fontScale = scale } },
            ) {
                GateCard(g, { guarded(id, true, false) }, { guarded(id, false, false) }, { guarded(id, true, true) }, stealFocus = false, fits = true)
            }
        }
    }
}

/** About the height of the field and both buttons at their own size, for each step of the text size. */
private const val FOOT_DP = 112f

/**
 * Asks for a password in large text. Whatever room the keyboard leaves, the name of the website, the field and both answers are in sight: the
 * lines under the title go first, then some of the size of the field and the buttons, then the words around the name. Where a long name still has no
 * room, the buttons stand side by side, and then it scrolls. It opens at its end, which says whose website it is. On its side a phone with the keyboard
 * has room for one line of the name, and for the field with both answers beside it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SecretCard(g: GateReq, secret: app.caboose.computer.TypedSecret, onAllow: () -> Unit, onDeny: () -> Unit) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val own = LocalDensity.current; val window = LocalConfiguration.current; val measure = rememberTextMeasurer(); val inner = constraints.maxWidth - with(own) { 28.dp.roundToPx() }
    val title = g.summary.substringBefore('\n'); val site = title.split(' ').lastOrNull { '.' in it } ?: title; val lines = g.summary.lines().drop(1).filter { it.isNotBlank() }
    fun high(text: String, st: TextStyle) = measure.measure(text, st, constraints = Constraints(maxWidth = inner), density = own).size.height
    // Android makes small letters grow more than large ones, so a part of a size is taken in pixels.
    fun TextStyle.by(scale: Float) = if (scale == 1f) this else with(own) { copy(fontSize = (fontSize.toPx() * scale).toSp(), lineHeight = (lineHeight.toPx() * scale).toSp()) }
    fun fit(text: String, by: Float): Pair<String, TextStyle> { val st = T.bold.by(by); return ComputerWebsites.fitted(text, inner.toFloat()) { measure.measure(it, st, softWrap = false, density = own).size.width.toFloat() }.let { it.text to st.by(it.scale) } }
    fun bar(text: String, by: Float) = fit(text, by).let { (shown, st) -> high(shown, st) } + with(own) { 12.dp.roundToPx() }
    val rest = with(own) { lines.sumOf { high(it, T.small) + 4.dp.roundToPx() } + 8.dp.roundToPx() }; val some = with(own) { LINES_DP.dp.roundToPx() }
    val all = if (constraints.hasBoundedHeight) constraints.maxHeight else Int.MAX_VALUE; val whole = bar(title, 1f)
    val tight = all < whole + with(own) { (FOOT_DP * fontScale).dp.roundToPx() } + if (WindowInsets.isImeVisible) 0 else minOf(rest, some)
    val scale = if (tight) Adaptive.navFontScale(own.fontScale) else own.fontScale
    val typed by secret.text.collectAsState(); var foot by remember { mutableIntStateOf(0) }
    // How high the foot is with one button over the other.
    var stacked by remember(own, inner, tight) { mutableIntStateOf(0) }
    val low = tight && all < with(own) { LOW_DP.dp.roundToPx() }
    val aside = tight && stacked > 0 && bar(site, SMALLER.last()) > all - stacked
    val left = all - foot - whole
    val (head, by) = if (left >= 0) title to 1f else site to (SMALLER.firstOrNull { bar(site, it) <= all - foot } ?: SMALLER.last())
    // The end of a name says whose website it is, so that stays in sight.
    val cut = foot > 0 && bar(head, by) > all - foot; val roll = rememberScrollState()
    LaunchedEffect(cut, low, roll.maxValue) { if (cut || low) roll.scrollTo(roll.maxValue) }
    Column(Modifier.fillMaxWidth().clip(CardShape).border(2.dp, C.amber, CardShape).semantics { contentDescription = "Permission request. ${g.summary}" }) {
        if (low) Row(Modifier.fillMaxWidth().background(C.amberBg).padding(horizontal = 14.dp, vertical = 2.dp)) {
            fun line(by: Float) = T.bold.by(by).copy(lineHeight = TextUnit.Unspecified)
            val st = line(SMALLER.firstOrNull { measure.measure(site, line(it), softWrap = false, density = own).size.height + with(own) { 4.dp.roundToPx() } <= all - foot } ?: SMALLER.last())
            if (roll.value > 0) Text("\u2026", style = st, color = C.text, modifier = Modifier.clearAndSetSemantics {})
            Box(Modifier.horizontalScroll(roll)) { Text(site, style = st, color = C.text, softWrap = false, maxLines = 1, modifier = Modifier.clearAndSetSemantics { text = AnnotatedString(title) }) }
        }
        else Column(Modifier.weight(1f, fill = false).clipToBounds().then(if (cut) Modifier.fades(roll).verticalScroll(roll) else Modifier)) {
            // As high as its words, so that a test sees when the card cuts them.
            Box(Modifier.fillMaxWidth().background(C.amberBg).wrapContentHeight(Alignment.Top, unbounded = true).padding(horizontal = 14.dp, vertical = 6.dp)) {
                val (shown, st) = fit(head, by); var lay by remember { mutableStateOf<TextLayoutResult?>(null) }
                Text(shown, style = st, color = C.text, onTextLayout = { lay = it }, modifier = Modifier.fillMaxWidth().clearAndSetSemantics { text = AnnotatedString(title); getTextLayoutResult { l -> lay?.let(l::add) ?: false } })
            }
            val words: @Composable ColumnScope.() -> Unit = { lines.forEach { Text(it, style = T.small, color = C.text, modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 4.dp)) } }
            if (left >= rest) Column(content = words) else if (left >= some) ScrollsWithSign(Modifier.weight(1f, fill = false), words)
        }
        Box(Modifier.onSizeChanged { foot = it.height; if (!aside && !low) stacked = it.height }.padding(top = if (low) 3.dp else if (tight) 8.dp else 12.dp)) {
            val size = if (aside || low) 1f else scale
            CompositionLocalProvider(LocalDensity provides Density(own.density, if (low) 1f else scale)) { FieldAndButtons(low, { SecretEntry(secret) }) {
                CompositionLocalProvider(LocalDensity provides Density(own.density, size), LocalConfiguration provides remember(window, size) { android.content.res.Configuration(window).apply { fontScale = size } }) {
                    @Composable fun no() = OutlineButton("Not now", if (low) Modifier.height(48.dp) else Modifier.heightIn(min = 52.dp), onClick = onDeny)
                    @Composable fun yes() = PrimaryButton(g.yes, if (low) Modifier.height(48.dp) else Modifier, enabled = typed.isNotEmpty(), onClick = onAllow)
                    if (low) Row(Modifier.padding(end = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { no(); yes() }
                    else if (!aside) ApprovalButtons(always = null, yes = g.yes, ready = typed.isNotEmpty(), onNo = onDeny, onAlways = {}, onYes = onAllow)
                    else ButtonPair(Modifier.padding(start = 8.dp, end = 8.dp, bottom = 10.dp), even = false) { no(); yes() }
                }
            } }
        }
    }
}
/** The [field] over the [buttons], or beside them when the window is [low]. It stays the same field, so that the keyboard does not go when it opens. */
@Composable
private fun FieldAndButtons(low: Boolean, field: @Composable () -> Unit, buttons: @Composable () -> Unit) = Layout({ Box { field() }; Box { buttons() } }) { (f, b), c ->
    val open = c.copy(minWidth = 0, minHeight = 0, maxHeight = Constraints.Infinity)
    if (!low) { val x = f.measure(open); val y = b.measure(open); layout(c.maxWidth, x.height + y.height) { x.place(0, 0); y.place(0, x.height) } }
    else {
        // The field has 12 dp under it for the buttons. Beside them it is as high as they are, and a long password scrolls in it.
        val y = b.measure(open); val under = 12.dp.roundToPx(); val x = f.measure(Constraints.fixed(max(0, c.maxWidth - y.width), y.height + under))
        layout(c.maxWidth, y.height + 4.dp.roundToPx()) { x.place(0, 0); y.place(x.width, 0) }
    }
}
/** With less height than this the field, the buttons under it and one line of the name have no room. */
private const val LOW_DP = 150
private val SMALLER = listOf(1f, 0.85f, 0.7f, 0.6f)
/** Less room than an arrow and a line or two shows nothing of the lines that is worth reading. */
private const val LINES_DP = 84

/** The other cards of a talk, oldest first: the newest is open, and what was done before it is one line that a tap opens. */
@Composable
internal fun LiveCardList(cards: List<LiveCard>, modifier: Modifier = Modifier, by: LiveCards, openNewest: Boolean = true, onUndo: (String) -> Unit, answer: (id: String, allow: Boolean, always: Boolean) -> Unit) = Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    var opened by remember { mutableStateOf("") }
    val chat = cards.firstNotNullOfOrNull { it.events }?.conversationId
    val rows by remember(chat) { chat?.let(by::rows) ?: kotlinx.coroutines.flow.flowOf(emptyList()) }.collectAsState(emptyList())
    val results = remember(rows) { EventResults.of(rows) }; val written = remember(rows) { EventResults.last(rows) }
    cards.forEachIndexed { i, c -> key(c.id) {
        val g = c.gate; val result = c.events?.takeIf { c.back.isEmpty() }?.let { e -> results.firstOrNull { r -> r.events.isNotEmpty() && r.rows.any { it.id == e.id } } }
        // A change of the event that was just made is on the card of that event, which stands where the last word about it was.
        if (result != null) { if (cards.drop(i + 1).none { x -> x.back.isEmpty() && x.events?.let { e -> result.rows.any { it.id == e.id } } == true })
            EventResultCard(result, EventCardDoes(by.events, auto = c.step.decision == "auto", undoes = true, written = written, onUndo = { onUndo(c.id) })) }
        else if (g != null) LiveAsks(c.id, g, answer)
        else DoneCard(c, open = opened == c.id || (openNewest && i == cards.lastIndex), { opened = if (opened == c.id) "" else c.id }, { onUndo(c.id) })
    } }
}

@Composable
private fun DoneCard(c: LiveCard, open: Boolean, onOpen: () -> Unit, onUndo: () -> Unit) {
    val done = c.step.status == "done" && c.back.isEmpty()
    val lines = c.lines
    Column(Modifier.fillMaxWidth().clip(CardShape).border(2.dp, if (done) C.green else C.edge, CardShape).padding(horizontal = 14.dp, vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = lines.isNotEmpty(), role = Role.Button, onClickLabel = if (open) "Show less" else "Show the card", onClick = onOpen), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Lamp(if (done) C.green else if (c.step.status == "failed") C.accent else C.text3)
            Column(Modifier.weight(1f)) {
                Text(c.head, style = T.bold, color = C.text)
                if (!open) lines.firstOrNull()?.let { Text(it, style = T.small, color = C.text2, maxLines = upTo(1), overflow = TextOverflow.Ellipsis) }
            }
        }
        if (open) lines.take(6).forEach { Text(it, style = T.small, color = C.text, modifier = Modifier.padding(bottom = 4.dp)) }
        if (open && c.undoes()) Box(Modifier.offset(x = (-10).dp)) { TextAction("Undo", C.accentText, "Undo, take back this change", onUndo) }
    }
}
