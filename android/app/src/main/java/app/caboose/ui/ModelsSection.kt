package app.caboose.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.caboose.agent.Caps
import app.caboose.agent.Catalog
import app.caboose.agent.Jobs
import app.caboose.agent.Router
import app.caboose.agent.ListState
import app.caboose.agent.SavedList
import app.caboose.data.Address
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Settings
import app.caboose.net.Rh
import app.caboose.net.ToolCheck
import app.caboose.realtime.RtPicker
import app.caboose.speech.PhoneEar
import app.caboose.suggestions.SuggestionContext
import app.caboose.suggestions.SuggestionKind
import app.caboose.suggestions.SuggestionRules
import app.caboose.speech.PhoneVoice
import kotlinx.coroutines.launch

/** The models one server has for a job. [heading] is blank while there is only one server, [unsure] when its list is names only, and [about] says more about some of them. */
data class PickGroup(val server: String, val heading: String, val note: String, val models: List<String>, val unsure: Boolean = false, val about: Map<String, String> = emptyMap(), /** What a person reads in place of an id. */ val names: Map<String, String> = emptyMap())
fun notes(list: SavedList?, job: ModelJob = ModelJob.Chat): Map<String, String> =
    if (job == ModelJob.Live) list?.models.orEmpty().filter { it.realtime }.associate { it.id to RtPicker.from(it.probed) }
    else list?.models.orEmpty().associate { it.id to if (job == ModelJob.Research) HomeWords.aboutResearch(it) else HomeWords.about(list, it) }

fun titles(list: SavedList?, job: ModelJob = ModelJob.Chat): Map<String, String> =
    if (job == ModelJob.Live) list?.models.orEmpty().filter { it.realtime }.associate { it.id to RtPicker.displayName(it) }
    else if (list?.ordered == true) list.models.associate { it.id to list.title(it.id) } else emptyMap()

/** Every server with a model for [job], the main one first. */
fun pickGroups(s: Settings, lists: Map<String, SavedList>, job: ModelJob, without: String? = null): List<PickGroup> =
    s.servers.filter { it.id != without }.map { group(s, lists, job, it, s.label(it)) }.filter { it.models.isNotEmpty() }

private fun group(s: Settings, lists: Map<String, SavedList>, job: ModelJob, sv: ModelServer, heading: String = "") =
    PickGroup(sv.id, heading, if (GatewayLink.of(sv.id) == Link.Down) "not answering" else "", ServerLogic.options(sv, lists[sv.id], job), job != ModelJob.Live && lists[sv.id]?.state == ListState.Names, notes(lists[sv.id], job), titles(lists[sv.id], job))

/** Gives [job] to [model] on [sv]. [say] gets what is going on, and is called with "" when it is done. */
suspend fun AppVm.give(job: ModelJob, sv: ModelServer, model: String, path: String = sv.path(job), say: (String) -> Unit) {
    val list = Catalog.lists.value[sv.id]
    if (ServerLogic.tryFirst(sv, list, job, model)) {
        say("Testing $model")
        val why = Rh(sv.at(job, path), prefs.value.label(sv)).test(job, model)
        if (why != null) { say("$model was not saved. $why"); return }
    }
    val listed = model.isBlank() || ServerLogic.options(sv, list, job).contains(model) || list == null
    prefs.update { w -> w.server(sv.id)?.takeIf { it.url == sv.url }?.let { now -> w.put(now.at(job, path).let { if (listed) it else it.type(model, job) }).choose(job, model, sv.id) } ?: w }
    say("")
}

/** The models of one server for a job. A name can be typed when the server does not say what it has. */
@Composable
fun JobPicker(app: AppVm, job: ModelJob, sv: ModelServer, say: (String) -> Unit, onMore: (() -> Unit)? = null, onClose: () -> Unit) {
    val s by app.settings.collectAsStateWithLifecycle()
    val lists by Catalog.lists.collectAsStateWithLifecycle()
    val here = s.of(job).id == sv.id
    val use = Jobs.use(s, job, lists)
    val open = job != ModelJob.Live && lists[sv.id]?.open(job) == true
    val path = remember(sv.id, job) { mutableStateOf(sv.path(job)) }
    val currentModel = if (!here) "" else if (job == ModelJob.Live) if (s.pick(job).model.isNotEmpty() && use?.gone.isNullOrEmpty()) use?.model.orEmpty() else "" else use?.model.orEmpty()
    val header = if (job == ModelJob.Live && here) ServerLogic.gone(s, job, use, lists) else ""
    PickSheet(
        job.label, if (job == ModelJob.Live) pickGroups(s, lists, job) else listOf(group(s, lists, job, sv)), JobPick(sv.id, currentModel), typeFor = open,
        none = if (!here) null else if (job == ModelJob.Live) RtPicker.CHOSEN else if (job == ModelJob.Second) "Not set" else if (job == ModelJob.Research) "Same as chat" else if (open && job != ModelJob.Chat) "Not used" else null,
        header = header,
        path = path.takeIf { job != ModelJob.Second && job != ModelJob.Research && job != ModelJob.Live },
        more = if (job == ModelJob.Second || job == ModelJob.Research) "Another server" else "Server and path",
        onMore = if (job == ModelJob.Live) null else onMore, onClose = onClose,
    ) { m ->
        val target = if (job == ModelJob.Live) s.server(m.server) ?: sv else sv
        val at = if (job == ModelJob.Live) target.path(job) else Address.path(path.value, sv.url)
        if (at == null) say(ServerLogic.BAD_PATH) else app.viewModelScope.launch { app.give(job, target, m.model, at, say) }
    }
}

/** The servers, and which model does each job. */
@Composable
fun ColumnScope.ModelsSettings(app: AppVm, onServer: (String) -> Unit) {
    val s by app.settings.collectAsStateWithLifecycle()
    val lists by Catalog.lists.collectAsStateWithLifecycle()
    val links by GatewayLink.all.collectAsStateWithLifecycle()
    val network by GatewayLink.network.collectAsStateWithLifecycle()

    RecheckAway(app)
    if (s.servers.isNotEmpty()) Panel {
        s.servers.forEachIndexed { i, sv ->
            if (i > 0) Rule()
            val (tone, words) = ServerLogic.status(s, sv, links[sv.id], network, lists)
            Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).focusRing(CardShape).clickable { onServer(sv.id) }.clearAndSetSemantics { contentDescription = "${sv.name}. $words" + if (words.endsWith(".")) "" else "."; role = Role.Button }.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Lamp(lampColor(tone), 10.dp)
                Column(Modifier.weight(1f)) { Text(sv.name, style = T.bold, color = C.text); Text(words, style = T.small, color = C.text2) }
                Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text3), modifier = Modifier.size(18.dp))
            }
        }
    }

    var picking by remember { mutableStateOf<ModelJob?>(null) }
    var note by remember { mutableStateOf("") }
    Column {
        ModelJob.entries.filter { ServerLogic.shown(s, it, lists) }.forEachIndexed { i, job ->
            if (i > 0) Rule()
            val use = Jobs.use(s, job, lists)
            ValueRow(job.label, ServerLogic.shows(job, use, lists), under = ServerLogic.where(s, job), note = if (use == null && job == ModelJob.Decisions) "No model for this is chosen or listed." else ServerLogic.gone(s, job, use, lists).ifEmpty { ServerLogic.onlyChanges(job, use, lists) }) { note = ""; picking = job }
            if (job == ModelJob.Second) Text("Asked when you tap Ask another model.", style = T.small, color = C.text2, modifier = Modifier.padding(bottom = 10.dp))
            if (job == ModelJob.Research) Text("Used for research runs.", style = T.small, color = C.text2, modifier = Modifier.padding(bottom = 10.dp))
            if (job == ModelJob.Chat) ModelCheckRow(app, s, lists, use)
            if (job == ModelJob.Chat && lists[s.main.id]?.state == ListState.Names) {
                Column(Modifier.padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Your server does not say which model makes pictures or speaks. Name one if it has one.", style = T.small, color = C.text2)
                    TextAction("Name a model") { picking = ModelJob.Images }
                }
            }
            if (job == ModelJob.Chat) remember(s, lists) { Router.photos(s) }?.let { Text(it, style = T.small, color = C.text2, modifier = Modifier.padding(bottom = 10.dp)) }
            if (job == ModelJob.Chat) remember(s, lists) { HomeWords.tight(s, lists) }?.let { SelectionContainer { Text(HomeWords.room(it), style = T.small, color = C.text2, modifier = Modifier.padding(bottom = 10.dp)) } }
            if (job == ModelJob.Chat) Spare.asked(s, lists).forEach { (sv, ok) -> SwitchRow("Ask ${sv.name} while your computer is away", ok, "Your chat then goes there.") { on -> app.prefs.update { Spare.set(it, sv, on, lists) } } }
        }
    }
    if (lists[s.main.id]?.unlisted == true) Text("Your server has no list of its models. Give the name of one to use it for pictures or speech.", style = T.small, color = C.text2)
    Spoken(note)
    picking?.let { job -> JobPicker(app, job, s.of(job), say = { note = it }, onMore = { picking = null; onServer(JOB_PAGE + job.key) }, onClose = { picking = null }) }
    val voices by PhoneVoice.voices.collectAsStateWithLifecycle()
    val ear by PhoneEar.state.collectAsStateWithLifecycle()
    val missing = remember(s, lists, voices, ear.can) { ServerLogic.missing(s, Caps.of(s, lists, voices.isNotEmpty(), ear.can)) }
    val voiceNote = missing.contains("voice", ignoreCase = true)
    val now = System.currentTimeMillis()
    val voiceShow = voiceNote && SuggestionRules.evaluate(s.suggestionLedger, SuggestionKind.Voice,
        SuggestionContext(suggestionsEnabled = s.suggestionsOn, relevant = true, alreadySetUp = !voiceNote, canWork = true, isNewestAnswer = true, hasCompletedFirstAnswer = true, temporary = false), now).shown
    if (missing.isNotEmpty() && (!voiceNote || voiceShow)) {
        if (voiceShow) LaunchedEffect(s.suggestionLedger) {
            if (SuggestionRules.evaluate(s.suggestionLedger, SuggestionKind.Voice, SuggestionContext(suggestionsEnabled = s.suggestionsOn, relevant = true, alreadySetUp = false, canWork = true, isNewestAnswer = true, hasCompletedFirstAnswer = true, temporary = false), now).countsAsNewOffer)
                app.prefs.update { it.copy(suggestionLedger = it.suggestionLedger.recordShown(SuggestionKind.Voice.id, now, "", "")) }
        }
        if (voiceShow) SuggestionCard(
            line = missing,
            button = when { missing.startsWith("Voice") -> "Add voice"; "voice" in missing -> "Add pictures and voice"; else -> "Add pictures" },
            onAccept = {
                app.prefs.update { it.copy(suggestionLedger = it.suggestionLedger.accept(SuggestionKind.Voice.id, System.currentTimeMillis(), "", "")) }
                onServer(ADD_SERVER)
            },
            onDecline = { app.prefs.update { it.copy(suggestionLedger = it.suggestionLedger.decline(SuggestionKind.Voice.id, System.currentTimeMillis(), "", "")) } },
        ) else {
            Text(missing, style = T.small, color = C.text2)
            TextAction(when { missing.startsWith("Voice") -> "Add voice"; "voice" in missing -> "Add pictures and voice"; else -> "Add pictures" }) { onServer(ADD_SERVER) }
        }
    } else {
        Box(Modifier.offset(x = (-8).dp)) { TextAction("Add another server", C.text) { onServer(ADD_SERVER) } }
    }
}

/** What a test is doing or why it failed. It is there before it says anything, so TalkBack hears the change. */
@Composable
internal fun Spoken(text: String) = Box(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) { if (text.isNotEmpty()) Text(text, style = T.small, color = C.text) }


/** One tap measures what the chat model can do, for the settings row and the self-help report. */
@Composable
private fun ModelCheckRow(app: AppVm, s: Settings, lists: Map<String, SavedList>, use: app.caboose.agent.Use?) {
    val model = use?.model.orEmpty().ifEmpty { s.chatModel }
    if (model.isBlank()) return
    val sv = use?.server ?: s.of(ModelJob.Chat)
    val list = lists[sv.id]
    val check = list?.check(model)
    val scope = rememberCoroutineScope()
    var busy by remember(model, sv.id) { mutableStateOf(ProbePreview.busy) }
    var why by remember(model, sv.id) { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Sends a few small requests to your server for this model. It costs a few tokens.", style = T.small, color = C.text2)
        OutlineButton(if (busy) "Checking" else "Check this model", Modifier.fillMaxWidth(), enabled = !busy) {
            why = ""
            busy = true
            scope.launch {
                try { ToolCheck.checkAndStore(sv, list, model) }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) { why = e.message ?: "The check did not finish." }
                finally { busy = false }
            }
        }
        if (why.isNotBlank()) Text(why, style = T.small, color = C.accentText)
        check?.let { c ->
            Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                c.lines().forEach { Text(it, style = T.body, color = C.text) }
            }
        }
    }
}

/**
 * Picks one model, grouped by server. [typeFor] lets a name be typed, [none] names the choice not to use any, and [onMore] leads to the
 * page where the job can have its own server and path.
 */
@Composable
fun PickSheet(title: String, groups: List<PickGroup>, current: JobPick, typeFor: Boolean = false, none: String? = null, header: String = "", typeLabel: String = "Type a model name", path: MutableState<String>? = null, more: String = "Server and path", onMore: (() -> Unit)? = null, onClose: () -> Unit, onPick: (JobPick) -> Unit) {
    var typing by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    val long = groups.sumOf { it.models.size } > 20
    val noneServer = if (groups.any { it.server == current.server }) current.server else groups.firstOrNull()?.server ?: current.server
    AlertDialog(onDismissRequest = onClose, containerColor = C.surface, title = { Text(title, style = T.bold, color = C.text) },
        text = {
            Column {
                if (header.isNotBlank()) Text(header, style = T.small, color = C.text2, modifier = Modifier.padding(bottom = 8.dp))
                if (long) { Field(search, "Search", mono = true, label = "Search") { search = it }; Spacer(Modifier.height(8.dp)) }
                if (none != null && search.isBlank()) Option(none, current.model.isBlank(), plain = true) { onPick(JobPick(noneServer, "")); onClose() }
                groups.forEach { g ->
                    if (g.heading.isNotBlank() && g.models.isNotEmpty()) Text(g.heading + if (g.note.isBlank()) "" else ", ${g.note}", style = T.bold, color = C.text2, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp).semantics { heading() })
                    if (g.unsure && g.models.isNotEmpty()) Text("Could not tell what these do.", style = T.small, color = C.text2, modifier = Modifier.padding(vertical = 4.dp))
                    g.models.filter { search.isBlank() || it.contains(search.trim(), true) || g.names[it]?.contains(search.trim(), true) == true }.forEach { m -> Option(g.names[m] ?: m, m == current.model && g.server == current.server, g.heading, g.about[m].orEmpty()) { onPick(JobPick(g.server, m)); onClose() } }
                }
                if (typeFor) {
                    if (!typing) TextAction(typeLabel) { typing = true }
                    else Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Field(typed, typeLabel, mono = true, label = typeLabel) { typed = it }
                        path?.let { p -> Text("Path. Change it only if your server uses another one.", style = T.small, color = C.text2); Field(p.value, "Path", mono = true, label = "Path") { p.value = it } }
                        PrimaryButton("Use it", Modifier.fillMaxWidth(), enabled = typed.isNotBlank()) { onPick(JobPick(groups.firstOrNull()?.server.orEmpty(), typed.trim())); onClose() }
                    }
                }
                if (groups.all { it.models.isEmpty() } && !typeFor) Text("No model for this is listed.", style = T.small, color = C.text2)
            }
        },
        dismissButton = onMore?.let { go -> { TextAction(more, onClick = go) } },
        confirmButton = { TextAction("Close", C.text2, onClose) })
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun Option(text: String, on: Boolean, server: String = "", note: String = "", plain: Boolean = false, onClick: () -> Unit) {
    val here = remember { BringIntoViewRequester() }
    // A long list opens at the choice in use.
    LaunchedEffect(Unit) { if (on) here.bringIntoView() }
    Row(Modifier.bringIntoViewRequester(here).fillMaxWidth().heightIn(min = 48.dp).focusRing(CardShape).selectable(on, role = Role.RadioButton, onClick = onClick).padding(vertical = 6.dp).semantics { if (server.isNotBlank()) contentDescription = "$text on $server" + if (note.isBlank()) "" else ". $note" }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        RadioMark(on)
        Column(Modifier.weight(1f)) { Text(text, style = if (plain) T.body else T.mono.copy(fontSize = 14.sp), color = C.text); if (note.isNotBlank()) Text(note, style = T.small, color = C.text2) }
    }
}
