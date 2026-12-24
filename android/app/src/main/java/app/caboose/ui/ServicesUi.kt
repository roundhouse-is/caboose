package app.caboose.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.net.ServerKey
import app.caboose.agent.Catalog
import app.caboose.agent.Jobs
import app.caboose.agent.ListState
import app.caboose.data.Address
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.net.ChatGptAccounts
import app.caboose.net.ChatGpt
import app.caboose.net.ChatGptSignIn
import app.caboose.net.Checked
import app.caboose.net.HomeServer
import app.caboose.net.ModelSignIn
import app.caboose.net.OpenRouter
import app.caboose.net.Rh
import app.caboose.net.Service
import app.caboose.net.ServicePages
import app.caboose.speech.PhoneEar
import app.caboose.speech.PhoneVoice
import app.caboose.speech.SystemEar
import kotlinx.coroutines.launch
import java.util.UUID

/** The pages that lead to a server without typing one: a sign-in, a plan with a key, the computer at home. Setup and Settings both use them. */

/** Settings opens these under the route of a server: `service-` and then "plans" or the id of a service. */
const val SERVICE_PAGE = "service-"
const val PLANS = "plans"
const val HOME = "home"

/** Read once, on the tap that asks for it. */
internal fun clipboard(ctx: Context): String = runCatching { ctx.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString() }.getOrNull().orEmpty()

/** What somebody copied from a message or a terminal, taken apart: the address and the key, either may be missing. */
data class Pasted(val url: String, val key: String) {
    companion object {
        private val ends = charArrayOf(',', ';', '"', '\'', '<', '>', '(', ')', '`')
        fun of(text: String): Pasted {
            val words = text.trim().split(Regex("\\s+")).map { ServerKey.clean(it).trim(*ends) }.filter { it.isNotEmpty() }
            val url = words.firstOrNull { it.startsWith("http://", true) || it.startsWith("https://", true) }
            val key = words.firstOrNull { it.startsWith("rh_") && it.length > 10 }
            return Pasted(url ?: words.singleOrNull()?.takeIf { key == null && it.length < 100 && ('.' in it || ':' in it) && Address.clean(it) != null }.orEmpty(), key.orEmpty())
        }
    }
}

/** A way in, as large as its neighbours. [tag] is for the one that is recommended. */
@Composable
fun ChoiceCard(title: String, line: String, tag: String = "", onClick: () -> Unit) =
    Panel(Modifier.focusRing(CardShape).clickable(role = Role.Button, onClick = onClick).semantics(mergeDescendants = true) { }, border = if (tag.isEmpty()) C.edge else C.accent) {
        Row(Modifier.padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                if (tag.isNotEmpty()) Stencil(tag, C.accentText)
                Text(title, style = T.bold, color = C.text)
                Text(line, style = T.small, color = C.text2)
            }
            Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text3), modifier = Modifier.size(18.dp))
        }
    }

/** Short statements under a heading, one mark each. */
@Composable
private fun Facts(title: String, lines: List<String>) = Panel {
    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Stencil(title, C.text2)
        lines.forEach { Text(it, style = T.small, color = C.text) }
    }
}

/** Numbered, because the person leaves the app between two of them. */
@Composable
internal fun Step(n: Int, title: String, content: @Composable ColumnScope.() -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Box(Modifier.defaultMinSize(28.dp, 28.dp).border(2.dp, C.text, CircleShape), contentAlignment = Alignment.Center) { Text("$n", style = T.small, color = C.text) }
    Column(Modifier.weight(1f).padding(top = 3.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { Text(title, style = T.bold, color = C.text); content() }
}

/** OpenRouter: what it costs and who gets the messages, then the browser, then back. [onDone] gets the id of the server. */
@Composable
fun ColumnScope.OpenRouterSignIn(onDone: (String) -> Unit) {
    val ctx = LocalContext.current
    val st by ModelSignIn.status.collectAsStateWithLifecycle()
    var limit by rememberSaveable { mutableIntStateOf(OpenRouter.LIMIT) }
    var typed by remember { mutableStateOf("") }
    var bad by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    LaunchedEffect(Unit) { ModelSignIn.resume(ctx) }
    LaunchedEffect(st) { (st as? ModelSignIn.Status.Done)?.let { ModelSignIn.reset(); onDone(it.server) } }
    fun hand(text: String) { focus.clearFocus(); typed = ""; bad = !ModelSignIn.paste(ctx, text) }
    when (val now = st) {
        is ModelSignIn.Status.Waiting -> {
            LaunchedEffect(now.limit) { limit = now.limit }
            if (now.again) CheckCard(ServerLogic.Card(LampTone.Amber, "Caboose was closed while you signed in", "Open the page again and agree once more."))
            if (now.code || !now.again) Text(if (now.code) "When you have agreed, OpenRouter shows a code. Copy it, come back and paste it here." else "OpenRouter is open in your browser. When you have agreed there, this page goes on by itself.", style = T.body, color = C.text2)
            if (now.code) {
                PrimaryButton("Paste code", Modifier.fillMaxWidth()) { hand(clipboard(ctx)) }
                Field(typed, "Or type it here", mono = true, secret = true, label = "Code from OpenRouter") { typed = it; bad = false }
                if (typed.isNotBlank()) OutlineButton("Use this code", Modifier.fillMaxWidth()) { hand(typed) }
                if (bad) CheckCard(ServerLogic.Card(LampTone.Red, "That does not look like a code", "Copy it again on OpenRouter's page."))
                Text("The code works once and for ten minutes.", style = T.small, color = C.text2)
            }
            OutlineButton("Open the page again", Modifier.fillMaxWidth()) { ModelSignIn.begin(ctx, limit, now.code) }
            if (!now.code) TextAction("It does not come back") { ModelSignIn.begin(ctx, limit, code = true) }
            TextAction("Cancel", C.text2) { ModelSignIn.cancel(ctx) }
        }
        ModelSignIn.Status.Working, is ModelSignIn.Status.Done -> CheckCard(ServerLogic.Card(LampTone.Amber, "Signing in", "Fetching your key and the list of models."))
        else -> {
            if (now is ModelSignIn.Status.Failed) CheckCard(ServerLogic.Card(LampTone.Amber, now.title, now.line))
            Text("OpenRouter is a company that passes your messages to many AI models. You use your own account there.", style = T.body, color = C.text2)
            Facts("What it costs", listOf("You pay OpenRouter for what you use. Caboose takes nothing.", "One message can take several requests. Caboose shows what an answer cost when OpenRouter says so."))
            Stencil("Stop Caboose at", C.text2)
            Segmented(OpenRouter.LIMITS.map { "$$it" }, "$$limit") { limit = it.removePrefix("$").toInt() }
            Text("This fills in the limit on OpenRouter's page. You can change it there, also later.", style = T.small, color = C.text2)
            Facts("What leaves the phone", listOf("Your messages, photos and what Caboose looks up for you go to OpenRouter and to the company that runs the model.", "Settings in your OpenRouter account decide whether these companies may learn from them.", "Your saved chats, your memory and the key stay on this phone."))
            PrimaryButton(if (now is ModelSignIn.Status.Failed) "Try again" else "Agree and go to OpenRouter", Modifier.fillMaxWidth()) { ModelSignIn.begin(ctx, limit) }
        }
    }
}

/** The page for a ChatGPT sign-in. With [server] it is for that row of Settings, else for a new one. */
internal fun chatGptPage(server: String = "") = SERVICE_PAGE + Service.ChatGpt.id + if (server.isEmpty()) "" else ":$server"

/** ChatGPT: what it uses and who gets the messages, then the browser, then back. [server] is the row it is for, blank for a new one. [onOther] leads to the other ways. [onDone] gets the id of the server. */
@Composable
fun ColumnScope.ChatGptPlan(server: String, onOther: () -> Unit, onDone: (String) -> Unit) {
    val ctx = LocalContext.current
    val st by ChatGptSignIn.status.collectAsStateWithLifecycle()
    val all by ChatGptAccounts.here.all.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { ChatGptSignIn.resume(ctx) }
    LaunchedEffect(st) { (st as? ChatGptSignIn.Status.Done)?.takeIf { !it.first }?.let { ChatGptSignIn.reset(); onDone(it.server) } }
    // What ended is no news the next time. Turning the phone is not leaving.
    DisposableEffect(Unit) { onDispose { if ((ctx as? android.app.Activity)?.isChangingConfigurations != true && (st is ChatGptSignIn.Status.Failed || st is ChatGptSignIn.Status.NoPlan)) ChatGptSignIn.reset() } }
    when (val now = st) {
        is ChatGptSignIn.Status.Waiting -> {
            if (now.again) CheckCard(ServerLogic.Card(LampTone.Amber, "Caboose was closed while you signed in", "Open the page again and agree once more."))
            else Text("ChatGPT is open in your browser. When you have agreed there, this page goes on by itself.", style = T.body, color = C.text2)
            OutlineButton("Open the page again", Modifier.fillMaxWidth()) { ChatGptSignIn.begin(ctx, now.client, now.server) }
            TextAction("Cancel", C.text2) { ChatGptSignIn.cancel(ctx) }
        }
        ChatGptSignIn.Status.Working -> CheckCard(ServerLogic.Card(LampTone.Amber, "Signing in", "Checking the answer and fetching the list of models."))
        is ChatGptSignIn.Status.Done -> {
            CheckCard(ServerLogic.Card(LampTone.Green, "You're using your ChatGPT plan", "What ChatGPT answers in Caboose counts as use of your plan. You can see and limit it in your ChatGPT settings, under Usage."))
            PrimaryButton("Got it", Modifier.fillMaxWidth()) { ChatGptSignIn.reset(); onDone(now.server) }
        }
        is ChatGptSignIn.Status.NoPlan -> {
            CheckCard(ServerLogic.Card(LampTone.Amber, "Signed in, but your plan is not in use", "Caboose may not use your plan yet, so it cannot answer. ${ChatGpt.NEEDS_PLAN} If you have one of them, continue with ChatGPT and allow it there."))
            PrimaryButton(CONTINUE, Modifier.fillMaxWidth()) { ChatGptSignIn.begin(ctx, now.client, server, consent = true) }
            TextAction(OTHER_WAY, onClick = onOther)
        }
        else -> {
            // Who comes back from a failed try has read the rest, and needs the way on without scrolling.
            if (now is ChatGptSignIn.Status.Failed) CheckCard(ServerLogic.Card(LampTone.Amber, ModelSignIn.NOT_SIGNED_IN, now.line, now.fine))
            else {
                Text(ChatGpt.NEEDS_PLAN, style = T.bold, color = C.text)
                Text("It answers chats and can look at photos. It makes no pictures and has no voice for Caboose.", style = T.body, color = C.text2)
                Facts("What it costs", listOf("Caboose takes nothing. What you ask here counts as use of your ChatGPT plan.", "One message can take several requests. ChatGPT shows what Caboose used, and you can set a limit for it there."))
                Facts("What leaves the phone", listOf("Your messages, photos and what Caboose looks up for you go to OpenAI, which runs the models.", "Caboose asks OpenAI not to store the answers. OpenAI's terms decide what else it keeps and what it may learn from.", "Caboose sees your name and email address at ChatGPT, not your chats there. It keeps the address on this phone, to show which account you use.", "Your saved chats, your memory and the sign-in stay on this phone."))
            }
            // The account of this row, or those that are known and have no row.
            val mine = ChatGptAccounts.here.of(server)
            val known = if (mine != null) listOf(mine) else all.filter { it.server.isEmpty() && !it.leaving && !it.gone }
            known.forEach { a ->
                if (a.email.isNotEmpty()) Text("Account: ${a.email}", style = T.small, color = C.text)
                PrimaryButton(CONTINUE, Modifier.fillMaxWidth()) { ChatGptSignIn.begin(ctx, a.client, server, consent = a.signedIn && !a.mayChat) }
            }
            if (known.isEmpty()) PrimaryButton(CONTINUE, Modifier.fillMaxWidth()) { ChatGptSignIn.begin(ctx, "", server) }
            else OutlineButton("Use another account", Modifier.fillMaxWidth()) { ChatGptSignIn.begin(ctx, "", server) }
            TextAction(OTHER_WAY, onClick = onOther)
        }
    }
}

internal const val CONTINUE = "Continue with ChatGPT"
private const val OTHER_WAY = "Choose another way"
/** The line under [CONTINUE] where it is one of several ways. */
internal const val PLAN_ROW = "Needs ChatGPT Plus or Pro, not the free plan. For chats and photos."
internal const val MANAGE = "Manage usage"
/** The place OpenAI asks every app to name while a plan is in use. */
internal fun manageUsage(ctx: Context) { ServicePages.usage()?.let { browse(ctx, it) } }

/** Says over the composer whose plan is used, and where to look after it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlanLine() {
    val ctx = LocalContext.current
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.Center) {
        Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) { Text("Using ChatGPT plan", style = T.small, color = C.text2) }
        TextAction(MANAGE) { manageUsage(ctx) }
    }
}

/** After a sign-out that only this phone knows of. */
@Composable
fun SignOutUnsure() {
    val on by ChatGptSignIn.unsure.collectAsStateWithLifecycle()
    if (on) AlertDialog(onDismissRequest = { ChatGptSignIn.unsure.value = false }, containerColor = C.surface, title = { Text("Signed out on this phone", style = T.bold, color = C.text) },
        text = { Text("ChatGPT did not confirm it. To be sure, open your settings in ChatGPT and disconnect Caboose there.", style = T.small, color = C.text2) },
        confirmButton = { TextAction("Got it") { ChatGptSignIn.unsure.value = false } })
}

@Composable
fun PlanList(onPick: (Service) -> Unit) {
    Text("These services give you a key for other apps. Caboose takes you to the right page, you copy the key and paste it here.", style = T.body, color = C.text2)
    Service.plans.forEach { p -> ChoiceCard(p.name, p.plan!!.cost.first(), onClick = { onPick(p) }) }
}

/** A service with a key to fetch: what it costs, its page, paste, check. [onDone] gets the id of the server. */
@Composable
fun ColumnScope.PlanKey(app: AppVm, sv: Service, onDone: (String) -> Unit) {
    val plan = sv.plan ?: return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val s by app.settings.collectAsStateWithLifecycle()
    val f = app.forms.of(SERVICE_PAGE + sv.id, null)
    var agreed by rememberSaveable(sv.id) { mutableStateOf(false) }
    val page = ServicePages.keys(sv)
    val was = s.servers.firstOrNull { it.isAt(sv.api) }
    // A server that keeps its place needs no new model, and neither does one that has a word for "pick one for me".
    fun asks() = !s.onboarded && f.list?.let { l -> l.state != ListState.Names && ServerLogic.asksChat(sv.auto.ifEmpty { s.named(ModelJob.Chat) }, was, l) } == true
    fun check(key: String) {
        focus.clearFocus(); f.edited(); f.key = ServerKey.clean(key); f.at = sv.api
        scope.launch { f.busy = true
            try {
                f.found = Rh(ModelServer("", sv.api, key = f.key)).look().also { if (it == Checked.Refused) f.key = "" }
                if (f.list?.let { ModelProbe.needed(sv.auto.ifEmpty { s.named(ModelJob.Chat) }, was, it) } == true) {
                    f.probe(s, UUID.randomUUID().toString().take(8))?.let { f.chat = it }
                }
            } finally { f.busy = false }
        }
    }
    fun keep() {
        val list = f.list ?: return
        val why = app.prefs.save { it.signedIn(sv.api, f.key, sv.name, UUID.randomUUID().toString().take(8), f.chat.ifBlank { if (sv.auto.isNotEmpty() && list.models.any { m -> m.id == sv.auto }) sv.auto else "" }) }
        if (why != null) { f.fault = ServerLogic.notSaved(why); return }
        val id = app.prefs.value.servers.first { it.isAt(sv.api) }.id
        // After a restore the model that came back stays, unless another one had to be picked.
        if (s.restored && f.chat.isNotBlank()) app.prefs.update { it.choose(ModelJob.Chat, f.chat, id) }
        app.learned(id, sv.api, list); app.forms.close(SERVICE_PAGE + sv.id); onDone(id)
    }
    if (!agreed) {
        Facts("What it costs", plan.cost)
        Facts("What leaves the phone", plan.data + "Your saved chats, your memory and the key stay on this phone.")
        PrimaryButton(if (page != null) "Agree and open ${plan.site}" else "Agree and go on", Modifier.fillMaxWidth()) { agreed = true; page?.let { browse(ctx, it) } }
        return
    }
    Step(1, "Make a key") {
        Text(if (page != null) "On ${plan.site}, sign in and make a new key, under ${plan.way}. Then copy it." else "In your browser, open ${plan.site} and sign in. Go to ${plan.way}. Make a new key, then copy it.", style = T.small, color = C.text2)
        if (page != null) OutlineButton("Open ${plan.site}", Modifier.fillMaxWidth()) { browse(ctx, page) }
    }
    Step(2, "Bring it here") {
        Text("A key works like a password. Caboose keeps it sealed on this phone.", style = T.small, color = C.text2)
        val holds = f.found == null && f.key.isNotEmpty() && !f.busy
        PrimaryButton(if (f.busy) "Checking" else "Paste key", Modifier.fillMaxWidth(), enabled = !f.busy) { f.edited(); val t = ServerKey.clean(clipboard(ctx)); if (looksLikeKey(t)) check(t) else { f.key = ""; f.test = NO_KEY } }
        Field(f.key, "Or type it here", secret = true, mono = true, label = "Key") { f.edited(); f.key = it }
        if (holds) OutlineButton("Check this key", Modifier.fillMaxWidth()) { check(f.key) }
    }
    if (f.test == NO_KEY) CheckCard(ServerLogic.Card(LampTone.Red, "That does not look like a key", "Copy it again at ${plan.site}."))
    f.fault?.let { CheckCard(it) } ?: f.found?.let { c ->
        CheckCard(when (c) {
            Checked.Refused, Checked.NeedsKey -> ServerLogic.Card(LampTone.Red, "${sv.name} refused this key", "It may be incomplete, or it was deleted there. Make a new one and paste it.")
            is Checked.NotAllowed -> ServerLogic.card(c).let { if (c.key) it.copy(title = "${sv.name} refused this key") else it }
            Checked.NoPlan -> ServerLogic.Card(LampTone.Red, "This key has no ${sv.name} plan", "Make the key in the workspace that has the plan, then paste it.")
            Checked.NoAnswer, Checked.NoName -> ServerLogic.Card(LampTone.Red, "Cannot reach ${sv.name}", "Check the connection, then try again.")
            is Checked.Listed -> c.list.models.count { m -> ModelJob.entries.any { it.kind == m.modality } }.let { n -> ServerLogic.Card(LampTone.Green, "The key works", if (n == 1) "It opens 1 model." else "It opens $n models.") }
            else -> serverCard(f) ?: ServerLogic.card(c)
        })
    }
    if (f.list != null) {
        if (asks()) AskChatModel(f, f.key)
        PrimaryButton("Continue", Modifier.fillMaxWidth(), enabled = !f.busy && (!asks() || f.chat.isNotBlank())) { keep() }
    }
}

private const val NO_KEY = "no-key"
/** One word of the length keys have, and not an address. */
internal fun looksLikeKey(t: String) = t.length in 16..512 && t.none { it.isWhitespace() } && "://" !in t

internal fun browse(ctx: Context, url: String) { runCatching { androidx.browser.customtabs.CustomTabsIntent.Builder().build().launchUrl(ctx, android.net.Uri.parse(url)) } }

/** How a program on a computer is opened to the phone, in the words of that program. */
private enum class HomeGuide(val label: String, val how: String, val command: String = "", val also: String = "") {
    Lemonade("Lemonade", "On that computer, run:", "lemonade config set host=0.0.0.0", "It counts at once and stays."),
    Ollama("Ollama", "In the Ollama app, open Settings and turn on \"Expose Ollama to the network\".", also = "Without the app, start it with OLLAMA_HOST=0.0.0.0:11434."),
    LmStudio("LM Studio", "Open Developer, then Server Settings, and turn on \"Serve on Local Network\".", also = "The server there must be running. Without the app, run lms server start --bind 0.0.0.0."),
    Other("Another", "Start its server so that other devices can reach it. Many programs call this host 0.0.0.0.", also = "If Caboose does not find it, add its port to the address, such as 192.168.1.20:9000."),
}

/** The page for a computer at home: let the phone in, its address, connect. [f] then holds the server that was found, and the caller saves it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColumnScope.HomeComputer(f: ServerForm, others: List<String>, onOther: (String) -> Unit) {
    var program by rememberSaveable { mutableStateOf(HomeGuide.Lemonade) }
    var tapped by remember { mutableStateOf("") }
    if (f.list == null) OnWifi(!f.busy) { tapped = it; onOther(it) }
    val voices by PhoneVoice.voices.collectAsStateWithLifecycle()
    val ear by PhoneEar.state.collectAsStateWithLifecycle()
    val system by SystemEar.availableFlow.collectAsStateWithLifecycle()
    val card = @Composable { f.fault?.let { CheckCard(it) } ?: f.found?.let { CheckCard(HomeWords.card(it, f.url, f.program, voices.isNotEmpty(), ear.can, system)) } }
    // Who tapped up there would not see it at the end of the page.
    val above = f.list == null && tapped.isNotEmpty() && tapped == f.url
    if (above) card()
    Step(1, "Let the phone in") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { HomeGuide.entries.forEach { p -> Chip(p.label, p == program) { program = p } } }
        Text(program.how, style = T.body, color = C.text)
        if (program.command.isNotEmpty()) SelectionContainer { Text(program.command, style = T.mono, color = C.text, modifier = Modifier.fillMaxWidth().background(C.surface2, androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).padding(12.dp)) }
        if (program.also.isNotEmpty()) Text(program.also, style = T.small, color = C.text2)
        Text("Anyone on your Wi-Fi can then use it.", style = T.small, color = C.text)
    }
    Step(2, "Type its address") {
        Field(f.url, "192.168.1.20", mono = true, label = "Address of the computer") { f.url = it; f.edited() }
        Text("It is in the network settings of that computer. The phone must be on the same Wi-Fi. Caboose tries the usual ports.", style = T.small, color = C.text2)
        if (f.found == Checked.NeedsKey || f.found?.keyRefused == true || f.key.isNotEmpty()) Field(f.key, "Key", secret = true, mono = true, label = "Key") { f.key = it; f.found = null }
    }
    if (!above) card()
    others.forEach { o -> TextAction("Use ${o.substringAfter("://")} instead") { onOther(o) } }
}

/** Looks for the server on the typed computer and leaves what it found in this form. Returns further servers on the same computer. */
suspend fun ServerForm.findHome(): List<String> {
    edited()
    // A computer that asks for no key would take it, and every later request would fail.
    if (!ServerKey.fits(ServerKey.clean(key))) { found = Checked.BadKey; return emptyList() }
    busy = true
    return try {
        val r = HomeServer.find(url, ServerKey.clean(key))
        at = r.url; found = r.found; program = r.program
        if (list != null || found == Checked.NeedsKey || found?.keyRefused == true) url = r.url
        r.others
    } finally { busy = false }
}

/** Says which jobs a new server may take over. Nothing moves without a tick, except a job that nobody does yet. */
@Composable
fun ColumnScope.UseFor(app: AppVm, id: String, onDone: () -> Unit) {
    val s by app.settings.collectAsStateWithLifecycle()
    val lists by Catalog.lists.collectAsStateWithLifecycle()
    val sv = s.server(id) ?: return
    val list = lists[id]
    val jobs = ModelJob.entries.filter { it != ModelJob.Second && it != ModelJob.Live && ServerLogic.can(sv, list, it) && ServerLogic.modelOn(s.copy(jobs = emptyMap()), sv, list, it) != null }
    /** Blank while nobody chose, so what the app takes by itself is never kept as a choice. */
    fun pick(j: ModelJob) = ServerLogic.modelOn(s.copy(jobs = emptyMap()), sv, list, j)!!
    fun model(j: ModelJob) = pick(j).ifEmpty { list?.let { Jobs.usual(j, it) } ?: j.usual }.let { list?.title(it) ?: it }
    val picks = remember(id) { mutableStateMapOf<ModelJob, Boolean>().apply { jobs.forEach { put(it, Jobs.use(s, it, lists) == null || s.of(it).id == id) } } }
    Text("${sv.name} is added. What should it do? The rest stays where it is, and you can change this in Settings at any time.", style = T.body, color = C.text2)
    if (jobs.isEmpty()) Text("Pick its model for each job in Settings, under Models.", style = T.body, color = C.text)
    else Panel { jobs.forEachIndexed { i, j -> if (i > 0) Rule(); TickRow(j, if (picks[j] == true) "" else null, model(j), ServerLogic.now(s, j, lists)) { picks[j] = it } } }
    PrimaryButton("Done", Modifier.fillMaxWidth()) {
        app.prefs.update { w -> jobs.filter { picks[it] == true && w.of(it).id != id }.fold(w) { n, j -> n.choose(j, pick(j), id) } }
        onDone()
    }
}

/** The same pages, opened from Settings. */
@Composable
fun ServiceScreen(app: AppVm, page: String, onBack: () -> Unit, onOpen: (String) -> Unit) {
    if (page == HOME) {
        var found by rememberSaveable { mutableStateOf(false) }
        if (found) AddServerScreen(app, ADD_SERVER, onBack, onOpen) else ServerPage("My own computer", onBack) { AddHome(app) { found = true } }
        return
    }
    var done by rememberSaveable { mutableStateOf("") }
    val sv = Service.of(page.substringBefore(':'))
    val row = page.substringAfter(':', "")
    // With a new key for a server that is there, everything is as before.
    val known = rememberSaveable { row.isNotEmpty() || sv != null && sv != Service.ChatGpt && app.prefs.value.servers.any { it.isAt(sv.api) } }
    fun end(id: String) { if (known) onBack() else done = id }
    ServerPage(when { done.isNotEmpty() -> "Use it for"; sv == null -> "Your AI plan"; else -> sv.name }, onBack) {
        when {
            done.isNotEmpty() -> UseFor(app, done, onBack)
            sv == null -> PlanList { onOpen(SERVICE_PAGE + it.id) }
            sv == Service.OpenRouter -> OpenRouterSignIn(::end)
            sv == Service.ChatGpt -> ChatGptPlan(row, onOther = { onOpen(ADD_SERVER) }, onDone = ::end)
            else -> PlanKey(app, sv, ::end)
        }
    }
}
