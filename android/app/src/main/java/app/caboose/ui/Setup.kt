package app.caboose.ui

import app.caboose.net.ServerKey
import app.caboose.net.told
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.data.*
import app.caboose.agent.Caps
import app.caboose.agent.Catalog
import app.caboose.agent.Jobs
import app.caboose.agent.ListState
import app.caboose.drive.DriveAuth
import app.caboose.drive.DriveStore
import app.caboose.net.Checked
import app.caboose.net.Rh
import app.caboose.net.HomeServer
import app.caboose.net.ChatGptSignIn
import app.caboose.net.ModelSignIn
import app.caboose.net.OpenRouter
import app.caboose.net.Service
import app.caboose.net.ServicePages
import app.caboose.speech.EarState
import app.caboose.speech.PhoneEar
import app.caboose.speech.PhoneVoice
import app.caboose.speech.SystemEar
import app.caboose.work.Scheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

/**
 * The restore step, shared by setup and Settings: a "Backup found" card read from the file header (no passphrase needed),
 * the passphrase, a progress track, and the "Welcome back" summary. [onFinish] runs from the summary or from "Start fresh".
 */
@Composable
fun RestorePanel(file: File, finishLabel: String, cancelLabel: String, onCancel: () -> Unit, onFinish: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val parsed = remember(file) { runCatching { BackupCodec.parseHeader(file) } }
    val header = parsed.getOrNull()
    val sealed = remember(file) { BackupCodec.isSealed(file) }
    val size = remember(file) { file.length() }
    var pass by remember { mutableStateOf("") }
    var err by remember { mutableStateOf(parsed.exceptionOrNull()?.told("This file could not be read.").orEmpty()) }
    var refused by remember { mutableStateOf(false) }
    var stage by remember { mutableStateOf<RestoreStage?>(null) }
    var report by remember { mutableStateOf<RestoreReport?>(null) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val r = report
        if (r != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Lamp(C.green); Stencil("Restored from backup") }
            Display("Welcome back", 44)
            Text("${r.counts()} are on this phone. Tools reconnect on first use.", style = T.body, color = C.text2)
            Panel(border = C.amber) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Stencil("What did not come back")
                    r.notRestored.forEach { Text(it, style = T.small, color = C.text) }
                }
            }
            PrimaryButton(finishLabel, Modifier.fillMaxWidth(), onClick = onFinish)
        } else if (stage != null) {
            Stencil("Restoring"); Spacer(Modifier.height(2.dp))
            val all = RestoreStage.values()
            Track {
                all.forEach { st ->
                    val c = when { st.ordinal < stage!!.ordinal -> C.green; st == stage -> C.amber; else -> C.edge }
                    TrackStop(c) { Text(st.label, style = T.bold, color = if (st.ordinal <= stage!!.ordinal) C.text else C.text3) }
                }
            }
            Text("${stage!!.ordinal * 100 / all.size}%", style = T.monoB, color = C.text2)
            if (err.isNotBlank()) Text(err, style = T.small, color = C.accentText)
        } else {
            Panel {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Lamp(if (header != null || sealed) C.green else C.accent); Stencil("Backup found") }
                    if (header != null) {
                        Text("Saved " + SimpleDateFormat("d MMM yyyy, HH:mm", Locale.ENGLISH).format(Date(header.createdAt)) + " · " + humanSize(size), style = T.mono.copy(fontSize = 12.5.sp), color = C.text2)
                        Text("Holds " + header.counts(), style = T.bold, color = C.text)
                        Text(if (header.mediaIncluded && header.mediaFiles > 0) "With ${header.mediaFiles} generated files · ${humanSize(header.mediaBytes)}" else if (header.mediaIncluded) "No generated files to include" else "Without generated files", style = T.small, color = C.text2)
                        if (header.device.isNotBlank()) Text("From ${header.device}", style = T.small, color = C.text3)
                    } else if (parsed.isSuccess) {
                        Text("Saved " + humanSize(size) + ". An older backup: what it holds shows after you unlock it.", style = T.small, color = C.text2)
                    }
                    if (sealed) Text("Locked with a passphrase or a 64-character key. Neither Roundhouse, Caboose nor the place it was kept in can recover it for you.", style = T.small, color = C.text3)
                }
            }
            Text("This replaces the chats, About me and the timetable on this phone. What you always allowed there is allowed here. The keys of your model servers stay as they are.", style = T.small, color = C.text2)
            if (sealed) Field(pass, "Passphrase or 64-character key", secret = true, mono = true) { pass = it; err = "" }
            if (err.isNotBlank()) Text(err, style = T.small, color = C.accentText)
            if (sealed && refused) Text("Forgotten it? Then this file stays shut for good: there is no reset and no copy of the passphrase. If the phone it came from still works, set a new passphrase there and back up again. Otherwise start fresh.", style = T.small, color = C.text2)
            PrimaryButton("Restore", Modifier.fillMaxWidth(), enabled = parsed.isSuccess && (!sealed || pass.isNotBlank())) {
                err = ""; stage = RestoreStage.Unlock
                scope.launch {
                    try {
                        val rep = withContext(Dispatchers.IO) { Backup.restore(ctx, file, pass.ifBlank { null }) { stage = it } }
                        Scheduler.rescheduleAll(ctx); report = rep; file.delete()
                    } catch (e: Exception) { err = e.told("Could not restore this backup."); refused = err == BackupCodec.WRONG_PASS; stage = null }
                }
            }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { TextAction(cancelLabel, C.text2, onCancel) }
        }
    }
}

private const val SETUP = "setup"

/** The page where [sv], which is known, gets its key: the pages of its service, or the address with the key. */
internal fun keyStep(sv: ModelServer): String = sv.service?.let { if (it.plan == null) it.id else "plan-" + it.id } ?: "key"

/**
 * Where setup begins. A server that was connected before the app was closed is not asked for again. After a restore it is the one step that
 * is missing: the key of the server the chats run on, or a server when the backup named none.
 */
internal fun firstStep(s: Settings): String = when {
    s.restored -> s.asked.let { if (it.url.isBlank()) "choose" else if (it.ready) "ready" else keyStep(it) }
    s.main.ready -> "ready"
    else -> "welcome"
}

/** The frame of a setup page. The content scrolls by itself, so [foot] stays above the keyboard. */
@Composable
private fun ColumnScope.SetupPage(title: String, onBack: (() -> Unit)?, foot: @Composable ColumnScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    if (onBack != null) Box(Modifier.offset(x = (-12).dp)) { IconBtn(Ic.Back, "Back", onClick = onBack) }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Display(title, 40, modifier = Modifier.semantics { heading() })
        content()
        Spacer(Modifier.height(4.dp))
    }
    foot()
}

/**
 * The first run: one question, the page behind the answer, and what works now. Every way ends on "ready", and nothing but the server has to
 * be set up. [step] is the page, where `plan-` is followed by the id of a service.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SetupScreen(app: AppVm, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val s by app.settings.collectAsStateWithLifecycle()
    var step by rememberSaveable { mutableStateOf(firstStep(s)) }
    // Android may have closed the app on "Welcome back". The backup is not asked for a second time.
    LaunchedEffect(Unit) { if (s.restored && step == "restore") step = firstStep(s) }
    val focus = LocalFocusManager.current
    val signIn by ModelSignIn.status.collectAsStateWithLifecycle()

    fun finish(on: String = s.main.id) { app.prefs.update { it.setUp(on) }; app.refresh(); onDone() }
    /** A server was connected: the chat opens, with one green line about what works. */
    fun connected(id: String) { finish(id) }
    // A server that was connected before the app was closed needs no page either.
    LaunchedEffect(step) { if (step == "ready") finish() }
    /** On from "Welcome back". */
    fun onward() { if (s.asked.ready) finish() else step = firstStep(s) }
    // The chats are back, so there is nothing to welcome to.
    val top = step == "welcome" || s.restored && step == "choose"
    fun back() { focus.clearFocus(); if (s.restored && step == "restore") return onward(); step = when { step == "choose" -> "welcome"; step.startsWith("plan-") -> PLANS; step == "restore" -> "welcome"; else -> "choose" } }
    BackHandler(!top) { back() }
    // Android may have closed the app behind the browser. The sign-in goes on where it was.
    LaunchedEffect(Unit) { ModelSignIn.resume(ctx) }
    LaunchedEffect(signIn) { if ((signIn as? ModelSignIn.Status.Waiting)?.again == true) step = Service.OpenRouter.id }
    val plan by ChatGptSignIn.status.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { ChatGptSignIn.resume(ctx) }
    LaunchedEffect(plan) { if ((plan as? ChatGptSignIn.Status.Waiting)?.again == true) step = Service.ChatGpt.id }

    Column(Modifier.fillMaxSize().background(C.bg).systemBarsPadding().imePadding().padding(horizontal = 24.dp, vertical = 12.dp).wrapContentWidth().widthIn(max = 560.dp)) {
        when {
            step == "welcome" -> {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) {
                    ArchMark(110.dp)
                    Spacer(Modifier.height(24.dp))
                    // As large as the width allows, on one line.
                    BoxWithConstraints {
                        // Measured size by size, because Android enlarges big text less than small text.
                        val ruler = rememberTextMeasurer()
                        val size = remember(constraints.maxWidth, LocalDensity.current) { (104 downTo 24 step 2).firstOrNull { ruler.measure("CABOOSE", T.display(it), maxLines = 1, softWrap = false).size.width <= constraints.maxWidth } ?: 24 }
                        Display("Caboose", size, maxLines = 1)
                    }
                    Spacer(Modifier.height(16.dp))
                    Text("Your assistant on your phone. It gets things done.", style = T.body.copy(fontSize = 19.sp, lineHeight = 26.sp), color = C.text2)
                }
                PrimaryButton("Get started", Modifier.fillMaxWidth()) { step = "choose" }
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    TextAction("I used Caboose before", C.text) { step = "restore" }
                }
            }
            step == "choose" -> {
                var others by rememberSaveable { mutableStateOf(false) }
                SetupPage("Do you have an AI server?", if (top) null else ::back) {
                    Text(if (s.restored) "Your chats are back. Now Caboose needs a server." else "It runs the models that answer you.", style = T.body, color = C.text2)
                    // After a sign-out the server is still known and only needs its key. After a restore there can be others that work.
                    (listOf(s.asked) + if (s.restored) s.servers.filter { it.ready && it.id != s.asked.id } else emptyList()).filter { it.url.isNotBlank() }.forEach { was -> ChoiceCard("Go on with ${was.name}", if (was.ready) "It is connected." else if (was.login.isNotEmpty()) "Sign in again." else "Enter its key again.") { if (was.ready) connected(was.id) else step = keyStep(was) } }
                    FirstRunChoices.main.forEach { c ->
                        ChoiceCard(c.title, c.line, tag = c.tag) {
                            when (c.id) {
                                FirstRunChoices.OPENROUTER -> step = Service.OpenRouter.id
                                FirstRunChoices.ROUNDHOUSE -> step = "roundhouse"
                                else -> step = HOME
                            }
                        }
                    }
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        TextAction(FirstRunChoices.OTHER, C.text) { others = !others }
                    }
                    if (others) FirstRunChoices.other.forEach { c ->
                        ChoiceCard(c.title, c.line) {
                            when (c.id) {
                                FirstRunChoices.CHATGPT -> step = Service.ChatGpt.id
                                FirstRunChoices.PLAN -> step = PLANS
                                FirstRunChoices.EXAMPLE -> step = "example"
                                else -> step = "address"
                            }
                        }
                    }
                }
            }
            step == "example" -> SetupPage("An example", ::back, foot = {
                Spacer(Modifier.height(8.dp)); PrimaryButton("Connect Caboose", Modifier.fillMaxWidth()) { step = "choose" }
            }) { ExampleChat() }
            step == "roundhouse" || step == "address" -> Connect(app, s.asked, if (step == "roundhouse") Ask.Roundhouse else Ask.Address, ::back, ::connected)
            step == "key" -> Connect(app, s.asked, Ask.Key, ::back, ::connected)
            step == HOME -> {
                val f = app.forms.of(HOME, null)
                var others by remember { mutableStateOf(emptyList<String>()) }
                val id = s.placeFor(f.at)
                fun keep() { s.placeFor(f.at).let { if (app.saveServer(f, ServerKey.clean(f.key), it)) { app.forms.close(HOME); connected(it) } } }
                fun find() { focus.clearFocus(); scope.launch {
                    others = f.findHome()
                    if (f.list?.let { ModelProbe.needed(s.named(ModelJob.Chat), s.server(s.placeFor(f.at))?.takeIf { it.url == f.at }, it) } == true) {
                        f.probe(s, s.placeFor(f.at))?.let { f.chat = it }
                    }
                    if (others.isEmpty() && settled(f, s, s.placeFor(f.at)) && f.list?.state != ListState.Names) keep()
                } }
                SetupPage("My own computer", ::back, foot = {
                    Spacer(Modifier.height(8.dp))
                    if (f.list == null || f.found == Checked.Empty) PrimaryButton(if (f.busy) "Looking" else "Connect", Modifier.fillMaxWidth(), enabled = f.url.isNotBlank() && !f.busy) { find() }
                    else PrimaryButton("Continue", Modifier.fillMaxWidth(), enabled = !f.busy && chatReady(f, s, id)) { keep() }
                }) {
                    HomeComputer(f, others) { f.url = it; find() }
                    if (f.list?.let { ServerLogic.asksChat(s.named(ModelJob.Chat), s.server(id)?.takeIf { sv -> sv.url == f.at }, it) && it.state != ListState.Names } == true) AskChatModel(f, ServerKey.clean(f.key))
                }
            }
            step == Service.OpenRouter.id -> SetupPage("Sign in with OpenRouter", ::back) { OpenRouterSignIn { connected(it) } }
            step == Service.ChatGpt.id -> SetupPage("Your ChatGPT plan", ::back) { ChatGptPlan(s.asked.takeIf { it.login.isNotEmpty() && !it.ready }?.id.orEmpty(), onOther = ::back) { connected(it) } }
            step == PLANS -> SetupPage("Your AI plan", ::back) { PlanList { step = "plan-" + it.id } }
            step.startsWith("plan-") -> Service.of(step.removePrefix("plan-"))?.let { sv -> SetupPage(sv.name, ::back) { PlanKey(app, sv) { connected(it) } } }
            step == "ready" -> Box(Modifier)
            else -> Restore(::back, if (s.restored && !s.asked.ready) "Go on" else "Open Caboose", onFresh = { finish() }, onFinish = ::onward)
        }
    }
}

/** Nothing is left to ask or to say about the server, so the next page, which tells what works, can come at once. */
private fun settled(f: ServerForm, s: Settings, id: String = s.main.id): Boolean {
    val list = (f.found as? Checked.Listed)?.list ?: return false
    return (list.state != ListState.Names || f.chat.isNotBlank()) && chatReady(f, s, id)
}

/** Tries each model of a names-only list with one word and keeps the first that answers. */
internal suspend fun ServerForm.probe(s: Settings, id: String): String? {
    val list = list ?: return null
    val sv = ModelServer("", at, key = ServerKey.clean(key)).let { if (foundPaths.isEmpty()) it else it.copy(paths = foundPaths) }
    busy = true; probeCard = null; probeRefused = false; probeNone = false
    return try {
        val run = ModelProbe.first(Rh(sv), ModelProbe.candidates(list), onTry = { m, n, c -> probeCard = ServerLogic.probing(m, n, c) })
        probeCard = null
        if (run.refused) probeRefused = true
        if (run.kept == null && !run.refused) probeNone = true
        run.kept
    } finally { busy = false }
}

/** The id under which setup keeps the server at [url]: its own when it is known already, else that of the server setup is about. */
internal fun Settings.placeFor(url: String): String = servers.firstOrNull { it.isAt(url) }?.id ?: asked.id.ifEmpty { ModelServer.FIRST }

private enum class Ask { Roundhouse, Address, Key }

/** An address and a key, for a Roundhouse, for anything else that was typed, or for [sv] that lost its key. It is saved in the place of [sv], or of the server that has its address already. */
@Composable
private fun ColumnScope.Connect(app: AppVm, sv: ModelServer, ask: Ask, onBack: () -> Unit, onDone: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val s by app.settings.collectAsStateWithLifecycle()
    val roundhouse = ask == Ask.Roundhouse
    val form = SETUP + sv.id
    val f = app.forms.of(form, sv)
    // The forms live outside the screen, so a result from another one is not kept here.
    LaunchedEffect(ask) { f.edited() }
    var nothing by remember { mutableStateOf(false) }
    var help by rememberSaveable { mutableStateOf(false) }
    val id = s.placeFor(f.at)
    fun keep() { s.placeFor(f.at).let { if (app.saveServer(f, ServerKey.clean(f.key), it)) { app.forms.close(form); onDone(it) } } }
    fun connect() { focus.clearFocus(); nothing = false; scope.launch {
        f.check(s, Address.clean(f.url)?.url?.let { s.placeFor(it) })
        val pid = s.placeFor(f.at)
        if (f.list?.let { ModelProbe.needed(s.named(ModelJob.Chat), s.server(pid)?.takeIf { it.url == f.at }, it) } == true) {
            f.probe(s, pid)?.let { f.chat = it }
        }
        if (settled(f, s, pid) && f.list?.state != ListState.Names) keep()
    } }
    SetupPage(when (ask) { Ask.Roundhouse -> "Connect Roundhouse"; Ask.Address -> "Type an address"; Ask.Key -> "Enter your key" }, onBack, foot = {
        Spacer(Modifier.height(8.dp))
        if (f.list == null || f.found == Checked.Empty) PrimaryButton(if (f.busy) "Checking" else "Connect", Modifier.fillMaxWidth(), enabled = f.url.isNotBlank() && !f.busy) { connect() }
        else PrimaryButton("Continue", Modifier.fillMaxWidth(), enabled = !f.busy && chatReady(f, s, id)) { keep() }
    }) {
        Text(if (ask == Ask.Key) (if (s.restored) "Your chats are back. " else "") + "Your server ${sv.name} needs its key again." else if (roundhouse) "Roundhouse runs on your own computers. Caboose needs its address and your key." else FirstRunChoices.ADDRESS_INTRO, style = T.body, color = C.text2)
        if (roundhouse) {
            OutlineButton("Paste address or key", Modifier.fillMaxWidth()) {
                val p = Pasted.of(clipboard(ctx))
                nothing = p.url.isEmpty() && p.key.isEmpty()
                if (!nothing) { f.edited(); if (p.url.isNotEmpty()) f.url = p.url; if (p.key.isNotEmpty()) f.key = p.key; if (f.url.isNotBlank() && f.key.isNotBlank()) connect() }
            }
            if (nothing) CheckCard(ServerLogic.Card(LampTone.Amber, "Nothing to paste", "Copy the address of your Roundhouse, or a key that starts with rh_. Both at once work too."))
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { Stencil("Address", C.text2); Field(f.url, if (roundhouse) "https://roundhouse.example.net" else "https://server.example.net", singleLine = false, mono = true, label = "Server address") { f.url = it.replace("\n", "").replace("\r", ""); f.edited() } }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { Stencil(if (ask == Ask.Address) "Key" else "Your key", C.text2); Field(f.key, when (ask) { Ask.Roundhouse -> "rh_…"; Ask.Address -> "No key"; Ask.Key -> "Paste or type it" }, secret = true, mono = true, label = "Key") { f.key = it; f.edited() }; if (ask == Ask.Address) Text("Only if the server asks for one", style = T.small, color = C.text2) }
        val voices by PhoneVoice.voices.collectAsStateWithLifecycle()
        val ear by PhoneEar.state.collectAsStateWithLifecycle()
        val system by SystemEar.availableFlow.collectAsStateWithLifecycle()
        serverCard(f, voices.isNotEmpty(), ear.can, system)?.let { c -> ProbeOutcome(f, if (f.fault == null && f.found == Checked.NoAnswer && HomeServer.isPhone(f.url)) HomeWords.card(f.found!!, f.url) else c) { connect() } }
        if (f.found == Checked.NoAnswer && f.guessed) OutlineButton("Use http instead", Modifier.fillMaxWidth()) { f.url = Address.http(f.at); connect() }
        if (f.list?.let { ServerLogic.asksChat(s.named(ModelJob.Chat), s.server(id)?.takeIf { it.url == f.at }, it) && it.state != ListState.Names } == true) AskChatModel(f, ServerKey.clean(f.key))
        if (f.test != null && f.list?.state == ListState.Names) CheckCard(ServerLogic.Card(LampTone.Red, "No model answered", f.test.orEmpty()))
        if (ask != Ask.Key) {
            Box(Modifier.offset(x = (-8).dp)) { TextAction(if (help) "Fewer details" else FirstRunChoices.CONNECT_HELP, C.text) { help = !help } }
            if (help) {
                if (roundhouse) Text(buildAnnotatedString { append("The address is the one you open Roundhouse with from another device. To make a key, run "); withStyle(SpanStyle(fontFamily = Mono)) { append("rh keys mint") }; append(" on a computer that runs it.") }, style = T.small, color = C.text2)
                else Text(FirstRunChoices.ADDRESS_HELP, style = T.small, color = C.text2)
            }
        }
        if (f.list == null) Text("The key stays on this phone, locked by Android.", style = T.small, color = C.text2)
    }
}

/** What works now, in the words of the jobs. It claims no more than the server's list does. */
@Composable
fun ReadyContent(app: AppVm) {
    val ctx = LocalContext.current
    val s by app.settings.collectAsStateWithLifecycle()
    val lists by Catalog.lists.collectAsStateWithLifecycle()
    val account by ModelSignIn.account.collectAsStateWithLifecycle()
    val voices by PhoneVoice.voices.collectAsStateWithLifecycle()
    val ear by PhoneEar.state.collectAsStateWithLifecycle()
    val caps = remember(s, lists, voices, ear.can) { Caps.of(s, lists, voices.isNotEmpty(), ear.can) }
    val sv = s.main
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Caboose uses ${ServerLogic.connectedName(s, lists)}.", style = T.body, color = C.text2)
        val acc = account.takeIf { sv.service == Service.OpenRouter }
        if (acc?.free == true) CheckCard(ServerLogic.Card(LampTone.Amber, "No credit on this account yet", "Free models work for a few messages a day. For the others, add credit on the OpenRouter website."))
        if (acc?.free == true) ServicePages.credit(sv.service)?.let { OutlineButton("Add credit", Modifier.fillMaxWidth()) { browse(ctx, it) } }
        Panel {
            Works("Chat", "Model: " + if (s.chatModel == sv.service?.auto) "picked for each message" else ServerLogic.shows(ModelJob.Chat, Jobs.use(s, ModelJob.Chat, lists), lists), true)
            Rule(); Works("Photos you send", if (!caps.vision) "This model cannot see photos." else if (caps.visionKnown) "" else "${sv.name} does not say. Try one.", caps.vision, sure = caps.visionKnown)
            Rule(); Works("Making pictures", if (caps.image) "" else ServerLogic.none(lists[sv.id], ModelJob.Images), caps.image)
            val speech = ServerLogic.speech(caps, lists[sv.id]).let { if (!caps.stt && ear.at == EarState.At.Unfit) "$it ${ear.note}" else it }
            Rule(); Works("Speaking and listening", speech, caps.live && !caps.earToLoad)
        }
        acc?.limit?.let { Text("OpenRouter stops Caboose at ${OpenRouter.dollars(it)}. You can change that on its website.", style = T.small, color = C.text2) }
        Text("You can add another server or change models in Settings.", style = T.small, color = C.text2)
    }
}

/** Today's Ready list as a sheet, behind the green line of the first chat and in Settings. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReadySheet(app: AppVm, onClose: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp).verticalScroll(rememberScrollState())) {
            Display("What works", 32)
            Spacer(Modifier.height(14.dp))
            ReadyContent(app)
        }
    }
}

@Composable
private fun Works(title: String, note: String, yes: Boolean, sure: Boolean = true) = Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 10.dp).semantics(mergeDescendants = true) { }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    if (yes && sure) Image(androidx.compose.ui.graphics.vector.rememberVectorPainter(Ic.Check), "Yes", colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(C.green), modifier = Modifier.size(20.dp))
    else Box(Modifier.size(20.dp).semantics { contentDescription = if (yes) "Maybe" else "No" }, contentAlignment = Alignment.Center) { Box(Modifier.size(12.dp, 2.dp).background(C.text3)) }
    Column(Modifier.weight(1f)) { Text(title, style = T.bold, color = if (yes) C.text else C.text2); if (note.isNotBlank()) Text(note, style = T.small, color = C.text2) }
}

@Composable
private fun ColumnScope.Restore(onBack: () -> Unit, finishLabel: String, onFresh: () -> Unit, onFinish: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var found by remember { mutableStateOf<File?>(null) }
    var pickErr by remember { mutableStateOf("") }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch { runCatching { withContext(Dispatchers.IO) { Backup.readFile(ctx, uri) } }.onSuccess { found = it; pickErr = "" }.onFailure { pickErr = "Could not read that file." } }
    }
    SetupPage("Restore a backup", onBack) {
        val b = found
        if (b == null) {
            val drive by remember { DriveStore.get(ctx) }.view.collectAsStateWithLifecycle()
            val offerDrive = DriveAuth.offered(drive != null)
            Text((if (offerDrive) "Sign in to Google if your backup is in Google Drive, or pick the file if you saved it to a folder." else "Pick the backup file.") + " Your chats, About me and the timetable come back.", style = T.body, color = C.text2)
            if (offerDrive) DriveRestore { found = it; pickErr = "" }
            OutlineButton("Choose backup file", Modifier.fillMaxWidth()) { pick.launch(arrayOf("*/*")) }
            if (pickErr.isNotBlank()) Text(pickErr, style = T.small, color = C.accentText)
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { TextAction("Start fresh instead", C.text, onFresh) }
        } else RestorePanel(b, finishLabel = finishLabel, cancelLabel = "Start fresh instead", onCancel = { b.delete(); found = null; onFresh() }, onFinish = onFinish)
    }
}
