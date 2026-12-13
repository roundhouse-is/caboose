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
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.activity.compose.BackHandler
import app.caboose.agent.ToolDef
import app.caboose.agent.ToolNames
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.agent.Builtins
import app.caboose.agent.ToolLevels
import app.caboose.agent.ToolRegistry
import app.caboose.calendar.CalendarRead
import app.caboose.data.*
import app.caboose.mail.MailHub
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import app.caboose.net.McpAuth
import app.caboose.net.McpState
import app.caboose.net.ServerStatus
import kotlinx.coroutines.launch

private val perms = listOf("auto", "ask", "off")
private fun nextPerm(p: String) = perms[(perms.indexOf(p) + 1) % perms.size]

@Composable
internal fun PermTag(perm: String, onClick: () -> Unit) {
    val col = when (perm) { "auto" -> C.green; "ask" -> C.amberText; else -> C.text3 }
    Box(Modifier.heightIn(min = 48.dp).clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.border(2.dp, col, androidx.compose.foundation.shape.RoundedCornerShape(2.dp)).padding(horizontal = 6.dp, vertical = 3.dp)) {
            Text(perm.uppercase(), style = T.label.copy(fontSize = 10.sp, letterSpacing = 1.sp), color = col)
        }
    }
}

@Composable
fun ToolsScreen(app: AppVm, win: Win, onSettings: (String) -> Unit, onSkills: () -> Unit = {}) {
    val ctx = LocalContext.current
    val dao = remember { AppDb.get(ctx).dao() }
    val scope = rememberCoroutineScope()
    val s by app.settings.collectAsStateWithLifecycle()
    val servers by dao.servers().collectAsStateWithLifecycle(emptyList())
    val registry = remember { ToolRegistry(ctx) }
    var add by rememberSaveable { mutableStateOf(false) }
    var detail by rememberSaveable { mutableStateOf<Long?>(null) }
    var tool by rememberSaveable { mutableStateOf("") }   // a built-in picked in two panes
    var mail by rememberSaveable { mutableIntStateOf(0) }   // 0 list, 1 add or sign in again, 2 account
    var mailbox by rememberSaveable { mutableStateOf("") }   // the account of 1 and 2, blank for a new one
    val mails = remember { MailHub.accounts(ctx) }
    fun openMail(id: String) { mailbox = id; mail = if (mails.get(id) == null) 0 else 2 }
    // A mail notification leads to the account page.
    LaunchedEffect(Unit) { Links.wanted.collect { if (it is Place.Mail) { detail = null; add = false; openMail(it.account.ifBlank { mails.all.firstOrNull()?.id.orEmpty() }); Links.wanted.value = null } } }
    val caps by app.caps.collectAsStateWithLifecycle()
    val auth = remember { McpAuth.get(ctx) }
    val statuses by remember { auth.statuses(dao.servers()) }.collectAsStateWithLifecycle(emptyMap())
    val model = remember { ConnModel(registry, scope) }
    // Kept above the detail pages, so Back returns to the same place in the list.
    val listScroll = rememberScrollState()

    // A server that just signed in has no tool list yet; one that has one keeps it until the user refreshes.
    LaunchedEffect(servers.map { it.id }, statuses.mapValues { it.value.state }) {
        servers.filter { it.enabled && it.permission != "off" && model.tools[it.id] == null && statuses[it.id]?.state != McpState.NeedsSignIn }.forEach { model.load(it) }
    }
    val open = servers.firstOrNull { it.id == detail }
    // One of these is open at a time: in place of the list, or beside it when there is room.
    val sub: (@Composable () -> Unit)? = when {
        open != null -> ({ key(open.id) {
            ServerDetailScreen(open, statuses[open.id] ?: ServerStatus(McpState.Added), model, registry, s, onBack = { detail = null },
            onChange = { n -> scope.launch { dao.update(n); registry.forget(n.id); if (n.enabled && n.permission != "off") model.tools.remove(n.id) } },
            onSettings = { f -> app.prefs.update(f) },
            onRemove = { scope.launch { dao.deleteServer(open.id); registry.forget(open.id); auth.signOut(open); model.tools.remove(open.id); detail = null } })
        } })
        mail == 1 -> ({ key(mailbox) { MailAddScreen(mailbox, onClose = { openMail(it) }) } })
        mail == 2 -> ({ key(mailbox) { MailDetailScreen(app, mailbox, onBack = { mail = 0 }, onSignIn = { mail = 1 }) } })
        add -> ({ AddServerScreen(registry, model, onClose = { add = false }, onOpen = { detail = it.id; add = false }) })
        else -> null
    }
    val picked = Builtins.all.firstOrNull { it.name == tool }
    val builtin: @Composable (ToolDef) -> Unit = { t -> BuiltinPane(t, builtinLevel(s, t), beside = win.split, onLevel = { lv -> app.prefs.update { ToolLevels.set(it, t.name, lv) } }, more = {
        if (t.name == CalendarRead.NAME) CalendarChoices(s.calendarsOff) { off -> app.prefs.update { it.copy(calendarsOff = off) } }
    }) { tool = "" } }
    if (sub != null && !win.split) { sub(); return }
    if (picked != null && !win.split) { BackHandler { tool = "" }; builtin(picked); return }
    /** Only one thing beside the list: picking another puts the last one away. */
    fun show(server: Long? = null, builtin: String = "", mailStep: Int = 0, adding: Boolean = false) { detail = server; tool = builtin; mail = mailStep; add = adding }
    ListDetail(win, win.split, "Tools", "Tool", detail = {
        if (sub != null) sub()
        else if (picked != null) builtin(picked)
        else AuditPane(permissionAudit(s, Builtins.all.filter { it.name != "skill" }, servers.map { sv -> sv to model.tools[sv.id].orEmpty().map { it.name } }), servers.filter { it.enabled && model.tools[it.id] == null }.map { it.name }, s.autoMode)
    }) {

    Column(Modifier.fillMaxSize().background(C.bg)) {
        ScreenBar("Tools") { IconBtn(Ic.Plus, "Add a server") { show(adding = true) }; IconBtn(Ic.Gear, "Settings") { onSettings("") } }
        Column(Modifier.weight(1f).verticalScroll(listScroll).padding(horizontal = 16.dp, vertical = 8.dp)) {
            val caps by app.caps.collectAsStateWithLifecycle()
            SkillsRow(caps, onSkills)
            Stencil("Built in", modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
            // The skill tool has its own row above.
            Builtins.all.filter { it.name != "skill" }.forEach { t ->
                val on = s.toolOn[t.name] ?: true
                val perm = s.toolPerm[t.name] ?: t.defaultPerm
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).background(if (win.split && sub == null && tool == t.name) C.surface2 else C.bg).focusRing(CardShape).clickable { show(builtin = t.name) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Lamp(if (!on || perm == "off") C.text3 else if (perm == "ask") C.amber else C.green, 10.dp)
                    Text(ToolNames.plain(t.label), style = T.body, color = if (on && perm != "off") C.text else C.text3, modifier = Modifier.weight(1f))
                    Text(levelWord(if (on) perm else "off"), style = T.small, color = C.text2)
                    Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text3), modifier = Modifier.size(18.dp))
                }
                Rule()
            }
            ConnectionsSection(servers, statuses, model, s, onAdd = { show(adding = true) }, onOpen = { show(server = it.id) }, onMem = { onSettings("Nowledge Mem") })
            if (caps.email) MailRows(onAdd = { mailbox = ""; show(mailStep = 1) }, onOpen = { mailbox = it; show(mailStep = 2) })

            Stencil("Android access", modifier = Modifier.padding(top = 24.dp, bottom = 8.dp))
            val mic = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            val notif = android.os.Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            Panel {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { Lamp(if (mic) C.green else C.text3, 10.dp); Column(Modifier.weight(1f)) { Text("Microphone", style = T.bold, color = C.text); Text(if (mic) "Allowed, for dictation and Live" else "Asked the first time you dictate", style = T.small, color = C.text3) } }
                Rule()
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { Lamp(if (notif) C.green else C.text3, 10.dp); Column(Modifier.weight(1f)) { Text("Notifications", style = T.bold, color = C.text); Text(if (notif) "Allowed, for timetable results" else "Asked when you add a run", style = T.small, color = C.text3) } }
                Rule()
                CalendarAccessRow()
                Rule()
                LocationAccessRow()
                Rule()
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Lamp(C.green, 10.dp); Column(Modifier.weight(1f)) { Text("New events, alarms, messages", style = T.bold, color = C.text); Text("Opened in your own apps, so you confirm each one there. No permission held.", style = T.small, color = C.text3) }
                }
                Rule()
                Row(Modifier.fillMaxWidth().clickable { ctx.startActivity(Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.padding(14.dp).heightIn(min = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Open Android app settings", style = T.bold.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold), color = C.accentText, modifier = Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    }
}
