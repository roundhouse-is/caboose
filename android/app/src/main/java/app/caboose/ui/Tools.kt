package app.caboose.ui

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.Image
import android.app.Activity
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.agent.Catalog
import app.caboose.agent.SearchHub
import app.caboose.agent.SearchKind
import app.caboose.agent.ToolDef
import app.caboose.agent.ToolGroups
import app.caboose.agent.ToolLevels
import app.caboose.agent.ToolRegistry
import app.caboose.calendar.CalendarAccess
import app.caboose.connections.ConnGroup
import app.caboose.connections.ConnRules
import app.caboose.connections.ConnSnapshot
import app.caboose.connections.ConnState
import app.caboose.computer.ComputerTools
import app.caboose.data.*
import app.caboose.mail.MailHub
import app.caboose.mem.MemHub
import app.caboose.mem.MemStatus
import app.caboose.net.McpAuth
import app.caboose.net.McpState
import app.caboose.net.ServerStatus
import app.caboose.place.LocationAccess
import app.caboose.contacts.ContactsAccess
import app.caboose.place.Need
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import kotlinx.coroutines.launch

@Composable
internal fun PermTag(perm: String, onClick: () -> Unit) {
    val col = when (perm) { "auto" -> C.green; "ask" -> C.amberText; else -> C.text3 }
    Box(Modifier.heightIn(min = 48.dp).clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.border(2.dp, col, androidx.compose.foundation.shape.RoundedCornerShape(2.dp)).padding(horizontal = 6.dp, vertical = 3.dp)) {
            Text(levelWord(perm), style = T.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = col)
        }
    }
}

private fun openPhoneAppSettings(ctx: Context) {
    ctx.startActivity(Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

@Composable
fun ToolsScreen(app: AppVm, win: Win, onSettings: (String) -> Unit, onServer: (String) -> Unit = { onSettings("Models") }, searchDetail: String = "", searchSpike: Boolean = false, onBack: (() -> Unit)? = null, part: String = "connections") {
    val ctx = LocalContext.current
    val activity = ctx as? Activity
    val dao = remember { AppDb.get(ctx).dao() }
    val scope = rememberCoroutineScope()
    val s by app.settings.collectAsStateWithLifecycle()
    val servers by dao.servers().collectAsStateWithLifecycle(emptyList())
    val registry = remember { ToolRegistry(ctx) }
    var add by rememberSaveable { mutableStateOf(false) }
    var detail by rememberSaveable { mutableStateOf<Long?>(null) }
    var pane by rememberSaveable { mutableStateOf("") }      // "", "search", "mem"
    var searchTitle by rememberSaveable { mutableStateOf("Web search") }
    var group by rememberSaveable { mutableStateOf("") }   // the built-in tools that are open
    var tool by rememberSaveable { mutableStateOf("") }   // one of them
    var mail by rememberSaveable { mutableIntStateOf(0) }   // 0 list, 1 add or sign in again, 2 account
    var mailbox by rememberSaveable { mutableStateOf("") }   // the account of 1 and 2, blank for a new one
    var asked by rememberSaveable { mutableIntStateOf(0) }   // the page another screen asked for: 1 and 2 as in mail, 3 a pane, 0 the list
    var begun by rememberSaveable { mutableStateOf(false) }   // later links find the list open, unless they came here by one
    val mails = remember { MailHub.accounts(ctx) }
    val mailAccounts by mails.flow.collectAsStateWithLifecycle()
    val caps by app.caps.collectAsStateWithLifecycle()
    val lists by Catalog.lists.collectAsStateWithLifecycle()
    val links by GatewayLink.all.collectAsStateWithLifecycle()
    val network by GatewayLink.network.collectAsStateWithLifecycle()
    val searchStatus by SearchHub.status.collectAsStateWithLifecycle()
    val memStatus by MemHub.status.collectAsStateWithLifecycle()
    val memLastStatus by MemHub.lastStatus.collectAsStateWithLifecycle()
    val memCheckedAt by MemHub.checkedAt.collectAsStateWithLifecycle()
    val auth = remember { McpAuth.get(ctx) }
    val statuses by remember { auth.statuses(dao.servers()) }.collectAsStateWithLifecycle(emptyMap())
    val model = remember { ConnModel(registry, scope) }
    // Kept above the detail pages, so Back returns to the same place in the list.
    val listScroll = rememberScrollState()
    var permTick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { permTick++; onPauseOrDispose { } }
    val micPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permTick++ }
    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permTick++ }

    // With no mailbox yet, a way here to connect one goes straight to adding it.
    fun openMail(id: String) { mailbox = id; mail = if (mails.get(id) != null) 2 else if (id.isBlank() && mails.all.isEmpty()) 1 else 0 }
    fun show(server: Long? = null, builtin: String = "", mailStep: Int = 0, adding: Boolean = false, subPane: String = "") {
        detail = server; group = builtin; tool = ""; mail = mailStep; add = adding; pane = subPane; asked = 0
    }
    // A page that another screen asked for leads back there, not to the list, which nobody opened.
    fun leave(toList: () -> Unit) { if (asked != 0 && onBack != null) onBack() else toList() }

    LaunchedEffect(s.memOn, s.memUrl) {
        if (s.memOn && s.memUrl.isNotBlank() && memStatus == MemStatus.NotChecked) MemHub.check(s)
    }

    // Deep links from notifications, Settings pointer, chat plus menu and chat offers.
    LaunchedEffect(Unit) {
        Links.wanted.collect { p ->
            val bare = !begun || asked != 0; begun = true
            when (p) {
                is Place.Mail -> {
                    show()
                    openMail(p.account.ifBlank { mails.all.singleOrNull()?.id.orEmpty() }); asked = if (bare) mail else 0
                    Links.wanted.value = null
                }
                is Place.Connections -> {
                    when (p.target) {
                        "search" -> { show(subPane = "search"); asked = if (bare) 3 else 0 }
                        "mem" -> { show(subPane = "mem"); asked = if (bare) 3 else 0 }
                        "mail_add" -> { mailbox = ""; show(mailStep = 1); asked = if (bare) 1 else 0 }
                        else -> { show(); scope.launch { listScroll.scrollTo(0) } }
                    }
                    Links.wanted.value = null
                }
                else -> {}
            }
        }
    }

    // A server that just signed in has no tool list yet; one that has one keeps it until the user refreshes.
    LaunchedEffect(servers.map { it.id }, statuses.mapValues { it.value.state }) {
        servers.filter { it.enabled && it.permission != "off" && model.tools[it.id] == null && statuses[it.id]?.state != McpState.NeedsSignIn }.forEach { model.load(it) }
    }
    val open = servers.firstOrNull { it.id == detail }
    val closePane = { leave { pane = "" } }
    val ownBack = asked == 0 || onBack == null
    // One of these is open at a time: in place of the list, or beside it when there is room.
    val sub: (@Composable () -> Unit)? = when {
        open != null -> ({ key(open.id) {
            ServerDetailScreen(open, statuses[open.id] ?: ServerStatus(McpState.Added), model, registry, s, onBack = { detail = null },
            onChange = { n -> scope.launch { dao.update(n); registry.forget(n.id); if (n.enabled && n.permission != "off") model.tools.remove(n.id) } },
            onSettings = { f -> app.prefs.update(f) },
            onRemove = { scope.launch { dao.deleteServer(open.id); registry.forget(open.id); auth.signOut(open); model.tools.remove(open.id); detail = null } })
        } })
        mail == 1 -> ({ key(mailbox) { MailAddScreen(mailbox, ownBack = ownBack || asked != 1, onOpen = { openMail(it) }, onClose = { if (asked == 1) leave { openMail(it) } else openMail(it) }) } })
        mail == 2 -> ({ key(mailbox) { MailDetailScreen(app, mailbox, ownBack = ownBack, onBack = { leave { mail = 0 } }, onSignIn = { mail = 1 }) } })
        add -> ({ AddServerScreen(registry, model, onClose = { add = false }, onOpen = { detail = it.id; add = false }) })
        pane == "search" -> ({
            BackHandler(enabled = !win.split && ownBack, onBack = closePane)
            Column(Modifier.fillMaxSize().background(C.bg)) {
                ScreenBar(searchTitle, calm = true, leading = if (win.split) null else ({ IconBtn(Ic.Back, "Back", onClick = closePane) })) { if (win.split) IconBtn(Ic.Close, "Close Web search", onClick = closePane) }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SearchSettings(app.prefs, s, initialDetail = if (searchDetail.isNotBlank()) SearchKind.of(searchDetail) else null, initialSpike = searchSpike) { searchTitle = it }
                }
            }
        })
        pane == "mem" -> ({
            BackHandler(enabled = !win.split && ownBack, onBack = closePane)
            Column(Modifier.fillMaxSize().background(C.bg)) {
                ScreenBar("Nowledge Mem", calm = true, leading = if (win.split) null else ({ IconBtn(Ic.Back, "Back", onClick = closePane) })) { if (win.split) IconBtn(Ic.Close, "Close Nowledge Mem", onClick = closePane) }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    MemSection(app.prefs, s)
                }
            }
        })
        else -> null
    }
    // The skill tool has its own row above.
    val builtins = remember(caps) { visibleBuiltins(caps, ComputerTools.of(ctx, "")) }
    val groups = remember(builtins) { ToolGroups.of(ToolGroups.builtin, builtins) }
    val picked = groups.firstOrNull { it.first == group }
    // Kept here, so that Back from one tool returns to the open list.
    val each = rememberSaveable(group) { mutableStateOf(false) }
    val back = { if (tool.isEmpty()) group = "" else tool = "" }

    val toolCounts = servers.associate { it.id to model.tools[it.id]?.size }
    val mailStates = mailAccounts.map { key(it.id) { it.store.flow.collectAsStateWithLifecycle().value } }
    val connRows = remember(permTick, s, caps, lists, links, network, searchStatus, memStatus, memLastStatus, memCheckedAt, mailAccounts, mailStates, servers, statuses, toolCounts) {
        ConnSnapshot.rows(ctx, activity, s, caps, lists, links, network, searchStatus, memStatus, memLastStatus, memCheckedAt, mailAccounts, servers, statuses, toolCounts)
    }
    val rowsByGroup = remember(connRows) { connRows.groupBy { it.group } }
    val needsYou = remember(connRows) { ConnRules.needsYouCount(connRows) }
    val list = lists[s.of(ModelJob.Chat).id]
    val listLoaded = list != null && list.models.isNotEmpty()
    val visibleGroups = remember(listLoaded, caps.tools, part) { ConnRules.visibleGroups("android", listLoaded, caps.tools).filter { part != "connections" || it != ConnGroup.Server } }
    val pageTitle = when (part) { "may-do" -> "What Caboose may do"; "connections" -> "Connections"; else -> "Tools" }

    val builtin: @Composable (Pair<String, List<ToolDef>>) -> Unit = { (name, tools) ->
        fun level(names: List<String>, lv: String) = app.prefs.update { ToolLevels.setAll(it, names, lv) }
        val one = tools.singleOrNull() ?: tools.firstOrNull { it.name == tool }
        if (one != null) BuiltinPane(one, builtinLevel(s, one), beside = win.split, onLevel = { level(listOf(one.name), it) }, onBack = back)
        else GroupPane(name, tools, s, beside = win.split, each, onLevel = { level(tools.map { t -> t.name }, it) }, onTool = { tool = it.name }, header = {
            if (name == "Search and read the web") {
                val sr = rowsByGroup[ConnGroup.WebSearch]?.firstOrNull()
                ConnectionPointerCard(sr?.state ?: ConnState.On, sr?.checking == true, "Who answers: ${s.searchKind.label}", "Change") {
                    show(subPane = "search")
                }
            } else if (name == "About me and past chats") {
                val mr = rowsByGroup[ConnGroup.Memory]?.firstOrNull()
                ConnectionPointerCard(
                    state = mr?.state ?: ConnState.SetUp,
                    checking = mr?.checking == true,
                    title = if (s.memUrl.isBlank()) "About me: on this phone" else "Memory: Nowledge Mem",
                    action = if (s.memUrl.isBlank()) "Use Nowledge Mem" else "Change",
                ) {
                    show(subPane = "mem")
                }
            }
        }, more = {
            if (showsCalendars(tools)) CalendarChoices(
                s.calendarsOff, { off -> app.prefs.update { it.copy(calendarsOff = off) } },
                s.remoteCalendarsOff, { off -> app.prefs.update { it.copy(remoteCalendarsOff = off) } },
            )
        }, onBack = back)
    }
    if (sub != null && !win.split) { sub(); return }
    if (picked != null && !win.split) { BackHandler(onBack = back); builtin(picked); return }
    ListDetail(win, win.split, pageTitle, "Tool", detail = {
        if (sub != null) sub()
        else if (picked != null) builtin(picked)
        else if (part == "may-do") AuditPane(permissionAudit(s, builtins, servers.map { sv -> sv to model.tools[sv.id].orEmpty().map { it.name } }), servers.filter { it.enabled && model.tools[it.id] == null }.map { it.name }, s.autoMode)
        else Text("Choose a connection to see its state.", style = T.small, color = C.text2, modifier = Modifier.padding(16.dp))
    }) {

    Column(Modifier.fillMaxSize().background(C.bg)) {
        ScreenBar(pageTitle, calm = true, leading = if (onBack != null && !win.split) ({ IconBtn(Ic.Back, "Back", onClick = onBack) }) else null)
        Column(Modifier.weight(1f).verticalScroll(listScroll).padding(horizontal = 16.dp, vertical = 8.dp)) {
            if (part != "may-do") ConnectionsHeading(needsYou, modifier = Modifier.padding(top = 6.dp, bottom = 4.dp))
            else {
                SwitchRow("Auto mode", s.autoMode, "Auto mode grants every approval until you turn it off.") { v -> app.prefs.update { it.copy(autoMode = v) } }
                Spacer(Modifier.height(8.dp))
            }

            if (part != "may-do") visibleGroups.forEach { cg ->
                val groupRows = rowsByGroup[cg].orEmpty()
                Section(cg.title, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
                when (cg) {
                    ConnGroup.Server -> groupRows.forEach { r ->
                        val svId = r.id.removePrefix("server:")
                        ConnectionRow(r, onClick = { if (svId.isNotBlank()) onServer(svId) else onSettings("Models") })
                    }
                    ConnGroup.WebSearch -> groupRows.forEach { r ->
                        ConnectionRow(r, picked = win.split && pane == "search", onClick = { show(subPane = "search") })
                    }
                    ConnGroup.Memory -> groupRows.forEach { r ->
                        ConnectionRow(r, picked = win.split && pane == "mem", onClick = { show(subPane = "mem") })
                    }
                    ConnGroup.Mail -> {
                        if (mailAccounts.isEmpty()) {
                            groupRows.forEach { r ->
                                ConnectionRow(r, picked = win.split && mail == 1, onClick = { mailbox = ""; show(mailStep = 1) })
                            }
                        } else {
                            groupRows.forEach { r ->
                                val accId = r.id.removePrefix("mail:")
                                ConnectionRow(
                                    r,
                                    picked = win.split && mail > 0 && mailbox == accId,
                                    onClick = { mailbox = accId; show(mailStep = 2) },
                                    onAction = if (r.action != null) ({ mailbox = accId; show(mailStep = 1) }) else null,
                                )
                            }
                            TextAction("Add another mailbox") { mailbox = ""; show(mailStep = 1) }
                        }
                    }
                    ConnGroup.OtherServices -> {
                        ConnRules.servicesDisabledNote(listLoaded, caps.tools)?.let { note ->
                            Text(note, style = T.small, color = C.text2, modifier = Modifier.padding(vertical = 6.dp))
                        }
                        if (servers.isEmpty()) {
                            Text("A service gives Caboose more tools, such as your notes or research papers.", style = T.small, color = C.text2, modifier = Modifier.padding(vertical = 8.dp))
                            PrimaryButton("Add a service", Modifier.fillMaxWidth().padding(bottom = 8.dp)) { show(adding = true) }
                        } else {
                            groupRows.forEach { r ->
                                val svId = r.id.removePrefix("svc:").toLongOrNull()
                                val sv = servers.firstOrNull { it.id == svId }
                                if (sv != null) {
                                    ConnectionRow(r, picked = win.split && detail == sv.id, onClick = { show(server = sv.id) })
                                }
                            }
                            TextAction("Add a service") { show(adding = true) }
                        }
                    }
                    ConnGroup.ThisPhone -> {
                        groupRows.forEach { r ->
                            ConnectionRow(r, onClick = {
                                when (r.id) {
                                    "phone:mic" -> {
                                        if (r.state == ConnState.SetUp) {
                                            app.prefs.update { it.copy(askedPerms = it.askedPerms + Manifest.permission.RECORD_AUDIO) }
                                            micPerm.launch(Manifest.permission.RECORD_AUDIO)
                                        } else openPhoneAppSettings(ctx)
                                    }
                                    "phone:notif" -> {
                                        if (r.state == ConnState.SetUp && Build.VERSION.SDK_INT >= 33) {
                                            app.prefs.update { it.copy(askedPerms = it.askedPerms + Manifest.permission.POST_NOTIFICATIONS) }
                                            notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        } else openPhoneAppSettings(ctx)
                                    }
                                    "phone:calendar" -> {
                                        if (r.state == ConnState.NeedsYou) openPhoneAppSettings(ctx)
                                        else if (!CalendarAccess.has(ctx)) CalendarAccess.show(ctx, write = false)
                                        else if (!CalendarAccess.has(ctx, write = true)) CalendarAccess.show(ctx, write = true)
                                        else openPhoneAppSettings(ctx)
                                    }
                                    "phone:contacts" -> {
                                        if (r.state == ConnState.NeedsYou || ContactsAccess.has(ctx)) openPhoneAppSettings(ctx)
                                        else ContactsAccess.show(ctx)
                                    }
                                    "phone:location" -> {
                                        if (r.state == ConnState.NeedsYou) {
                                            if (LocationAccess.has(ctx) && !Need.Switch.met(ctx)) LocationAccess.show(ctx, Need.Switch)
                                            else openPhoneAppSettings(ctx)
                                        } else if (!LocationAccess.has(ctx)) LocationAccess.show(ctx, Need.Position)
                                        else if (!LocationAccess.precise(ctx)) LocationAccess.show(ctx, Need.Precise)
                                        else openPhoneAppSettings(ctx)
                                    }
                                }
                            })
                        }
                        Text("Reply help, Calls and Screen control have their own pages in Settings.", style = T.small, color = C.text3, modifier = Modifier.padding(top = 8.dp))
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            if (part == "connections") {
                Text("Everything Caboose connects to. Keys and sign-ins stay on this phone.", style = T.small, color = C.text2, modifier = Modifier.padding(top = 8.dp))
            } else {
                groups.forEach { (name, tools) -> LevelRow(name, ToolLevels.one(tools.map { builtinLevel(s, it) }), picked = win.split && sub == null && group == name) { show(builtin = name) } }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    }
}
