package app.caboose.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.data.keyWords
import app.caboose.net.ServerKey
import app.caboose.agent.Catalog
import app.caboose.agent.ListState
import app.caboose.agent.Jobs
import app.caboose.agent.RealtimeProbe
import app.caboose.agent.SavedList
import app.caboose.computer.ComputerAsServer
import app.caboose.data.Address
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Settings
import app.caboose.net.ChatGptAccounts
import app.caboose.net.ChatGptFault
import app.caboose.net.ChatGptSignIn
import app.caboose.net.Checked
import app.caboose.net.Decide
import app.caboose.net.HomeProgram
import app.caboose.net.Http
import app.caboose.net.ImageEdits
import app.caboose.net.OpenRouter
import app.caboose.net.Rh
import app.caboose.net.Service
import app.caboose.net.ServicePages
import app.caboose.speech.EarCan
import app.caboose.speech.PhoneEar
import app.caboose.speech.PhoneVoice
import app.caboose.speech.SystemEar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/** The page of one server. The id [ADD_SERVER] is the form for a new one, with the job it is for after it, and [JOB_PAGE] with a job is the page of that job. */
const val SERVER_ROUTE = "server/{id}"
const val ADD_SERVER = "new-"
const val JOB_PAGE = "job-"

@Composable
internal fun lampColor(t: LampTone) = when (t) { LampTone.Green -> C.green; LampTone.Amber -> C.amber; LampTone.Red -> C.accent; LampTone.Grey -> C.text3 }

/**
 * What is typed about a server and what the check found. It is kept in memory with the view model, so turning the phone loses nothing,
 * and never in the saved state of a screen, since it may hold a key.
 */
class ServerForm(was: ModelServer?) {
    var url by mutableStateOf(was?.url.orEmpty())
    var key by mutableStateOf("")
    var name by mutableStateOf(was?.name.orEmpty())
    var busy by mutableStateOf(false)
    /** What the check found at [at], until the address or key is edited again. */
    var found by mutableStateOf<Checked?>(null)
    var at by mutableStateOf("")
    /** The program behind it, when it is on somebody's own computer. A list says this too, but not an empty one. */
    var program by mutableStateOf<HomeProgram?>(null)
    var guessed by mutableStateOf(false)
    /** The id of the server that has this address already. */
    var twin by mutableStateOf("")
    var saved by mutableStateOf(false)
    /** Live voice is being looked for. */
    var hearing by mutableStateOf(false)
    /** Why nothing was asked or saved, until something is edited again. */
    var fault by mutableStateOf<ServerLogic.Card?>(null)
    /** The model for chats, when the server does not list the one in use. */
    var chat by mutableStateOf("")
    var test by mutableStateOf<String?>(null)
    var probeCard by mutableStateOf<ServerLogic.Card?>(null)
    var probeRefused by mutableStateOf(false)
    var probeNone by mutableStateOf(false)
    /** What a test of a typed name is doing or said, by job. */
    val trying = mutableStateMapOf<ModelJob, String>()
    val picks = mutableStateMapOf<ModelJob, String>()
    val paths = mutableStateMapOf<ModelJob, String>()

    /** Where the server has its endpoints, when the check found that they differ from the usual ones. */
    val foundPaths: Map<String, String> get() = (found as? Checked.Listed)?.paths.orEmpty()
    val list: SavedList? get() = when (val f = found) { is Checked.Listed -> f.list; Checked.NoList -> SavedList(state = ListState.None); Checked.Empty -> SavedList(); else -> null }
    fun edited() { found = null; fault = null; program = null; twin = ""; saved = false; chat = ""; test = null; probeCard = null; probeRefused = false; probeNone = false; trying.clear(); picks.clear(); paths.clear() }

    /** Looks at the typed address. Nothing is saved. */
    suspend fun check(s: Settings, id: String?, savedKey: String = "") {
        edited()
        val c = Address.clean(url)
        if (c == null) { found = Checked.BadAddress; return }
        s.servers.firstOrNull { it.id != id && it.isAt(c.url) }?.let { twin = it.id; return }
        busy = true
        try {
            val r = Rh(ModelServer("", c.url, key = ServerKey.clean(key).ifEmpty { savedKey })).look()
            at = c.url; guessed = c.guessed; found = r
            if (list != null) url = c.url
        } finally { busy = false }
    }

    /** Looks for live voice, which no list states for a server at home, and offers it with the other jobs: ticked where nobody does it yet. */
    suspend fun live(s: Settings, lists: Map<String, SavedList>, only: ModelJob? = null) {
        val was = found as? Checked.Listed ?: return
        if (only != null && only != ModelJob.Live) return
        hearing = true
        try {
            var mine = was
            fun apply(mark: SavedList.() -> SavedList) {
                if (found === mine) {
                    mine = mine.copy(list = mine.list.mark())
                    found = mine
                }
            }
            RealtimeProbe.run(ModelServer("", at, key = ServerKey.clean(key), paths = was.paths), was.list,
                onVoices = { voices, _ -> apply { markingVoices(voices) } }) { talks, _ -> apply { marking(talks) } }
        } finally { hearing = false }
        val l = list ?: return
        if (only == ModelJob.Live || Jobs.use(s, ModelJob.Live, lists) == null) l.forJob(ModelJob.Live).firstOrNull()?.let { picks[ModelJob.Live] = it.id }
    }
}

/** A name and the jobs for a new server: the job [only] that it was looked for, or what nobody does yet. Names alone say nothing about jobs, so there nothing is ticked. */
fun ServerForm.offer(s: Settings, lists: Map<String, SavedList>, only: ModelJob? = null) {
    val l = list ?: return
    if (name.isBlank()) name = ServerLogic.nameFor(at, s, l.program)
    if (l.state == ListState.Full) ModelJob.entries.filter { if (only != null) it == only else Jobs.use(s, it, lists) == null }.forEach { j -> Jobs.usual(j, l)?.let { picks[j] = it } }
}

/** The forms that are open, by server id. */
class ServerForms {
    private val open = HashMap<String, ServerForm>()
    fun of(id: String, was: ModelServer?) = open.getOrPut(id) { ServerForm(was) }
    fun close(id: String) { open.remove(id) }
}

/** The card for what the check found, including the probe of a names-only server. */
fun serverCard(
    f: ServerForm,
    phoneSpeaks: Boolean = PhoneVoice.ready,
    ear: EarCan = PhoneEar.can,
    system: Boolean = SystemEar.available,
): ServerLogic.Card? {
    f.fault?.let { return it }
    val c = f.found ?: return null
    f.probeCard?.let { return it }
    if (c is Checked.Listed && c.list.state == ListState.Names) {
        if (f.probeRefused) return ServerLogic.Card(LampTone.Red, "The server refused this key")
        if (f.probeNone) return ServerLogic.noAnswer(c.list.models.size, c.list.models.firstOrNull()?.id.orEmpty())
    }
    return ServerLogic.card(c, f.guessed, f.chat, phoneSpeaks, ear, system)
}

/** The card for what a check found, and Try again under it when no model of a names-only server answered. Nothing else competes with it. */
@Composable
internal fun ProbeOutcome(f: ServerForm, card: ServerLogic.Card, onTryAgain: () -> Unit) {
    CheckCard(card)
    if (f.list?.state == ListState.Names && !f.busy && (f.probeNone || f.probeRefused)) OutlineButton("Try again", Modifier.fillMaxWidth(), onClick = onTryAgain)
}

/** The result of a check, said politely when it arrives. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun CheckCard(c: ServerLogic.Card) {
    val col = lampColor(c.tone)
    val here = remember { BringIntoViewRequester() }
    // Once the keyboard has left, the answer must be in view.
    InViewOnceTheKeyboardLeaves(here, c)
    Panel(Modifier.bringIntoViewRequester(here).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, border = col) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.padding(top = 6.dp)) { Lamp(col, 10.dp) }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(c.title, style = T.bold, color = C.text)
                if (c.body.isNotBlank()) Text(c.body, style = T.small, color = C.text2)
                if (c.fine.isNotBlank()) Text(c.fine, style = T.mono.copy(fontSize = T.small.fontSize), color = C.text2)
            }
        }
    }
}

/** Address and key, the check button's result and what may follow from it. */
@Composable
private fun Login(f: ServerForm, keyHint: String, onHttp: () -> Unit, onOpen: (String) -> Unit, shut: String? = null) {
    Stencil("Address", C.text2)
    Field(f.url, "http://studio.example.net:8080", mono = true, label = "Address") { f.url = it; f.edited() }
    Stencil("Key", C.text2)
    Field(f.key, keyHint, secret = true, mono = true, label = "Key. $keyHint") { f.key = it; f.edited() }
    Text(shut ?: "Only if the server asks for one", style = T.small, color = if (shut != null) C.accentText else C.text2)
    if (f.twin.isNotEmpty()) {
        CheckCard(ServerLogic.Card(LampTone.Amber, "You already have this server"))
        TextAction("Open") { onOpen(f.twin) }
    }
    val voices by PhoneVoice.voices.collectAsStateWithLifecycle()
    val ear by PhoneEar.state.collectAsStateWithLifecycle()
    val system by SystemEar.availableFlow.collectAsStateWithLifecycle()
    serverCard(f, voices.isNotEmpty(), ear.can, system)?.let { CheckCard(it) }
    if (f.found == Checked.NoAnswer && f.guessed) OutlineButton("Use http instead", Modifier.fillMaxWidth(), onClick = onHttp)
}

/** Asked when the server does not list the chat model in use. Shared by setup and the page of the server with the Chat job. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun AskChatModel(f: ServerForm, key: String) {
    val scope = rememberCoroutineScope()
    val list = f.list ?: return
    Stencil("Chat model", C.text2)
    if (list.models.isNotEmpty()) {
        Text("Pick the model for your chats.", style = T.small, color = C.text2)
        val ids = list.forJob(ModelJob.Chat).map { it.id }
        LaunchedEffect(f.found) { if (f.chat.isEmpty()) ids.singleOrNull()?.let { f.chat = it } }
        var open by remember { mutableStateOf(false) }
        val here = remember { BringIntoViewRequester() }
        // After the check result, which comes into view first: with large text this question would stay below the screen.
        if (ids.size > 1 && f.chat.isEmpty()) InViewOnceTheKeyboardLeaves(here, f.found, later = 1)
        ValueRow("Chat model", f.chat.ifEmpty { "Choose" }, Modifier.bringIntoViewRequester(here)) { open = true }
        if (open) PickSheet("Chat model", listOf(PickGroup("", "", "", ids, list.state == ListState.Names, notes(list))), JobPick("", f.chat), typeFor = list.open(ModelJob.Chat), onClose = { open = false }) { f.chat = it.model }
    } else {
        Field(f.chat, "Name of the model", mono = true, label = "Name of the model") { f.chat = it; f.test = null }
        OutlineButton(if (f.busy) "Testing" else "Test with a short message", Modifier.fillMaxWidth(), enabled = !f.busy && f.chat.isNotBlank()) {
            scope.launch {
                f.busy = true
                val model = f.chat.trim()
                try { val why = Rh(ModelServer("", f.at, key = key)).test(model); if (f.chat.trim() == model) f.test = why.orEmpty() } finally { f.busy = false }
            }
        }
        f.test?.let { CheckCard(if (it.isEmpty()) ServerLogic.Card(LampTone.Green, "The model answered") else ServerLogic.Card(LampTone.Red, "The model did not answer", it)) }
    }
}

/** True when chats would work with what [f] found and holds. */
fun chatReady(f: ServerForm, s: Settings, id: String = s.main.id): Boolean {
    val list = f.list ?: return false
    if (list.state == ListState.Full && list.models.isEmpty()) return false
    if (!ServerLogic.asksChat(s.named(ModelJob.Chat), s.server(id)?.takeIf { it.url == f.at }, list)) return true
    return f.chat.isNotBlank() && (list.models.isNotEmpty() || f.test == "")
}

/**
 * Saves the address and key in [f], and the model for chats when one was asked for. Setup saves the main server. Null as [key] keeps the one the
 * server has, and so does an empty field while that one does not open. False when it could not be saved: then [ServerForm.fault] says why.
 */
fun AppVm.saveServer(f: ServerForm, key: String?, id: String = prefs.value.main.id.ifEmpty { ModelServer.FIRST }): Boolean {
    val list = f.list ?: return false
    val model = f.chat.trim()
    f.fault = null
    val keeps = key == null || key.isEmpty() && prefs.value.server(id)?.notNow == true
    if (keeps) prefs.reopen()
    if (keeps && prefs.value.server(id)?.notNow == true) { f.fault = ServerLogic.notAsked; return false }
    prefs.save { was ->
        var n = was.at(f.at, if (keeps) was.server(id)?.key.orEmpty() else key.orEmpty(), id)
        if (f.foundPaths.isNotEmpty()) n.server(id)?.let { n = n.put(it.copy(paths = f.foundPaths + it.paths)) }
        if (model.isNotEmpty()) {
            if (list.models.isEmpty()) n = n.put(n.server(id)!!.type(model, ModelJob.Chat))
            n = n.choose(ModelJob.Chat, model, id)
        }
        // A program has a better name than a number. One that somebody typed stays.
        list.program?.let { p -> n.server(id)?.takeIf { it.name == Address.host(it.url) && n.servers.none { o -> o.name == p.label } }?.let { n = n.put(it.copy(name = p.label)) } }
        n
    }?.let { f.fault = ServerLogic.notSaved(it); return false }
    learned(id, f.at, list)
    return true
}

/** Keeps what a check just found, so nothing has to be asked twice. */
fun AppVm.learned(id: String, url: String, list: SavedList) {
    Catalog.forget(id)
    watch.settled(id, url, list)
}

@Composable
internal fun ServerPage(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxSize().background(C.bg)) {
    ScreenBar(title, calm = true, leading = { IconBtn(Ic.Back, "Back", onClick = onBack) })
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 16.dp).padding(top = 16.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

/** Adds a server. [page] ends with the key of a job when it was opened from that job's page, and then only that job is asked about. */
@Composable
fun AddServerScreen(app: AppVm, page: String, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val only = ModelJob.of(page.removePrefix(ADD_SERVER))
    val f = remember { app.forms.of(page, null) }
    val s by app.settings.collectAsStateWithLifecycle()
    val lists by Catalog.lists.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    fun leave() { app.forms.close(page); onBack() }
    androidx.activity.compose.BackHandler { leave() }
    val focus = LocalFocusManager.current
    fun check() {
        focus.clearFocus()
        scope.launch {
            f.check(s, null)
            f.offer(s, lists, only)
            f.live(s, lists, only)
        }
    }
    ServerPage("Add a server", ::leave) {
        if (only != null) Text("For ${only.noun}. Your other jobs stay where they are.", style = T.body, color = C.text2)
        if (only == null && f.list == null) {
            ChoiceCard("My own computer", "With Lemonade, Ollama, LM Studio or another program.") { onOpen(SERVICE_PAGE + HOME) }
            ChoiceCard("Sign in with OpenRouter", "Many models with one account. You pay for what you use.") { onOpen(SERVICE_PAGE + Service.OpenRouter.id) }
            ChoiceCard(CONTINUE, PLAN_ROW) { onOpen(chatGptPage()) }
            ChoiceCard("Use another AI plan", "Mammouth, OpenCode Go and others.") { onOpen(SERVICE_PAGE + PLANS) }
            Display("Or type an address", 24, modifier = Modifier.padding(top = 8.dp), caps = false)
        }
        Login(f, "No key", onHttp = { f.url = Address.http(f.at); check() }, onOpen = { app.forms.close(page); onOpen(it) })
        val l = f.list
        if (l == null) PrimaryButton(if (f.busy) "Checking" else "Check", Modifier.fillMaxWidth(), enabled = !f.busy && f.url.isNotBlank()) { check() }
        else {
            OutlineButton(if (f.busy) "Checking" else "Check again", Modifier.fillMaxWidth(), enabled = !f.busy) { check() }
            Stencil("Name", C.text2)
            Field(f.name, "Name", label = "Name") { f.name = it }
            val problem = ServerLogic.nameProblem(f.name, s, null)
            if (problem != null) Text(problem, style = T.small, color = C.accentText)
            val temp = f.paths.entries.fold(ModelServer("", f.at, f.name.trim(), ServerKey.clean(f.key), paths = f.foundPaths)) { sv, (job, p) -> sv.at(job, p) }
            // Second opinion and Research use the path of chats.
            val jobs = ModelJob.entries.filter { (if (only == null) it != ModelJob.Second && it != ModelJob.Research else it == only) && ServerLogic.can(temp, l, it) }
            if (only == null) Stencil("Use it for", C.text2)
            else if (jobs.isEmpty() && f.hearing) Text("Looking for live voice.", style = T.small, color = C.text2)
            else if (jobs.isEmpty()) Text("This server lists no model for ${only.noun}. You can still add it and use it for another job.", style = T.small, color = C.text)
            if (jobs.isNotEmpty()) Panel {
                jobs.forEachIndexed { i, job ->
                    if (i > 0) Rule()
                    if (job == ModelJob.Live) l.forJob(job).firstOrNull()?.id.orEmpty().let { m -> TickRow(job, f.picks[job], m, ServerLogic.now(s, job, lists)) { on -> if (on) f.picks[job] = m else f.picks.remove(job) } }
                    else if (!l.open(job) && only == null && l.forJob(job).isNotEmpty()) TickRow(job, f.picks[job], Jobs.usual(job, l).orEmpty(), ServerLogic.now(s, job, lists)) { on -> if (on) f.picks[job] = Jobs.usual(job, l).orEmpty() else f.picks.remove(job) }
                    else NameRow(job, f.picks[job], ServerLogic.options(temp, l, job), f.trying[job].orEmpty(), typed = l.open(job)) { m, path ->
                        f.trying.remove(job)
                        val p = Address.path(path, f.at)
                        if (p != null) f.paths[job] = p
                        if (m.isBlank()) f.picks.remove(job)
                        else if (p == null) f.trying[job] = ServerLogic.BAD_PATH
                        else if (!ServerLogic.tryFirst(temp, l, job, m)) f.picks[job] = m
                        else scope.launch {
                            f.trying[job] = "Testing $m"; val at = f.at
                            val why = Rh(temp.at(job, p)).test(job, m)
                            if (f.at == at && f.list != null) { if (why == null) { f.picks[job] = m; f.trying.remove(job) } else f.trying[job] = "$m did not work. $why" }
                        }
                    }
                }
            }
            PrimaryButton("Add ${f.name.trim().ifBlank { "server" }}", Modifier.fillMaxWidth(), enabled = !f.busy && problem == null) {
                val id = UUID.randomUUID().toString().take(8)
                val picks = f.picks.toMap().mapValues { it.value.trim() }.filterValues { it.isNotEmpty() }
                val listed = l.models.map { it.id }
                val server = picks.entries.fold(temp.copy(id = id)) { sv, (job, m) -> if (m in listed) sv else sv.type(m, job) }
                // The list first: the moment the server has a job, the screens ask what it can do.
                app.learned(id, f.at, l)
                val why = app.prefs.save { picks.entries.fold(it.put(server)) { n, (job, m) -> n.choose(job, m, id) } }
                if (why == null) { app.watch.search(id); leave() } else { Catalog.forget(id); f.fault = ServerLogic.notSaved(why) }
            }
        }
    }
}

/** One job: its server, its model and, for a server with unusual paths, where its endpoint is. Nobody with one ordinary server needs this page. */
@Composable
fun JobScreen(app: AppVm, key: String, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val job = ModelJob.of(key) ?: ModelJob.Chat
    val s by app.settings.collectAsStateWithLifecycle()
    val lists by Catalog.lists.collectAsStateWithLifecycle()
    val sv = s.of(job)
    val use = Jobs.use(s, job, lists)
    var picking by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf("") }
    ServerPage(job.label, onBack) {
        Stencil("Server", C.text2)
        Panel(Modifier.selectableGroup()) {
            s.servers.forEachIndexed { i, o ->
                if (i > 0) Rule()
                val can = ServerLogic.can(o, lists[o.id], job)
                ServerOption(if (i == 0) "Same server" else o.name, if (i == 0) o.name + (if (can) "" else ". Lists no model for this.") else if (can) "" else "Lists no model for this.", o.id == sv.id, can || o.id == sv.id) {
                    note = ""
                    val m = ServerLogic.modelOn(s, o, lists[o.id], job)
                    if (o.id != sv.id) { if (m != null) app.prefs.update { it.choose(job, m, o.id) } else picking = o.id }
                }
            }
        }
        TextAction("Add a server for this") { onOpen(ADD_SERVER + job.key) }
        Stencil("Model", C.text2)
        ValueRow(job.label, ServerLogic.shows(job, use, lists), note = ServerLogic.gone(s, job, use, lists).ifEmpty { ServerLogic.onlyChanges(job, use, lists) }) { note = ""; picking = sv.id }
        Spoken(note)
        // Second opinion, Research and Live voice use the path of chats.
        if (job != ModelJob.Second && job != ModelJob.Research && job != ModelJob.Live) Advanced(app, s, job, sv, use?.model?.ifEmpty { null })
    }
    picking?.let { id -> s.server(id)?.let { JobPicker(app, job, it, say = { t -> note = t }) { picking = null } } }
}

@Composable
private fun ServerOption(title: String, sub: String, on: Boolean, enabled: Boolean, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).focusRing(CardShape).selectable(on, enabled, Role.RadioButton, onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        RadioMark(on)
        Column(Modifier.weight(1f)) {
            Text(title, style = T.bold, color = if (enabled) C.text else C.text2)
            if (sub.isNotBlank()) Text(sub, style = T.small, color = C.text2)
        }
    }

/** Marks the choice in use. A lamp would read as the state of a server. */
@Composable
internal fun RadioMark(on: Boolean) = Box(Modifier.size(18.dp).border(2.dp, if (on) C.accent else C.text3, CircleShape), contentAlignment = Alignment.Center) { if (on) Box(Modifier.size(8.dp).background(C.accent, CircleShape)) }

/** The endpoint paths, closed until asked for. A new one is kept only after it worked. Images have two, to draw and to change. */
@Composable
private fun Advanced(app: AppVm, s: Settings, job: ModelJob, sv: ModelServer, model: String?) {
    var open by rememberSaveable(job) { mutableStateOf(sv.path(job) != sv.standard(job) || job == ModelJob.Images && sv.edits != sv.standardEdits) }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing().clickable(role = Role.Button) { open = !open }.semantics { stateDescription = if (open) "Expanded" else "Collapsed" }, verticalAlignment = Alignment.CenterVertically) {
        Text("Advanced", style = T.bold, color = C.text2, modifier = Modifier.weight(1f))
        Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text3), modifier = Modifier.size(18.dp).rotate(if (open) 90f else 0f))
    }
    if (!open) return
    val where = if (s.servers.size > 1) sv.name else "your server"
    val ready = sv.ready && !model.isNullOrBlank()
    fun keep(f: (ModelServer) -> ModelServer) = app.prefs.update { w -> w.server(sv.id)?.takeIf { it.url == sv.url }?.let { w.put(f(it)) } ?: w }
    PathField("Path", "Path for ${job.noun}", "Where $where does this job. ${ServerLogic.testCost(job)}", sv, sv.path(job), sv.standard(job), ready, { keep { o -> o.at(job, it) } }) {
        Rh(sv.at(job, it), s.label(sv)).test(job, model.orEmpty(), s.ttsVoice)
    }
    if (job == ModelJob.Images) Spacer(Modifier.height(8.dp))
    if (job == ModelJob.Images) PathField("Path to change an image", "Path to change an image", "Where $where changes an image. The test sends no picture. Without this path, changed images are drawn again from a new description.", sv, sv.edits, sv.standardEdits, ready, { keep { o -> o.editsAt(it) } }) {
        ImageEdits(sv.editsAt(it), s.label(sv)).test(model.orEmpty())
    }
}

/** One path with its test. [test] gives null when the path works, else why not. */
@Composable
private fun PathField(title: String, spoken: String, about: String, sv: ModelServer, now: String, standard: String, ready: Boolean, keep: (String) -> Unit, test: suspend (String) -> String?) {
    var typed by rememberSaveable(standard, sv.id, now) { mutableStateOf(now) }
    var busy by remember { mutableStateOf(false) }
    var said by remember(standard, sv.id) { mutableStateOf<ServerLogic.Card?>(null) }
    val scope = rememberCoroutineScope()
    Stencil(title, C.text2)
    Field(typed, standard, mono = true, label = spoken) { typed = it; said = null }
    Text(about, style = T.small, color = C.text2)
    said?.let { CheckCard(it) }
    OutlineButton(if (busy) "Testing" else "Test and save", Modifier.fillMaxWidth(), enabled = !busy && ready) {
        val p = Address.path(typed, sv.url)
        if (p == null) { said = ServerLogic.Card(LampTone.Red, ServerLogic.BAD_PATH); return@OutlineButton }
        scope.launch {
            busy = true
            try {
                val why = test(p)
                if (why == null) keep(p)
                said = if (why == null) ServerLogic.Card(LampTone.Green, "It works", "Saved.") else ServerLogic.Card(LampTone.Red, "It did not work, so it was not saved", why)
            } finally { busy = false }
        }
    }
    if (now != standard || typed != standard) OutlineButton("Use the standard path", Modifier.fillMaxWidth(), enabled = !busy) { said = null; typed = standard; keep(standard) }
}

@Composable
internal fun TickRow(job: ModelJob, picked: String?, model: String, now: String, onChange: (Boolean) -> Unit) {
    val on = picked != null
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).focusRing(CardShape).toggleable(on, role = Role.Checkbox, onValueChange = onChange).padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Tick(on)
        Column(Modifier.weight(1f)) {
            Text(job.title, style = T.bold, color = C.text)
            Text(model, style = T.mono, color = C.text2)
            Text(now, style = T.small, color = C.text2)
        }
    }
}

@Composable
private fun Tick(on: Boolean) = Box(Modifier.size(24.dp).background(if (on) C.accent else C.text3, androidx.compose.foundation.shape.RoundedCornerShape(6.dp)).padding(2.dp), contentAlignment = Alignment.Center) {
    if (on) Image(rememberVectorPainter(Ic.Check), null, colorFilter = ColorFilter.tint(C.onAccent), modifier = Modifier.size(18.dp))
    else Box(Modifier.fillMaxSize().background(C.surface, androidx.compose.foundation.shape.RoundedCornerShape(4.dp)))
}

/** A job with its model picked by hand: the one the form was opened for, or any on a server that does not say what its models do. */
@Composable
private fun NameRow(job: ModelJob, picked: String?, names: List<String>, note: String, typed: Boolean, onPick: (String, String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val path = remember(job) { mutableStateOf(job.path) }
    ValueRow(job.title, picked ?: "Not used", Modifier.padding(horizontal = 12.dp), note = note) { open = true }
    if (open) PickSheet(job.label, listOf(PickGroup("", "", "", (names + listOfNotNull(picked)).distinct())), JobPick("", picked.orEmpty()), typeFor = typed, none = "Not used", path = path, onClose = { open = false }) { onPick(it.model, path.value) }
}

/** The page of one server. Its name is saved at once when nothing else changed; an address or key only after it was checked. */
@Composable
fun ServerScreen(app: AppVm, id: String, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val s by app.settings.collectAsStateWithLifecycle()
    val lists by Catalog.lists.collectAsStateWithLifecycle()
    val links by GatewayLink.all.collectAsStateWithLifecycle()
    val network by GatewayLink.network.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val sv = s.server(id)
    fun leave() { app.forms.close(id); onBack() }
    LaunchedEffect(sv == null) { if (sv == null) leave() }
    if (sv == null) return
    // It has no address and no key to type, and its other pages stand under its own row in Settings.
    if (sv.computer != null) { ComputerServerPage(app, sv, links[id], ::leave); return }
    val f = remember(id) { app.forms.of(id, sv) }
    val chats = s.of(ModelJob.Chat).id == id
    var removing by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    androidx.activity.compose.BackHandler { leave() }

    val typedKey = ServerKey.clean(f.key)
    val problem = ServerLogic.nameProblem(f.name, s, id)
    val asks = chats && f.list?.let { l -> l.state != ListState.Names && ServerLogic.asksChat(s.named(ModelJob.Chat), sv.takeIf { it.url == f.at }, l) } == true && !f.saved

    fun keep() {
        if (f.list == null) return
        if (!app.saveServer(f, typedKey.ifEmpty { null }, id)) return
        if (f.name.isNotBlank() && problem == null && f.name.trim() != sv.name) app.prefs.update { w -> w.server(id)?.let { w.put(it.copy(name = f.name.trim())) } ?: w }
        f.key = ""; f.saved = true
    }
    val focus = LocalFocusManager.current
    fun save() {
        focus.clearFocus()
        scope.launch {
            if (problem == null) app.prefs.update { w -> w.server(id)?.let { w.put(it.copy(name = f.name.trim())) } ?: w }
            val has = withContext(Dispatchers.IO) { app.prefs.reopen(); app.prefs.value.server(id) }
            if (typedKey.isEmpty() && has?.notNow == true) { f.edited(); f.fault = ServerLogic.notAsked; return@launch }
            f.check(s, id, has?.key.orEmpty())
            if (chats && f.list?.let { ModelProbe.needed(s.named(ModelJob.Chat), sv.takeIf { it.url == f.at }, it) } == true) {
                f.probe(s, id)?.let { f.chat = it } ?: run { f.test = "None of the models answered." }
            }
            if (f.list != null && (!chats || chatReady(f, s, id))) keep()
        }
    }

    ServerPage(sv.name, ::leave) {
        RecheckAway(app)
        val (tone, words) = ServerLogic.status(s, sv, links[id], network, lists)
        Row(Modifier.semantics(mergeDescendants = true) { }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { Lamp(lampColor(tone), 10.dp); Text(words, style = T.body, color = C.text) }
        if (s.servers.size > 1) {
            Stencil("Name", C.text2)
            Field(f.name, "Name", label = "Name") { f.name = it }
            if (problem != null) Text(problem, style = T.small, color = C.accentText)
        }
        val service = sv.service
        if (service == Service.ChatGpt) ChatGptLogin(app, sv, s.servers.size > 1, onOpen)
        else if (service != null) ServiceLogin(sv, service, onOpen)
        if (service != null && s.servers.size > 1 && problem == null && f.name.trim() != sv.name) PrimaryButton("Save name", Modifier.fillMaxWidth()) { focus.clearFocus(); app.prefs.update { w -> w.server(id)?.let { w.put(it.copy(name = f.name.trim())) } ?: w } }
        // Its address is fixed and its key comes from its own page.
        if (service == null) Login(f, if (sv.key.isNotEmpty()) "Key saved. Paste a new one to replace it." else if (sv.notNow) "Key saved" else if (sv.needsKey) "Enter its key" else "No key", onHttp = { f.url = Address.http(f.at); save() }, onOpen = { app.forms.close(id); onOpen(it) }, shut = sv.keyWords(""))
        if (f.test != null && f.list?.state == ListState.Names) CheckCard(ServerLogic.Card(LampTone.Red, "No model answered", f.test.orEmpty()))
        if (asks) {
            AskChatModel(f, typedKey.ifEmpty { sv.key })
            PrimaryButton("Save", Modifier.fillMaxWidth(), enabled = !f.busy && chatReady(f, s, id)) { keep() }
        } else if (service == null) PrimaryButton(if (f.busy) "Checking" else "Save and check", Modifier.fillMaxWidth(), enabled = !f.busy && f.url.isNotBlank() && problem == null) { save() }

        // The check result says the same.
        val voices by PhoneVoice.voices.collectAsStateWithLifecycle()
        val ear by PhoneEar.state.collectAsStateWithLifecycle()
        val system by SystemEar.availableFlow.collectAsStateWithLifecycle()
        if (f.list == null) lists[id]?.let { l -> Stencil("What it offers", C.text2); Text(ServerLogic.offers(l, voices.isNotEmpty(), ear.can, system), style = T.body, color = C.text)
            l.forJob(ModelJob.Decisions).takeIf { it.isNotEmpty() }?.let { Jobs.usual(ModelJob.Decisions, l) }?.let { m -> if (Decide(sv, m).failed()) Text("Decisions: listed, but did not work.", style = T.body, color = C.text) } }
        Stencil("Used for", C.text2)
        val jobs = ServerLogic.jobsOf(s, id, lists)
        Text(if (jobs.isEmpty()) "Nothing yet. Open a job in Settings to give it to this server." else jobs.joinToString(", ") { it.title }, style = T.body, color = C.text)
        Rule()
        when {
            s.servers.size == 1 -> OutlineButton("Sign out", Modifier.fillMaxWidth(), color = C.accentText) { leaving = true }
            ServerLogic.moves(s, id, lists).any { it.job == ModelJob.Chat && it.to == null } -> Text("Chats run on this server and no other one lists a chat model, so it cannot be removed.", style = T.small, color = C.text2)
            else -> OutlineButton("Remove this server", Modifier.fillMaxWidth(), color = C.accentText) { removing = true }
        }
    }
    if (removing) RemoveSheet(app, s, sv, lists) { removing = false }
    if (leaving) AlertDialog(onDismissRequest = { leaving = false }, containerColor = C.surface, title = { Text("Sign out?", style = T.bold, color = C.text) },
        text = { Text(if (sv.login.isNotEmpty()) SIGN_OUT else "The server's key is removed from this phone. Chats and About me stay." + (sv.service?.let { " ${it.name} still knows the key until you delete it there." } ?: ""), style = T.small, color = C.text2) },
        confirmButton = { TextAction("Sign out") { leaving = false; app.forms.close(id); ChatGptSignIn.leave(id, forget = false); app.prefs.update { it.signedOut() } } },
        dismissButton = { TextAction("Cancel", C.text2) { leaving = false } })
}

/** In place of an address and a key: what the service says about the account, and the way to a new key. */
@Composable
private fun ServiceLogin(sv: ModelServer, service: Service, onOpen: (String) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    sv.keyWords("")?.let { Text(it, style = T.body, color = C.text2) }
    var account by remember(sv.key) { mutableStateOf<OpenRouter.Account?>(null) }
    LaunchedEffect(sv.key) { if (service == Service.OpenRouter && sv.key.isNotEmpty()) account = OpenRouter.account(Http.client, sv.url, sv.key).account }
    account?.let { a ->
        val limit = a.limit; val left = a.left
        if (limit != null && left != null) Text("${OpenRouter.dollars(maxOf(left, 0.0))} left of the ${OpenRouter.dollars(limit)} limit for Caboose.", style = T.body, color = C.text2)
        else if (limit == null) Text("No spending limit is set for Caboose.", style = T.body, color = C.text2)
        if (a.free) Text("No credit was bought on this account yet, so only free models work.", style = T.body, color = C.text2)
    }
    if (service == Service.OpenRouter) ServicePages.limit(sv.key)?.let { OutlineButton("Change limit", Modifier.fillMaxWidth()) { browse(ctx, it) } }
    OutlineButton(if (service == Service.OpenRouter) "Sign in again" else "Use another key", Modifier.fillMaxWidth()) { onOpen(SERVICE_PAGE + service.id) }
}

private const val SIGN_OUT = "The sign-in is ended at ChatGPT and deleted from this phone. Chats and About me stay."

/** The same for a ChatGPT plan. Signing [out] is here only where the page does not offer it already. */
@Composable
private fun ChatGptLogin(app: AppVm, sv: ModelServer, out: Boolean, onOpen: (String) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val all by ChatGptAccounts.here.all.collectAsStateWithLifecycle()
    var asking by remember { mutableStateOf(false) }
    val a = all.firstOrNull { it.server == sv.id }
    if (a == null && ChatGptAccounts.here.shut) Text(ChatGptFault.SHUT, style = T.body, color = C.text2)
    if (!a?.email.isNullOrEmpty()) Text((if (a?.signedIn == true) "Signed in as " else "Last signed in as ") + a?.email + ".", style = T.body, color = C.text2)
    if (a?.mayChat == true) OutlineButton(MANAGE, Modifier.fillMaxWidth()) { manageUsage(ctx) }
    else {
        if (a?.signedIn == true) Text("ChatGPT has not allowed Caboose to use this plan.", style = T.body, color = C.text)
        PrimaryButton(CONTINUE, Modifier.fillMaxWidth()) { onOpen(chatGptPage(sv.id)) }
    }
    if (a?.signedIn == true) {
        if (a.mayChat) OutlineButton("Use another account", Modifier.fillMaxWidth()) { onOpen(chatGptPage(sv.id)) }
        if (out) OutlineButton("Sign out", Modifier.fillMaxWidth()) { asking = true }
    }
    if (asking) AlertDialog(onDismissRequest = { asking = false }, containerColor = C.surface, title = { Text("Sign out?", style = T.bold, color = C.text) },
        text = { Text(SIGN_OUT, style = T.small, color = C.text2) },
        confirmButton = { TextAction("Sign out") { asking = false; ChatGptSignIn.leave(sv.id, forget = false); app.prefs.update { it.signedOut(sv.id) } } },
        dismissButton = { TextAction("Cancel", C.text2) { asking = false } })
}

/** Names where each job goes before anything is deleted. Removing the server, its key and its jobs is one change. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun RemoveSheet(app: AppVm, s: Settings, sv: ModelServer, lists: Map<String, SavedList>, onClose: () -> Unit) {
    val chosen = remember { mutableStateMapOf<ModelJob, JobPick>() }
    var changing by remember { mutableStateOf<ModelJob?>(null) }
    val moves = remember(s, lists) { ServerLogic.moves(s, sv.id, lists) }
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Display("Remove ${sv.name}?", 28, caps = false)
            Text(if (sv.login.isNotEmpty()) SIGN_OUT else if (sv.key.isEmpty()) "Your chats stay." else "Its key is deleted from this phone. Your chats stay." + (sv.service?.let { " ${it.name} still knows the key until you delete it there." } ?: ""), style = T.body, color = C.text2)
            if (moves.isNotEmpty()) {
                Stencil("Its jobs", C.text2)
                Panel {
                    moves.forEachIndexed { i, m ->
                        if (i > 0) Rule()
                        val to = chosen[m.job] ?: m.to
                        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).semantics(mergeDescendants = true) { }) {
                                Text(m.job.title, style = T.bold, color = C.text)
                                Text(to?.let { val on = s.server(it.server)?.name.orEmpty(); "Moves to " + if (ComputerAsServer.row(it.model)) AskAnother.named(it.model, on) else "${it.model} on $on" } ?: "${ServerLogic.nobody(m.job)}.", style = T.small, color = C.text2)
                            }
                            if (pickGroups(s, lists, m.job, without = sv.id).any { it.models.isNotEmpty() }) TextAction("Change", C.accentText, "Change ${m.job.title}") { changing = m.job }
                        }
                    }
                }
            }
            PrimaryButton("Remove ${sv.name}", Modifier.fillMaxWidth()) {
                val to = moves.mapNotNull { m -> (chosen[m.job] ?: m.to)?.let { m.job to it } }.toMap()
                onClose()
                ChatGptSignIn.leave(sv.id, forget = true)
                app.prefs.update { it.remove(sv.id, to) }
                app.watch.forget(sv.id)
            }
            OutlineButton("Cancel", Modifier.fillMaxWidth(), onClick = onClose)
        }
    }
    changing?.let { job -> PickSheet(job.label, pickGroups(s, lists, job, without = sv.id), chosen[job] ?: moves.firstOrNull { it.job == job }?.to ?: JobPick("", ""), onClose = { changing = null }) { chosen[job] = it } }
}

/** A label with its value and a way in. At large text the value drops below the label, and nothing is cut. One stop for TalkBack. */
@Composable
fun ValueRow(label: String, value: String, modifier: Modifier = Modifier, under: String = "", note: String = "", onClick: () -> Unit) {
    val big = rememberWin().bigFont
    val said = "$label. $value" + (if (under.isBlank()) "" else ", $under") + "." + if (note.isBlank()) "" else " $note"
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).focusRing(CardShape).clickable(onClick = onClick).clearAndSetSemantics { contentDescription = said; role = Role.Button }.then(modifier).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            if (big) { Text(label, style = T.body, color = C.text); Value(value, under, Alignment.Start) }
            else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(label, style = T.body, color = C.text, modifier = Modifier.weight(1f))
                Box(Modifier.weight(1.2f), contentAlignment = Alignment.CenterEnd) { Value(value, under, Alignment.End) }
            }
            if (note.isNotBlank()) Text(note, style = T.small, color = C.text2)
        }
        Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text3), modifier = Modifier.padding(start = 6.dp).size(18.dp))
    }
}

@Composable
private fun Value(value: String, under: String, side: Alignment.Horizontal) = Column(horizontalAlignment = side) {
    val align = if (side == Alignment.End) androidx.compose.ui.text.style.TextAlign.End else androidx.compose.ui.text.style.TextAlign.Start
    Text(value, style = T.bold, color = C.text2, textAlign = align)
    if (under.isNotBlank()) Text(under, style = T.small, color = C.text2, textAlign = align)
}
