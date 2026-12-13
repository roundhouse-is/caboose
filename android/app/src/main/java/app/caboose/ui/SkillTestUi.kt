package app.caboose.ui

import app.caboose.net.told
import android.app.Application
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.caboose.agent.*
import app.caboose.data.*
import app.caboose.skills.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/**
 * A test run of one skill in a scratch chat. The chat lives in an in-memory database and a cache folder, both dropped on [close].
 * Unlike a temporary chat it carries the user's connections and memory tools, because a test with fewer tools would prove nothing.
 */
class SkillTestVm(app: Application) : AndroidViewModel(app) {
    data class Turn(val ask: String, val text: String, val steps: List<ToolStep>, val error: String = "")

    private val ctx = app
    private val prefs = Prefs.get(app)
    private val repo = SkillRuntime.repo(app)

    private class Run(val chat: String, val session: TempChat.Session, val agent: Agent, val useId: Long?)
    /** The run of one visit to the screen. It is filled late, so [close] can still find a run that was being prepared when the user left. */
    private class Slot { @Volatile var run: Run? = null }
    private var slot = Slot()
    private var job: Job? = null
    private var stopped = false

    val turns = MutableStateFlow<List<Turn>>(emptyList())
    val live = MutableStateFlow<LiveTurn?>(null)
    val tokens = MutableStateFlow(0)
    /** The small model by default: a skill that works there works on the larger ones. Fixed once the run has started. */
    val model = MutableStateFlow(Catalog.small(prefs.value.chatModel))

    fun models(): List<String> = (listOf(model.value) + Catalog.models.filter { Router.mayTool(it) }.sortedBy { !it.alias }.map { it.id }).distinct()

    private suspend fun begin(t: SkillScreen.Test): Run {
        val s = prefs.value
        val b = Budget.forCtx(ContextWindow.of(ctx, s.url, model.value, Catalog.find(model.value)))
        val session = TempChat.start(ctx)
        val agent = Agent(ctx, session.db, temporary = false, tempDir = session.files.dir)
        AppDb.get(ctx).dao().serversOnce().forEach { session.db.dao().insert(it) }
        val env = agent.registry().env(tools = agent.registry().all()) { }
        val p = SkillTest.prompt(t.content, t.v, SkillTest.source(t.source), SkillRuntime.engine(env).needs(t.content), b, s.instructions,
            LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.ENGLISH)))
        val chat = "test-" + UUID.randomUUID()
        val now = System.currentTimeMillis()
        session.db.dao().upsert(Conversation(chat, "Test", now, now, sys = p.sys, model = model.value))
        val sb = SkillBudget.forCtx(b.ctx)
        SkillTest.openSession(chat, t.content.name, t.v, p.tokens, sb)
        tokens.value = p.tokens
        val useId = t.id?.let { repo.logUse(it, t.v, chat, "TEST", sb.tier, p.tokens, now) }
        return Run(chat, session, agent, useId)
    }

    fun send(t: SkillScreen.Test, text: String) {
        val ask = text.trim()
        if (ask.isEmpty() || job?.isActive == true) return
        stopped = false
        val here = slot
        live.value = LiveTurn(working = "Thinking")
        job = viewModelScope.launch(Dispatchers.Default) {
            val out = StringBuilder()
            var steps: List<ToolStep> = emptyList()
            var error = ""
            var r: Run? = null
            try {
                r = here.run ?: withContext(NonCancellable) { begin(t).also { here.run = it } }
                val dao = r.session.db.dao()
                dao.insert(Message(conversationId = r.chat, role = "user", content = ask, createdAt = System.currentTimeMillis()))
                r.agent.run(r.chat, dao.messagesOnce(r.chat), null, useTools = true, model = model.value) { ev ->
                    when (ev) {
                        is AgentEvent.Text -> { out.append(ev.delta); live.update { (it ?: LiveTurn()).copy(text = out.toString(), working = "") } }
                        is AgentEvent.Unsay -> { ev.from(out); live.update { it?.copy(text = out.toString()) } }
                        is AgentEvent.Steps -> { steps = ev.steps; live.update { (it ?: LiveTurn()).stepped(ev.steps) } }
                        is AgentEvent.Gate -> live.update { (it ?: LiveTurn()).copy(gate = GateReq(ev.step, ev.summary, ev.decide, ev.tool)) }
                        else -> Unit
                    }
                }
            } catch (e: CancellationException) { stopped = true; throw e
            } catch (e: Exception) { error = e.told("Something went wrong. Try again.")
            } finally {
                withContext(NonCancellable) {
                    val answer = out.toString().trim()
                    turns.update { it + Turn(ask, answer, steps, error) }
                    live.value = null
                    r?.let { x ->
                        if (answer.isNotEmpty()) runCatching { x.session.db.dao().insert(Message(conversationId = x.chat, role = "assistant", content = answer, createdAt = System.currentTimeMillis())) }
                        log(x) { it }
                    }
                }
            }
        }
    }

    private suspend fun log(r: Run, more: (SkillUseRow) -> SkillUseRow) {
        val all = turns.value.flatMap { it.steps }
        r.useId?.let { id -> runCatching { repo.updateUse(id) { more(it.copy(steps = all.size, outcome = SkillTest.outcome(all.map { s -> s.status }, stopped, turns.value.any { t -> t.error.isNotEmpty() }))) } } }
    }

    fun stop() { job?.cancel() }

    fun resolve(allow: Boolean, always: Boolean = false) {
        val g = live.value?.gate
        if (g != null && allow && always) rememberApproval(prefs, g)
        g?.decide?.complete(allow); live.update { it?.copy(gate = null) }
    }

    /** The verdict goes into the log as a vote, where the next improvement request reads it. */
    fun verdict(works: Boolean, then: () -> Unit) {
        val r = slot.run
        viewModelScope.launch { if (r != null) log(r) { it.copy(thumb = if (works) 1 else -1) }; then() }
    }

    fun close() {
        val old = slot; val j = job
        j?.cancel(); slot = Slot(); job = null
        // The stopping turn writes its last lines before the scratch database closes.
        ContextEngine.scope.launch { j?.join(); old.run?.let { SkillSessions.forget(it.chat); it.session.discard() } }
        viewModelScope.launch { j?.join(); if (job == null) { turns.value = emptyList(); live.value = null; tokens.value = 0 } }
    }

    override fun onCleared() { close(); super.onCleared() }
}

@Composable
fun ColumnScope.SkillTestScreen(vm: SkillTestVm, t: SkillScreen.Test, go: (SkillScreen) -> Unit) {
    val turns by vm.turns.collectAsStateWithLifecycle()
    val live by vm.live.collectAsStateWithLifecycle()
    val model by vm.model.collectAsStateWithLifecycle()
    var ask by rememberSaveable { mutableStateOf("") }
    var pick by remember { mutableStateOf(false) }
    val started = turns.isNotEmpty() || live != null
    // Under each other these two take the room that the answer needs, so with large text they stand after it.
    val big = rememberWin().bigFont
    val verdict: @Composable () -> Unit = {
        if (turns.isNotEmpty() && live == null) ButtonPair(gap = 10.dp) {
            OutlineButton("Needs work") { vm.verdict(false) { go(if (t.id != null) SkillScreen.Detail(t.id, improve = true) else t.back) } }
            OutlineButton("Works") { vm.verdict(true) { go(t.back) } }
        }
    }
    ScreenBar("Test run", leading = { IconBtn(Ic.Close, "Close") { go(t.back) } })
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(t.content.name + if (t.id != null) " v${t.v}" else "", style = T.monoB, color = C.text)
        Text("Try the skill with a real request. What it does is real, and it asks first as usual. This chat is not kept.", style = T.small, color = C.text2)
        Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = !started) { pick = true }, contentAlignment = Alignment.CenterStart) {
            val tone = if (started) C.text3 else C.accentText
            if (big) Column { Text("Model", style = T.body, color = C.text); Text(model, style = T.monoB, color = tone) }
            else Row(verticalAlignment = Alignment.CenterVertically) { Text("Model", style = T.body, color = C.text, modifier = Modifier.weight(1f)); Text(model, style = T.monoB, color = tone) }
            DropdownMenu(pick, { pick = false }, containerColor = C.surface) {
                vm.models().forEach { m -> DropdownMenuItem(text = { Text(m, style = T.mono, color = C.text) }, onClick = { pick = false; vm.model.value = m }) }
            }
        }
        turns.forEach { x ->
            Text(x.ask, style = T.bold, color = C.text)
            StepsView(x.steps)
            x.steps.filter { it.decision.isNotBlank() }.forEach { Receipt(it) }
            if (x.text.isNotBlank()) Markdown(x.text)
            if (x.error.isNotBlank()) Text(x.error, style = T.small, color = C.accentText)
        }
        live?.let { l ->
            StepsView(l.steps, startOpen = true, live = true)
            if (l.text.isNotBlank()) Markdown(l.text)
            if (l.working.isNotBlank() && l.text.isBlank() && l.steps.isEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Lamp(C.amber, pulse = true); Text(l.working, style = T.small, color = C.text3) }
            l.gate?.let { g -> GateCard(g, { vm.resolve(true) }, { vm.resolve(false) }, { vm.resolve(true, always = true) }) }
        }
        if (turns.isNotEmpty() && live == null) turns.sumOf { it.steps.size }.let { n -> Text(if (n == 0) "It used no tools." else "It used tools ${if (n == 1) "once" else "$n times"}.", style = T.small, color = C.text2) }
        if (big) verdict()
    }
    Column(Modifier.fillMaxWidth().padding(16.dp).imePadding(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!big) verdict()
        Field(ask, "A request this skill should handle", singleLine = false) { ask = it }
        if (live != null) OutlineButton("Stop", Modifier.fillMaxWidth()) { vm.stop() }
        else PrimaryButton(if (turns.isEmpty()) "Run" else "Run again", Modifier.fillMaxWidth(), enabled = ask.isNotBlank()) { vm.send(t, ask); ask = "" }
    }
}
