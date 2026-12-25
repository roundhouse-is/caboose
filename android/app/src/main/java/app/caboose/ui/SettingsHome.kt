package app.caboose.ui

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.agent.Catalog
import app.caboose.agent.SearchHub
import app.caboose.automation.ScreenLane
import app.caboose.calls.CallLane
import app.caboose.computer.ComputerPageWords
import app.caboose.computer.ComputerSwitch
import app.caboose.connections.ConnRules
import app.caboose.connections.ConnSnapshot
import app.caboose.data.*
import app.caboose.drive.DriveStore
import app.caboose.drive.trouble
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.HealthWords
import app.caboose.mail.MailHub
import app.caboose.mem.MemHub
import app.caboose.mem.MemStatus
import app.caboose.messages.canListen
import app.caboose.messages.openMessages
import app.caboose.net.McpAuth
import app.caboose.scan.ScanWords
import app.caboose.skills.SkillPrefs
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*

private fun startPage(start: String): String = when (start) {
    "" -> ""
    "Models", "Server" -> "server"
    "Connections", "Tools" -> "connections"
    "What Caboose may do" -> "may-do"
    "More" -> "more"
    "Backup" -> "section:Backup"
    "Lock" -> "section:${HealthWords.LOCK_SECTION}"
    "Scanning", ScanWords.SECTION -> "section:${ScanWords.SECTION}"
    "Suggestions" -> "section:Suggestions"
    "Skills" -> "skills"
    News.TITLE -> "whats-new"
    "Your instructions" -> "section:Your instructions"
    "Voice" -> "section:Voice"
    "Look" -> "section:Look"
    "About" -> "section:About"
    else -> if (start.startsWith("section:")) start else "section:$start"
}

private fun topPage(id: String): String = when (id) {
    "server" -> "server"
    "connections" -> "connections"
    "may-do" -> "may-do"
    "more" -> "more"
    "instructions" -> "section:Your instructions"
    "voice" -> "section:Voice"
    "look" -> "section:Look"
    "backup" -> "section:Backup"
    "lock" -> "section:${HealthWords.LOCK_SECTION}"
    else -> id
}

@Composable
private fun SettingsEntryRow(e: SettingsEntry, note: String = "", onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().heightIn(min = 52.dp).focusRing(CardShape).clickable(role = Role.Button, onClick = onClick).padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SettingsRowMain(e.title, SectionInfo(e.value, amber = e.amber), Modifier.weight(1f))
            Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text3), modifier = Modifier.size(18.dp))
        }
        if (note.isNotEmpty()) Text(note, style = T.small, color = C.text2)
    }
}

@Composable
private fun SettingsHomeList(entries: List<SettingsEntry>, onPick: (String) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        entries.forEach { e -> key(e.id) { SettingsEntryRow(e) { onPick(e.id) } } }
    }
}

@Composable
private fun LegacySection(title: String, app: AppVm, onBack: () -> Unit, onServer: (String) -> Unit) {
    val ix = remember(title) { SettingsIndex(title).apply { beside = false } }
    CompositionLocalProvider(LocalSettingsIndex provides ix) { SettingsScreen(app, onBack, onServer, onPick = {}) }
}

@Composable
private fun ServerSettingsPage(app: AppVm, onBack: () -> Unit, onServer: (String) -> Unit) {
    Column(Modifier.fillMaxSize().background(C.bg)) {
        ScreenBar("Server", calm = true, leading = { IconBtn(Ic.Back, "Back", onClick = onBack) })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Section("Models", modifier = Modifier.padding(top = 4.dp))
            ModelsSettings(app, onServer)
        }
    }
}

@Composable
private fun MoreSettingsPage(result: SettingsResult, scannerOn: Boolean, onOpen: (String) -> Unit) {
    val ctx = LocalContext.current
    val open: (String) -> Unit = { id ->
        when (id) {
            "replyHelp" -> openMessages(ctx)
            "calls" -> CallLane.open(ctx)
            "screenControl" -> ScreenLane.open(ctx)
            else -> onOpen(when (id) {
                "skills" -> "skills"
                "suggestions" -> "section:Suggestions"
                "shopping" -> "section:Your shopping"
                "browser" -> "section:Browser"
                "bank" -> "section:Bank app"
                "scanning" -> "section:${ScanWords.SECTION}"
                "python" -> "section:Run code"
                "lock" -> "section:${HealthWords.LOCK_SECTION}"
                "about" -> "section:About"
                else -> id
            })
        }
    }
    Column(Modifier.fillMaxWidth()) {
        val what = mapOf(
            "bank" to "Where a scanned bill opens",
            "scanning" to ScanWords.TITLE,
            "replyHelp" to "Drafts replies to chats you pick",
            "calls" to "Notes on missed calls",
        )
        val entries = buildList {
            result.more.forEach { e ->
                add(e)
                if (e.id == "bank") add(SettingsEntry("scanning", ScanWords.SECTION, if (scannerOn) "On" else "Off"))
            }
        }
        entries.forEach { e -> key(e.id) { SettingsEntryRow(e, what[e.id].orEmpty()) { open(e.id) } } }
    }
}

@Composable
fun SettingsHomePanes(win: Win, app: AppVm, start: String, onBack: () -> Unit, onServer: (String) -> Unit, onConnections: () -> Unit) {
    val ctx = LocalContext.current
    val s by app.settings.collectAsStateWithLifecycle()
    val models by app.models.collectAsStateWithLifecycle()
    val caps by app.caps.collectAsStateWithLifecycle()
    val lists by Catalog.lists.collectAsStateWithLifecycle()
    val links by GatewayLink.all.collectAsStateWithLifecycle()
    val network by GatewayLink.network.collectAsStateWithLifecycle()
    val dao = remember { AppDb.get(ctx).dao() }
    val mcpServers by dao.servers().collectAsStateWithLifecycle(emptyList())
    val auth = remember { McpAuth.get(ctx) }
    val mcpStatuses by remember { auth.statuses(dao.servers()) }.collectAsStateWithLifecycle(emptyMap())
    val mails = remember { MailHub.accounts(ctx) }
    val mailAccounts by mails.flow.collectAsStateWithLifecycle()
    val mailStates = mailAccounts.map { key(it.id) { it.store.flow.collectAsStateWithLifecycle().value } }
    val searchStatus by SearchHub.status.collectAsStateWithLifecycle()
    val memStatus by MemHub.status.collectAsStateWithLifecycle()
    val memLastStatus by MemHub.lastStatus.collectAsStateWithLifecycle()
    val memCheckedAt by MemHub.checkedAt.collectAsStateWithLifecycle()
    val connRows = remember(s, caps, lists, links, network, searchStatus, memStatus, memLastStatus, memCheckedAt, mailAccounts, mailStates, mcpServers, mcpStatuses) {
        ConnSnapshot.rows(ctx, ctx as? Activity, s, caps, lists, links, network, searchStatus, memStatus, memLastStatus, memCheckedAt, mailAccounts, mcpServers, mcpStatuses, emptyMap())
    }
    val needsYou = remember(connRows) { ConnRules.needsYouCount(connRows) }
    val folders by remember { FolderDesk.dao(ctx).shelf() }.collectAsStateWithLifecycle(emptyList())
    val health = folders.any { it.kind == Folder.HEALTH }
    var hasScreenLock by remember { mutableStateOf(AppLock.hasScreenLock(ctx)) }
    var callState by remember { mutableStateOf("") }
    LifecycleResumeEffect(Unit) {
        hasScreenLock = AppLock.hasScreenLock(ctx)
        callState = if (CallLane.available) CallLane.state(ctx) else ""
        onPauseOrDispose { }
    }
    val lockState = when { !hasScreenLock -> HealthWords.LOCK_STATE_NO_SCREEN; s.lockOn -> HealthWords.LOCK_STATE_ON; else -> HealthWords.LOCK_STATE_OFF }
    val drive by remember { DriveStore.get(ctx) }.view.collectAsStateWithLifecycle()
    val driveTrouble = if (s.backupDrive) drive.trouble() else null
    val backupValue = driveTrouble ?: BackupPlan.state(s) ?: if (s.lastBackup > 0) SimpleDateFormat("d MMM", Locale.ENGLISH).format(Date(s.lastBackup)) else "Not backed up"
    val serverValue = when {
        s.servers.isEmpty() -> "Not set up"
        s.servers.size > 1 -> "${s.servers.size} servers"
        else -> {
            val sv = s.main
            val name = sv.name.ifBlank { Address.host(sv.url) }.ifBlank { "Server" }
            val link = links[sv.id]?.link
            if (link == Link.Down || link == Link.Refused) "$name, not answering" else "$name, connected"
        }
    }
    val voiceLine = if (caps.tts) voiceState(s, models).ifBlank { "Heart" } else ""
    val computer = if (ComputerSwitch.on) computerSetting(network) else null
    val input = SettingsInput(
        platform = "android", hasServer = s.servers.isNotEmpty(), server = serverValue, connectionsNeed = needsYou,
        tools = caps.tools, autoMode = s.autoMode, instructionsSet = s.instructions.isNotBlank(),
        voice = caps.voicePage, voiceLine = voiceLine, look = s.theme.replaceFirstChar { it.uppercase() }, backup = backupValue,
        healthFolder = health, lockState = lockState, skills = caps.skills, suggestions = true, browser = caps.research,
        bank = true, replyHelp = caps.drafting && canListen(ctx), calls = CallLane.available,
        callsNeed = callState == "Needs access", screenControl = caps.research && ScreenLane.available, python = true, about = true,
        version = remember { News.row(News.of(ctx)) },
        computer = computer?.value, computerAmber = computer?.amber == true,
    )
    val rawResult = remember(input) { SettingsRows.result(input) }
    val result = remember(rawResult) {
        if (rawResult.moreAmber || rawResult.more.none { it.id == "bank" } || rawResult.more.size < 2) rawResult
        else rawResult.copy(
            top = rawResult.top.map { e ->
                if (e.id != "more") e else e.copy(value = "${rawResult.more[0].title}, ${rawResult.more[1].title} and ${rawResult.more.size - 1}\u00A0more")
            }
        )
    }
    val rootStart = rememberSaveable { startPage(start) }
    val stack = rememberSaveable { mutableStateOf(listOf<String>()) }
    val page = stack.value.lastOrNull() ?: rootStart
    fun push(p: String) { stack.value = stack.value + p }
    fun pop() { if (stack.value.isNotEmpty()) stack.value = stack.value.dropLast(1) else onBack() }
    // Beside the side list these pages stay open while it leads to another one of them.
    var asked by rememberSaveable { mutableStateOf(start) }
    LaunchedEffect(start) { if (start != asked) { asked = start; val to = startPage(start); if (to.isNotEmpty() && to != page) push(to) } }
    // The page that was asked for is the first one, so back from it is that of the navigation, with its preview.
    BackHandler(enabled = stack.value.isNotEmpty()) { pop() }

    val content: @Composable () -> Unit = {
        when {
            page.isEmpty() -> {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
                    SettingsHomeList(result.top) { id -> push(topPage(id)) }
                }
            }
            page == "connections" -> ToolsScreen(app, win, onSettings = { onBack() }, onServer = onServer, onBack = { pop() }, part = "connections")
            page == "may-do" -> ToolsScreen(app, win, onSettings = { onBack() }, onServer = onServer, onBack = { pop() }, part = "may-do")
            page == "server" -> ServerSettingsPage(app, { pop() }, onServer)
            page == "more" -> Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) { MoreSettingsPage(result, s.googleScanner) { p -> push(p) } }
            page == "whats-new" -> Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding()) { WhatsNewPage() }
            page == "computer" && ComputerSwitch.on -> ComputerPages(onBack = { pop() })
            page == "skills" -> SkillsScreen(onBack = { pop() }, onSettings = { push("section:Skills") })
            page.startsWith("section:") -> LegacySection(page.removePrefix("section:"), app, { pop() }, onServer)
            else -> Column(Modifier.fillMaxWidth().padding(16.dp)) { Text("Unknown page", style = T.body, color = C.text2) }
        }
    }

    if (win.split) {
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.width(240.dp).fillMaxHeight().background(C.bg).pane("Settings")) {
                ScreenBar("Settings", calm = true, leading = { IconBtn(Ic.Back, "Back", onClick = onBack) })
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
                    SettingsHomeList(result.top) { id -> stack.value = listOf(topPage(id)) }
                }
            }
            Box(Modifier.width(1.dp).fillMaxHeight().background(C.line))
            Box(Modifier.weight(1f).fillMaxHeight().semantics { isTraversalGroup = true }) {
                Constrained(win) {
                    Column(Modifier.fillMaxSize().background(C.bg)) {
                        val title = when {
                            page == "connections" -> "Connections"
                            page == "may-do" -> "What Caboose may do"
                            page == "server" -> "Server"
                            page == "more" -> "More settings"
                            page == "whats-new" -> News.TITLE
                            page == "skills" -> "Skills"
                            page == "computer" -> ComputerPageWords.TITLE
                            page.startsWith("section:") -> page.removePrefix("section:")
                            else -> "Settings"
                        }
                        if (page.isEmpty()) ScreenBar(title, calm = true, leading = { IconBtn(Ic.Back, "Back", onClick = onBack) })
                        else if (page != "connections" && page != "may-do" && page != "server" && page != "skills" && page != "computer" && !page.startsWith("section:")) ScreenBar(title, calm = true, leading = { IconBtn(Ic.Back, "Back", onClick = { pop() }) })
                        Box(Modifier.weight(1f)) { content() }
                    }
                }
            }
        }
    } else {
        Column(Modifier.fillMaxSize().background(C.bg)) {
            val title = when {
                page.isEmpty() -> "Settings"
                page == "connections" -> "Connections"
                page == "may-do" -> "What Caboose may do"
                page == "server" -> "Server"
                page == "more" -> "More settings"
                page == "whats-new" -> News.TITLE
                page == "skills" -> "Skills"
                page == "computer" -> ComputerPageWords.TITLE
                page.startsWith("section:") -> page.removePrefix("section:")
                else -> "Settings"
            }
            if (page.isEmpty()) ScreenBar(title, calm = true, leading = { IconBtn(Ic.Back, "Back", onClick = { pop() }) })
            else if (page != "connections" && page != "may-do" && page != "server" && page != "skills" && page != "computer" && !page.startsWith("section:")) ScreenBar(title, calm = true, leading = { IconBtn(Ic.Back, "Back", onClick = { pop() }) })
            Box(Modifier.weight(1f)) { content() }
        }
    }
}
