package app.caboose.ui

import androidx.compose.ui.text.style.TextOverflow
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.caboose.data.memWords
import app.caboose.agent.ToolLevels
import app.caboose.agent.ToolNames
import app.caboose.agent.ToolRegistry
import app.caboose.connections.ChatOffer
import app.caboose.connections.ConnRow
import app.caboose.connections.ConnRules
import app.caboose.connections.ConnState
import app.caboose.data.McpServer
import app.caboose.data.Settings
import app.caboose.net.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Composable
private fun tone(t: LampTone): Color = when (t) { LampTone.Green -> C.green; LampTone.Amber -> C.amber; LampTone.Red -> C.accent; LampTone.Grey -> C.text3 }

@Composable
private fun RowActionButton(text: String, onClick: () -> Unit) {
    Box(
        Modifier
            .heightIn(min = 44.dp)
            .clip(PillShape)
            .border(2.dp, C.edge, PillShape)
            .focusRing()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = T.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = C.text)
    }
}
@Composable
internal fun stateTextColor(state: ConnState): Color = when (state) {
    ConnState.On -> C.green
    ConnState.NeedsYou -> C.amberText
    ConnState.NotWorking -> C.accentText
    ConnState.Off, ConnState.SetUp -> C.text3
}

@Composable
fun ConnectionLamp(state: ConnState, checking: Boolean = false) {
    if (checking) {
        Lamp(C.amber, 10.dp, pulse = true)
    } else if (state == ConnState.SetUp) {
        Box(Modifier.size(10.dp).border(2.dp, C.edge, CircleShape))
    } else {
        val c = when (state) {
            ConnState.On -> C.green
            ConnState.NeedsYou -> C.amber
            ConnState.NotWorking -> C.accent
            ConnState.Off, ConnState.SetUp -> C.text3
        }
        Lamp(c, 10.dp)
    }
}

/**
 * Heading for the Tools list. Counts only rows in [ConnState.NeedsYou].
 */
@Composable
fun ConnectionsHeading(needsYou: Int, modifier: Modifier = Modifier) {
    val countText = if (needsYou > 0) ConnRules.heading(needsYou).removePrefix("Connections") else ""
    if (bigText() && countText.isNotEmpty()) {
        Column(modifier.semantics(mergeDescendants = true) { heading() }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("TOOLS", style = T.label, color = C.text)
            Text(
                countText.trimStart(' ', '·'),
                style = T.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
                color = C.amberText,
                maxLines = 1,
                softWrap = false,
            )
        }
    } else {
        Row(
            modifier.semantics(mergeDescendants = true) { heading() },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("TOOLS", style = T.label, color = C.text)
            if (countText.isNotEmpty()) {
                Text(
                    countText,
                    style = T.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
                    color = C.amberText,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

/**
 * Unified row for every connection in the Connections list.
 * At largest text (`bigText()`), the state word sits under the name and the action button under the line.
 */
@Composable
fun ConnectionRow(
    row: ConnRow,
    picked: Boolean = false,
    onClick: () -> Unit,
    onAction: (() -> Unit)? = null,
) {
    val big = bigText()
    val view = LocalView.current
    var prevState by remember(row.id) { mutableStateOf<ConnState?>(null) }
    LaunchedEffect(row.state, row.tag) {
        if (prevState != null && prevState != row.state) {
            view.announceForAccessibility("${row.name}. ${row.tag}. ${row.line}")
        }
        prevState = row.state
    }
    val spoken = "${row.name}. ${row.tag}. ${row.line}."
    val rowMod = Modifier
        .fillMaxWidth()
        .heightIn(min = 56.dp)
        .background(if (picked) C.surface2 else C.bg)
        .focusRing(CardShape)
        .clickable(role = Role.Button, onClick = onClick)
        .padding(vertical = 8.dp)
        .clearAndSetSemantics {
            contentDescription = spoken
            if (row.action != null) {
                customActions = listOf(CustomAccessibilityAction(row.action) { (onAction ?: onClick)(); true })
            }
        }
    val tagColor = stateTextColor(row.state)
    val lineColor = if (row.state == ConnState.NotWorking) C.accentText else C.text2
    val nameStyle = if (row.monoName) T.monoB else T.bold

    if (big) {
        Row(rowMod, verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.padding(top = 6.dp)) { ConnectionLamp(row.state, row.checking) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(row.name, style = nameStyle, color = C.text)
                Text(row.tag, style = T.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = tagColor)
                if (row.line.isNotBlank()) {
                    Text(row.line, style = T.small, color = lineColor, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
                row.action?.let { label ->
                    Spacer(Modifier.height(2.dp))
                    RowActionButton(label, onClick = onAction ?: onClick)
                }
            }
        }
    } else {
        Row(rowMod, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ConnectionLamp(row.state, row.checking)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(row.name, style = nameStyle, color = C.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (row.line.isNotBlank()) {
                    Text(row.line, style = T.small.copy(fontSize = 13.sp), color = lineColor, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
            if (row.action != null) {
                RowActionButton(row.action, onClick = onAction ?: onClick)
            } else {
                Text(row.tag, style = T.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = tagColor)
                Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text3), modifier = Modifier.size(18.dp))
            }
        }
    }
    Rule()
}

/** Pointer card shown at the top of a tool group page (such as Web search or Memory) linking back to Tools. */
@Composable
fun ConnectionPointerCard(
    state: ConnState,
    checking: Boolean = false,
    title: String,
    action: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(C.surface)
            .border(2.dp, C.line, CardShape)
            .focusRing(CardShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ConnectionLamp(state, checking)
        Column(Modifier.weight(1f)) {
            Text(title, style = T.bold, color = C.text)
            Text("Set in Tools", style = T.small, color = C.text2)
        }
        Text(action, style = T.bold, color = C.accentText)
    }
}

/** One quiet suggestion card under the newest assistant answer when a missing ability would have helped. */
@Composable
fun ConnOfferCard(offer: ChatOffer, onAccept: () -> Unit, onDecline: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(C.surface)
            .border(2.dp, C.line, CardShape)
            .padding(14.dp)
            .semantics { contentDescription = "Suggestion. ${offer.line} Actions: ${offer.declineButton}, ${offer.button}." },
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(offer.line, style = T.small, color = C.text2)
        ButtonPair(even = false) {
            OutlineButton(offer.declineButton, Modifier.heightIn(min = 52.dp), onClick = onDecline)
            PrimaryButton(offer.button, onClick = onAccept)
        }
    }
}

/** Tool lists and in-flight checks for the Connections screens. Status itself comes from [McpAuth.statuses]. */
class ConnModel(private val registry: ToolRegistry, private val scope: CoroutineScope) {
    val tools: SnapshotStateMap<Long, List<McpTool>> = mutableStateMapOf()
    val busy: SnapshotStateMap<Long, Boolean> = mutableStateMapOf()

    fun load(sv: McpServer, refresh: Boolean = false) {
        if (busy[sv.id] == true) return
        scope.launch {
            busy[sv.id] = true
            runCatching { registry.mcpTools(sv, refresh) }.onSuccess { tools[sv.id] = it }
            busy[sv.id] = false
        }
    }
}

@Composable
fun ConnectionsSection(
    servers: List<McpServer>, statuses: Map<Long, ServerStatus>, model: ConnModel, mem: Settings,
    onAdd: () -> Unit, onOpen: (McpServer) -> Unit, onMem: () -> Unit,
) {
    HeadingAction(Modifier.padding(top = 20.dp, bottom = 4.dp), heading = { Section("Services") },
        action = if (servers.isNotEmpty()) ({ TextAction("Add", onClick = onAdd) }) else null)
    if (servers.isEmpty()) {
        Text("A service gives Caboose more tools, such as your notes or research papers.", style = T.small, color = C.text2, modifier = Modifier.padding(vertical = 8.dp))
        PrimaryButton("Add a service", Modifier.fillMaxWidth().padding(bottom = 8.dp), onClick = onAdd)
    }
    servers.forEach { sv ->
        val v = ConnectionsLogic.rowView(statuses[sv.id] ?: ServerStatus(McpState.Added), model.tools[sv.id]?.size, model.busy[sv.id] == true)
        val desc = "${sv.name}, ${v.tag.lowercase()}" + (if (v.tag == "READY") ", ${v.line}" else "")
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { onOpen(sv) }.padding(vertical = 6.dp).clearAndSetSemantics { contentDescription = desc },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Lamp(tone(v.tone), 10.dp, pulse = v.pulse)
            Column(Modifier.weight(1f)) {
                Text(sv.name, style = T.monoB, color = C.text)
                Text(ConnectionsLogic.host(sv.url), style = T.small, color = C.text3, maxLines = upTo(1), overflow = TextOverflow.Ellipsis)
                Text(v.line, style = T.small.copy(fontSize = 13.sp), color = if (v.tone == LampTone.Red) C.accentText else C.text2)
            }
            Text(v.tag, style = T.label, color = if (v.tone == LampTone.Green) C.green else if (v.tone == LampTone.Red) C.accentText else if (v.tone == LampTone.Amber) C.amberText else C.text3)
        }
        Rule()
    }
    if (mem.memUrl.isNotBlank()) {
        val (t, line) = if (mem.memOn && mem.memShut != null) LampTone.Red to mem.memWords().orEmpty() else if (mem.memOn) ConnectionsLogic.memLine(app.caboose.mem.MemHub.status.collectAsState().value) else LampTone.Grey to "Turn on in Settings"
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onMem).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Lamp(tone(t), 10.dp)
            Column(Modifier.weight(1f)) { Text("Nowledge Mem", style = T.monoB, color = C.text); Text(line, style = T.small.copy(fontSize = 13.sp), color = C.text2) }
            Text(if (mem.memOn) "ON" else "OFF", style = T.label, color = C.text3)
        }
        Rule()
    }
}

private sealed interface AddStage {
    data object Form : AddStage
    data class Working(val line: String) : AddStage
    data class Confirm(val server: McpServer) : AddStage
    data class NeedsClient(val server: McpServer, val reason: String) : AddStage
    data class Done(val line: String) : AddStage
}

@Composable
fun AddServerScreen(registry: ToolRegistry, model: ConnModel, onClose: () -> Unit, onOpen: (McpServer) -> Unit) {
    val ctx = LocalContext.current
    val dao = remember { app.caboose.data.AppDb.get(ctx).dao() }
    val auth = remember { McpAuth.get(ctx) }
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf("https://") }
    var name by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var header by remember { mutableStateOf("") }
    var advanced by remember { mutableStateOf(false) }
    var clientId by remember { mutableStateOf("") }
    var clientSecret by remember { mutableStateOf("") }
    var stage by remember { mutableStateOf<AddStage>(AddStage.Form) }
    BackHandler(onBack = onClose)

    suspend fun finish(sv: McpServer) {
        registry.forget(sv.id)
        runCatching { registry.mcpTools(sv, refresh = true) }.onSuccess { model.tools[sv.id] = it; onOpen(sv) }
            .onFailure { e -> stage = if ((e as? RhException)?.code == 401) AddStage.Confirm(sv) else AddStage.Done("Cannot connect. " + ConnectionsLogic.why(e.unreached())) }
    }
    suspend fun signIn(sv: McpServer, id: String? = null, secret: String = "") {
        stage = AddStage.Working("Opening sign-in")
        when (val r = auth.begin(sv.url, id, secret)) {
            BeginResult.Launched -> stage = AddStage.Done("Finish signing in in the browser. The service shows READY when you are back.")
            BeginResult.NoAuthRequired -> finish(sv)
            is BeginResult.NeedsClientId -> stage = AddStage.NeedsClient(sv, r.reason)
            is BeginResult.Failed -> stage = AddStage.Done("Sign-in refused. " + r.reason)
        }
    }
    fun start(u: String, n: String, t: String) {
        scope.launch {
            stage = AddStage.Working("Saving")
            val trimmed = u.trim()
            // Tapped before, and perhaps left at the sign-in.
            dao.servers().first().firstOrNull { n.isNotBlank() && it.url == trimmed && it.name == n && t.isBlank() }?.let { finish(it); return@launch }
            val token = try { app.caboose.data.ServerSecret().seal(t.trim()) } catch (e: app.caboose.data.NotStored) { stage = AddStage.Done(e.message.orEmpty()); return@launch }
            val sv = McpServer(name = n.trim().ifBlank { ConnectionsLogic.host(trimmed) }, url = trimmed, token = token)
            val id = dao.insert(sv)
            val saved = sv.copy(id = id)
            stage = AddStage.Working("Checking the address")
            finish(saved)
        }
    }

    Column(Modifier.fillMaxSize().background(C.bg)) {
        val scroll = rememberScrollState()
        ScreenBar("Add a service", calm = true, leading = { IconBtn(Ic.Back, "Back", onClick = onClose) })
        Column(Modifier.weight(1f).imePadding().verticalScroll(scroll).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (val st = stage) {
                AddStage.Form -> {
                    Text("A service gives Caboose more tools, such as your notes or research papers.", style = T.small, color = C.text2)
                    Section("Suggested")
                    ConnectionsLogic.catalogue.forEach { e ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button) { start(e.url, e.name, "") }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) { Text(e.name, style = T.monoB, color = C.text); Text(e.blurb, style = T.small.copy(fontSize = 13.sp), color = C.text2) }
                            Text(e.tag, style = T.bold, color = C.accentText, modifier = Modifier.padding(start = 12.dp))
                        }
                        Rule()
                    }
                    Section("Another one", modifier = Modifier.padding(top = 12.dp))
                    Text("Its website shows the address. It is called MCP there.", style = T.small, color = C.text2)
                    Stencil("Address")
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(Modifier.weight(1f)) { Field(url, "https://host/mcp", mono = true, label = "Address") { url = it } }
                        TextAction("Paste") { clip.getText()?.text?.trim()?.lineSequence()?.firstOrNull()?.takeIf { it.isNotBlank() }?.let { url = it.trim() } }
                    }
                    Stencil("Name (optional)")
                    Field(name, "Taken from the address", label = "Name, optional") { name = it }
                    TextAction(if (advanced) "It needs no key" else "It needs a key", C.text2) { advanced = !advanced }
                    if (advanced) {
                        Text("For a service that gave you a key, also called a token. It stays on this phone.", style = T.small, color = C.text3)
                        Field(token, "Key", secret = true, mono = true) { token = it }
                        Stencil("Header name (optional)")
                        Field(header, "Authorization", mono = true, label = "Header name, optional") { header = it }
                        Text("Leave it empty, unless the service names a header for the key.", style = T.small, color = C.text3)
                        ServerKey.problem(header, token)?.let { Text(it, style = T.small, color = C.accentText) }
                    }
                    PrimaryButton("Add service", Modifier.fillMaxWidth(), enabled = ConnectionsLogic.validUrl(url) && ServerKey.problem(header, token) == null) { start(url, name, ServerKey.store(header, token)) }
                    Text("Nowledge Mem and search services such as Kagi are set up under Tools.", style = T.small.copy(fontSize = 13.sp), color = C.text3)
                }
                is AddStage.Working -> TaskLine(st.line)
                is AddStage.Confirm -> {
                    Display("Sign in to ${st.server.name}", 24, caps = false)
                    Text("${st.server.name} asks you to sign in.", style = T.body, color = C.text, modifier = Told)
                    Text("Address: ${ConnectionsLogic.host(st.server.url)}. You sign in on its own page in your browser. Caboose never sees your password, and the sign-in stays on this phone.", style = T.small, color = C.text2)
                    PrimaryButton("Continue to sign in", Modifier.fillMaxWidth()) { scope.launch { signIn(st.server) } }
                    OutlineButton("Cancel", Modifier.fillMaxWidth(), onClick = onClose)
                }
                is AddStage.NeedsClient -> {
                    Text("${st.server.name} wants to know each app beforehand. Ask whoever runs it for a client id for Caboose. ${st.reason}", style = T.small, color = C.text2, modifier = Told)
                    Field(clientId, "Client id", mono = true) { clientId = it }
                    Field(clientSecret, "Client secret (if it has one)", secret = true, mono = true) { clientSecret = it }
                    PrimaryButton("Continue to sign in", Modifier.fillMaxWidth(), enabled = clientId.isNotBlank()) { scope.launch { signIn(st.server, clientId, clientSecret) } }
                    OutlineButton("Cancel", Modifier.fillMaxWidth(), onClick = onClose)
                }
                is AddStage.Done -> {
                    Text(st.line, style = T.body, color = C.text, modifier = Told)
                    PrimaryButton("Close", Modifier.fillMaxWidth(), onClick = onClose)
                }
            }
        }
    }
}

@Composable
fun ServerDetailScreen(
    server: McpServer, status: ServerStatus, model: ConnModel, registry: ToolRegistry, settings: Settings,
    onBack: () -> Unit, onChange: (McpServer) -> Unit, onSettings: ((Settings) -> Settings) -> Unit, onRemove: () -> Unit,
) {
    val ctx = LocalContext.current
    val auth = remember { McpAuth.get(ctx) }
    val scope = rememberCoroutineScope()
    val tools = model.tools[server.id]
    var confirm by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    BackHandler(onBack = onBack)
    LaunchedEffect(server.id, status.state) { if (tools == null && server.enabled && status.state != McpState.NeedsSignIn) model.load(server) }
    val signedIn = remember(server.url, status.state) { server.token.isBlank() && auth.signedIn(server.url) }
    val v = ConnectionsLogic.rowView(status, tools?.size, model.busy[server.id] == true)
    var began by remember(server.id) { mutableStateOf<BeginResult?>(null) }
    var clientId by remember(server.id) { mutableStateOf("") }
    var clientSecret by remember(server.id) { mutableStateOf("") }
    fun signIn(id: String? = null, secret: String = "") { scope.launch { began = null; began = auth.begin(server.url, id, secret); if (began == BeginResult.NoAuthRequired) model.load(server, refresh = true) } }
    val names = tools.orEmpty().map { ToolLevels.toolName(server.name, it.name) }
    val all = ToolLevels.uniform(settings, names, server.permission)

    Column(Modifier.fillMaxSize().background(C.bg)) {
        ScreenBar(server.name, calm = true, leading = { IconBtn(Ic.Back, "Back", onClick = onBack) }) {
            CabooseSwitch(server.enabled, "${server.name} on") { on -> onChange(server.copy(enabled = on)) }
            Spacer(Modifier.width(8.dp))
        }
        Column(Modifier.weight(1f).imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.clearAndSetSemantics { contentDescription = "${server.name}, ${v.tag.lowercase()}, ${v.line}" }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Lamp(tone(v.tone), 10.dp, pulse = v.pulse); Text(v.tag, style = T.label, color = C.text); Text(v.line, style = T.small, color = C.text2)
            }
            Text(ConnectionsLogic.host(server.url), style = T.mono, color = C.text3)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextAction(if (status.state == McpState.NeedsSignIn && signedIn) "Try again" else "Look for new tools", C.text2) { model.load(server, refresh = true) }
                if (status.state == McpState.NeedsSignIn) TextAction(if (v.line.contains("expired")) "Sign in again" else "Sign in") { signIn() }
                else if (signedIn) TextAction("Sign out", C.accentText) { scope.launch { auth.signOut(server); auth.report(server.url, NeedsSignInException()); registry.forget(server.id); model.tools.remove(server.id) } }
            }
            val open = began.takeIf { status.state == McpState.NeedsSignIn || status.state == McpState.Failed }
            ConnectionsLogic.signInLine(open)?.let { Text(it, style = T.small, color = if (open is BeginResult.Failed) C.accentText else C.text2) }
            if (open is BeginResult.NeedsClientId) {
                Field(clientId, "Client id", mono = true) { clientId = it }
                Field(clientSecret, "Client secret (if it has one)", secret = true, mono = true) { clientSecret = it }
                PrimaryButton("Continue to sign in", Modifier.fillMaxWidth(), enabled = clientId.isNotBlank()) { signIn(clientId, clientSecret) }
            }
            Rule()
            // Nothing to set until there are tools. A server that is off can still be turned back on here.
            if (names.isNotEmpty() || server.permission == "off") Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
                Section("All tools")
                LevelPicker(all, maxOf(names.size, 2)) { l ->
                    if (l == "off") onChange(server.copy(permission = "off")) else { if (server.permission == "off") onChange(server.copy(permission = "ask")); onSettings { ToolLevels.setAll(it, names, l) } }
                }
            }
            if (tools != null && tools.isEmpty()) Text("This service has no tools.", style = T.small, color = C.text2)
            if (names.isNotEmpty()) EachTool {
                if ((tools?.size ?: 0) > 12) Field(query, "Search tools") { query = it }
                tools.orEmpty().filter { query.isBlank() || it.name.contains(query, true) || ToolNames.plain("${server.name}/${it.name}").contains(query, true) || it.description.contains(query, true) }.forEach { t ->
                    val n = ToolLevels.toolName(server.name, t.name)
                    val lv = ToolLevels.level(settings, n, server.permission)
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(ToolNames.plain("${server.name}/${t.name}"), style = T.bold, color = C.text)
                            Text(t.name, style = T.mono.copy(fontSize = 12.sp), color = C.text3)
                            Text(t.description.lineSequence().firstOrNull().orEmpty().take(90), style = T.small.copy(fontSize = 13.sp), color = C.text3, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (t.destructive) Text("CHANGES DATA", style = T.label, color = C.accentText)
                        }
                        PermTag(lv) { onSettings { ToolLevels.set(it, n, ToolLevels.next(lv)) } }
                    }
                    Rule()
                }
            }
            Text("Sign-ins and keys stay on this phone, locked. A sign-in is never in a backup. A key you pasted is only in a backup with a password.", style = T.small, color = C.text3, modifier = Modifier.padding(top = 12.dp))
            TextAction("Remove service", C.accentText) { confirm = true }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, containerColor = C.surface,
        title = { Text("Remove ${server.name} and its sign-in from this phone?", style = T.bold, color = C.text) },
        confirmButton = { TextAction("Remove", C.accentText) { confirm = false; onRemove() } },
        dismissButton = { TextAction("Cancel", C.text2) { confirm = false } })
}
