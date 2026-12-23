package app.caboose.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.caboose.data.plural
import app.caboose.skills.*
import app.caboose.share.ShareFiles
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun Tag(text: String, color: androidx.compose.ui.graphics.Color = C.text3) {
    Box(Modifier.border(2.dp, color, RoundedCornerShape(2.dp)).padding(horizontal = 6.dp, vertical = 2.dp)) {
        Text(text, style = T.label.copy(letterSpacing = 1.sp), color = color)
    }
}

private fun day(t: Long) = SimpleDateFormat("d MMM", Locale.ENGLISH).format(Date(t))

/** The Skills screen: a list, a detail view, the draft and import review, and the improvement diff. One route, so other screens only open it. */
@Composable
/** [onSettings] shows a row to the on and off switches; the chat does not offer it. */
fun SkillsScreen(onBack: () -> Unit, onSettings: (() -> Unit)? = null) {
    val vm: SkillsVm = viewModel()
    val test: SkillTestVm = viewModel()
    val screen by vm.screen.collectAsStateWithLifecycle()
    val msg by vm.message.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val req by SkillsBridge.request.collectAsStateWithLifecycle()
    LaunchedEffect(req) { req?.let { vm.consume(it) } }
    LaunchedEffect(Unit) { vm.refreshMem() }
    // Leaving a test run by any way ends it and drops its scratch chat.
    LaunchedEffect(screen) { if (screen !is SkillScreen.Test) test.close() }
    BackHandler(screen != SkillScreen.List) { (screen as? SkillScreen.Test)?.let { vm.go(it.back) } ?: vm.home() }
    Column(Modifier.fillMaxSize().background(C.bg)) {
        when (val s = screen) {
            SkillScreen.List -> SkillList(vm, onBack, onSettings)
            is SkillScreen.Detail -> SkillDetail(vm, s.id, s.improve)
            is SkillScreen.Mem -> MemSkillDetail(vm, s.name)
            is SkillScreen.Test -> SkillTestScreen(test, s, vm::go)
            is SkillScreen.Edit -> SkillReview(vm, s.form)
            is SkillScreen.Diff -> SkillDiffScreen(vm, s.id)
        }
        if (busy.isNotBlank()) Row(Modifier.fillMaxWidth().background(C.surface).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Lamp(C.amber, pulse = true); Text(busy, style = T.small, color = C.text)
        }
        if (msg.isNotBlank()) Row(Modifier.fillMaxWidth().background(C.surface2).padding(start = 16.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(msg, style = T.small, color = C.text, modifier = Modifier.weight(1f)); TextAction("Dismiss", C.text2) { vm.message.value = "" }
        }
    }
}

@Composable
private fun ColumnScope.SkillList(vm: SkillsVm, onBack: () -> Unit, onSettings: (() -> Unit)?) {
    val items by vm.items.collectAsStateWithLifecycle()
    val mem by vm.memItems.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var q by rememberSaveable { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var importMenu by remember { mutableStateOf(false) }
    val pickZip = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) scope.launch { runCatching { ctx.contentResolver.openInputStream(u)!!.use { it.readBytes() } }.onSuccess { vm.importBytes(it, if ((u.lastPathSegment ?: "").endsWith(".md", true)) "md" else "zip") }.onFailure { vm.message.value = "Could not read that file." } }
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { u -> if (u != null) vm.importFolder(u) }
    fun share(id: List<String>?) = scope.launch {
        val f = try { vm.exportFile(id) } catch (_: Exception) { null }
        if (f == null) { vm.message.value = ShareFiles.Sent.NO_FILE.why; return@launch }
        val uri = try { FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f) } catch (_: Exception) { vm.message.value = ShareFiles.Sent.NO_FILE.why; return@launch }
        if (!ShareFiles.start(ctx, Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), true)) vm.message.value = ShareFiles.Sent.NO_APP.why
    }
    val shown = items.filter { q.isBlank() || it.row.name.contains(q.trim(), true) || it.content.description.contains(q.trim(), true) }
    val shownMem = mem.filter { q.isBlank() || it.row.name.contains(q.trim(), true) || it.row.description.contains(q.trim(), true) }
    val waiting = items.count { it.suggestion }
    ScreenBar("Skills", leading = { IconBtn(Ic.Back, "Back", onClick = onBack) }) {
        IconBtn(Ic.Plus, "Add a skill") { vm.go(SkillScreen.Edit(SkillForm("NEW", null, SkillContent("", "", "")))) }
        Box {
            IconBtn(Ic.Menu, "Menu") { menu = true }
            DropdownMenu(menu, { menu = false }, containerColor = C.surface) {
                DropdownMenuItem(text = { Text("Import a zip or SKILL.md", color = C.text) }, onClick = { menu = false; pickZip.launch(arrayOf("*/*")) })
                DropdownMenuItem(text = { Text("Import a folder", color = C.text) }, onClick = { menu = false; pickFolder.launch(null) })
                if (items.isNotEmpty()) DropdownMenuItem(text = { Text("Export all", color = C.text) }, onClick = { menu = false; share(null) })
            }
        }
    }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
        if (waiting > 0) Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Lamp(C.amber, 10.dp); Text("${plural(waiting, "suggestion")} ready", style = T.small, color = C.amberText) }
        if (items.size + mem.size > 6) Field(q, "Search skills") { q = it }
        if (items.isEmpty() && mem.isEmpty()) {
            Empty("No skills yet", "A skill is a way of doing something that Caboose can use again. Finish a task, then say \"make this a skill\".")
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlineButton("Import a skill") { pickZip.launch(arrayOf("*/*")) }
                var how by remember { mutableStateOf(false) }
                TextAction("How to ask", C.text2) { how = !how }
                if (how) listOf("Make this a skill.", "Remember how to do this.", "Save the steps of this chat as a skill.").forEach { Text(it, style = T.small, color = C.text) }
            }
        }
        shown.forEach { it ->
            val state = when { it.row.trust == "UNREVIEWED" -> "NOT REVIEWED"; !it.row.enabled -> "OFF"; else -> "" }
            Row(Modifier.fillMaxWidth().heightIn(min = 72.dp).clickable { vm.go(SkillScreen.Detail(it.row.id)) }.padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Lamp(when { state.isNotEmpty() && state != "OFF" || it.suggestion -> C.amber; state == "OFF" -> C.text3; else -> C.green }, 10.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(it.row.name, style = T.monoB, color = C.text)
                    Text(if (state == "NOT REVIEWED") "Imported. Read it before it can run." else it.content.description, style = T.small.copy(fontSize = 13.sp), color = C.text2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (it.row.pinned) Tag("PINNED")
                        if (state.isNotEmpty()) Tag(state, if (state == "OFF") C.text3 else C.amberText)
                        if (it.suggestion) Tag("SUGGESTION", C.amberText)
                        if (it.uses30 > 0) Text("${it.uses30} uses", style = T.small, color = C.text3)
                    }
                }
            }
            Rule()
            shownMem.filter { m -> m.shadowed && m.row.name == it.row.name }.forEach { m -> MemRow(m) { vm.openMem(m.row.name) } }
        }
        // A shadowed Mem skill sits under the local one, or here when the search hides that one.
        shownMem.filter { m -> !m.shadowed || shown.none { it.row.name == m.row.name } }.forEach { m -> MemRow(m) { vm.openMem(m.row.name) } }
        if (onSettings != null) Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onSettings), verticalAlignment = Alignment.CenterVertically) {
            Text("Skill settings", style = T.body, color = C.text, modifier = Modifier.weight(1f))
            Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text3), modifier = Modifier.size(18.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.SkillDetail(vm: SkillsVm, id: String, openImprove: Boolean) {
    val items by vm.items.collectAsStateWithLifecycle()
    val it = items.firstOrNull { x -> x.row.id == id }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val dao = remember { app.caboose.data.AppDb.get(ctx).skills() }
    val versions by dao.versionsFlow(id).collectAsStateWithLifecycle(emptyList())
    val uses by dao.usesFlow(id, SkillLimits.USES).collectAsStateWithLifecycle(emptyList())
    var confirmDelete by remember { mutableStateOf(false) }
    var restoreV by remember { mutableStateOf<Int?>(null) }
    var improve by remember { mutableStateOf(openImprove) }
    var openV by remember { mutableStateOf<Int?>(null) }
    val pins = remember { app.caboose.surfaces.SkillIcon.offered(ctx) }
    ScreenBar(it?.row?.name ?: "Skill", leading = { IconBtn(Ic.Back, "Back") { vm.home() } })
    if (it == null) { Text("That skill is gone.", style = T.small, color = C.text2, modifier = Modifier.padding(16.dp)); return }
    val c = it.content
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("v${it.row.head}", style = T.monoB, color = C.text); Tag(when (it.row.source) { "LOCAL" -> "MINE"; "IMPORT" -> "IMPORTED"; else -> "MEM COPY" })
            if (it.row.trust == "UNREVIEWED") Tag("NOT REVIEWED", C.amberText)
            Spacer(Modifier.weight(1f))
            if (it.row.trust != "UNREVIEWED") CabooseSwitch(it.row.enabled, "Skill on") { v -> vm.setEnabled(id, v) }
        }
        if (it.row.trust == "UNREVIEWED") Panel(border = C.amber) { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Imported. Read it before it can run.", style = T.small, color = C.text)
            PrimaryButton("Review") { vm.go(SkillScreen.Edit(SkillForm("IMPORT", id, c, c.skillMd(), SkillRules.check(c, vm::toolState).second))) }
        } }
        if (it.suggestion) Panel(border = C.amber) { Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Tag("PROPOSAL", C.amberText); Text("A change is ready to review. Nothing is applied.", style = T.small, color = C.text) }
            TextAction("Review") { vm.go(SkillScreen.Diff(id)) }
        } }
        Column { Section("When to use"); Text(c.description, style = T.body, color = C.text) }
        Column {
            Section("Steps"); var all by remember { mutableStateOf(false) }
            val lines = c.body.lines()
            Text((if (all) lines else lines.take(8)).joinToString("\n"), style = T.small, color = C.text)
            if (lines.size > 8) TextAction(if (all) "Less" else "More", C.text2) { all = !all }
        }
        if (c.allowedTools.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Stencil("Needs")
            c.allowedTools.forEach { n -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { Text(n, style = T.mono, color = C.text); val l = vm.level(n); Tag(l ?: "NOT AVAILABLE HERE", if (l == "OFF" || l == null) C.text3 else C.green) } }
            Text("The skill does not change what these tools may do.", style = T.small, color = C.text3)
        }
        if (c.files.isNotEmpty()) Column { Section("Files"); c.files.forEach { f -> Text("${f.path}  ${app.caboose.data.humanSize(f.bytes.toLong())}", style = T.mono, color = C.text2) } }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Section("Usage, last 30 days")
            val recent = uses.filter { u -> u.at >= System.currentTimeMillis() - 30L * 86_400_000L && u.via != "TEST" }
            if (recent.isEmpty()) Text("Not used yet.", style = T.small, color = C.text2) else {
            Text("${recent.size} uses, ${recent.count { u -> u.outcome == "OK" }} ended well, ${recent.count { u -> u.corrected == "EXPLICIT" }} corrected.", style = T.small, color = C.text)
            Text("Helped ${recent.count { u -> u.thumb == 1 }}, Not quite ${recent.count { u -> u.thumb == -1 }}", style = T.small, color = C.text3)
            }
            recent.take(5).forEach { u -> Text("${day(u.at)}  v${u.v}  ${u.tier}  ${u.outcome}", style = T.mono.copy(fontSize = 12.sp), color = C.text2) }
        }
        Column {
            Section("Versions")
            versions.forEachIndexed { i, v ->
                Column(Modifier.fillMaxWidth().clickable { openV = if (openV == v.v) null else v.v }.heightIn(min = 48.dp).padding(vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("v${v.v}", style = T.monoB, color = C.text); Tag(when (v.origin) { "CREATE" -> "CREATED"; "EDIT" -> "EDITED"; "IMPROVE" -> "IMPROVED"; "IMPORT" -> "IMPORTED"; else -> "RESTORED" })
                        Text(day(v.createdAt), style = T.small, color = C.text3, modifier = Modifier.weight(1f))
                        if (v.v == it.row.head) Tag("CURRENT", C.green) else TextAction("Restore", C.accentText) { restoreV = v.v }
                    }
                    if (v.rationale.isNotBlank()) Text(v.rationale, style = T.small.copy(fontSize = 13.sp), color = C.text2)
                    if (openV == v.v) {
                        val prev = versions.getOrNull(i + 1)
                        DiffView(SkillDiff.lines(prev?.body.orEmpty(), v.body), null)
                    }
                }
                Rule()
            }
            if (versions.size >= SkillLimits.VERSIONS) Text("Older versions removed.", style = T.small, color = C.text3)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (it.suggestion) PrimaryButton("Improve") { vm.go(SkillScreen.Diff(id)) } else OutlineButton("Improve") { improve = true }
            if (it.row.trust != "UNREVIEWED") OutlineButton("Test") { vm.go(SkillScreen.Test(c, id, it.row.head, it.row.source, SkillScreen.Detail(id))) }
            OutlineButton("Edit") { vm.go(SkillScreen.Edit(SkillForm("EDIT", id, c))) }
            OutlineButton(if (it.row.pinned) "Unpin" else "Pin") { vm.setPinned(id, !it.row.pinned) }
            if (pins && it.row.enabled && it.row.trust != "UNREVIEWED") OutlineButton("Add to home screen") { if (!app.caboose.surfaces.SkillIcon.add(ctx, id, it.row.name)) vm.message.value = "Your home screen did not take the icon." }
            OutlineButton("Export") { scope.launch {
                val f = try { vm.exportFile(listOf(id)) } catch (_: Exception) { null }
                if (f == null) { vm.message.value = ShareFiles.Sent.NO_FILE.why; return@launch }
                val uri = try { FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f) } catch (_: Exception) { vm.message.value = ShareFiles.Sent.NO_FILE.why; return@launch }
                if (!ShareFiles.start(ctx, Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), true)) vm.message.value = ShareFiles.Sent.NO_APP.why
            } }
            OutlineButton("Delete", color = C.accentText) { confirmDelete = true }
        }
        Spacer(Modifier.height(24.dp))
    }
    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false }, containerColor = C.surface,
        title = { Text("Delete ${it.row.name} and its ${plural(versions.size, "version")}?", style = T.bold, color = C.text) },
        text = { Text("This also removes the record of its uses.", style = T.small, color = C.text2) },
        confirmButton = { TextAction("Delete") { confirmDelete = false; vm.delete(id) } }, dismissButton = { TextAction("Cancel", C.text2) { confirmDelete = false } })
    restoreV?.let { v -> AlertDialog(onDismissRequest = { restoreV = null }, containerColor = C.surface,
        title = { Text("Restore v$v? This saves it as v${it.row.head + 1}. Nothing is lost.", style = T.bold, color = C.text) },
        confirmButton = { TextAction("Restore") { restoreV = null; vm.restore(id, v) } }, dismissButton = { TextAction("Cancel", C.text2) { restoreV = null } }) }
    if (improve) {
        var ask by remember { mutableStateOf("") }
        val cost = remember { vm.improveBy() }
        AlertDialog(onDismissRequest = { improve = false }, containerColor = C.surface, title = { Text("What should change?", style = T.bold, color = C.text) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Field(ask, "Optional", singleLine = false, label = "What to change") { ask = it }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf("Shorter", "Say better when to use it", "Fix a step").forEach { s -> Chip(s, ask == s) { ask = s } } }
                Text(cost, style = T.small, color = C.text3)
            } },
            confirmButton = { TextAction("Improve this skill") { improve = false; vm.improve(id, ask) } }, dismissButton = { TextAction("Cancel", C.text2) { improve = false } })
    }
}

@Composable
private fun DiffView(lines: List<DiffLine>, keep: Set<Int>?, onToggle: (Int) -> Unit = {}) {
    var lastHunk = -2
    Column(Modifier.fillMaxWidth()) {
        lines.forEach { l ->
            if (l.hunk >= 0 && l.hunk != lastHunk && keep != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Change ${l.hunk + 1}", style = T.label, color = C.text3, modifier = Modifier.weight(1f))
                    val on = l.hunk in keep
                    Chip("Keep", on, Modifier.heightIn(min = 48.dp)) { if (!on) onToggle(l.hunk) }
                    Spacer(Modifier.width(6.dp))
                    Chip("Drop", !on, Modifier.heightIn(min = 48.dp)) { if (on) onToggle(l.hunk) }
                }
            }
            lastHunk = l.hunk
            val word = when (l.op) { Op.Added -> "Added"; Op.Removed -> "Removed"; Op.Same -> "" }
            val off = l.hunk >= 0 && keep != null && (l.hunk in keep) != (l.op == Op.Added)
            Text((when (l.op) { Op.Added -> "+ "; Op.Removed -> "- "; Op.Same -> "  " }) + l.text,
                style = T.mono.copy(fontSize = 12.5.sp, textDecoration = if (l.op == Op.Removed || off && l.op == Op.Added) androidx.compose.ui.text.style.TextDecoration.LineThrough else null),
                color = if (off && l.op != Op.Same) C.text3 else C.text,
                modifier = Modifier.fillMaxWidth().background(if (l.op == Op.Same) androidx.compose.ui.graphics.Color.Transparent else C.surface2).padding(horizontal = 6.dp, vertical = 1.dp).semantics { if (word.isNotEmpty()) contentDescription = "$word: ${l.text}" })
        }
    }
}

@Composable
private fun ColumnScope.SkillDiffScreen(vm: SkillsVm, id: String) {
    val scope = rememberCoroutineScope()
    var base by remember { mutableStateOf<SkillFull?>(null) }
    var prop by remember { mutableStateOf<Pair<SkillSuggestionRow, Proposal>?>(null) }
    var errs by remember { mutableStateOf<List<Finding>>(emptyList()) }
    LaunchedEffect(id) { base = vm.repo.byId(id); prop = vm.repo.suggestion(id) }
    ScreenBar("Improve", leading = { IconBtn(Ic.Close, "Close") { vm.go(SkillScreen.Detail(id)) } })
    val b = base; val p = prop
    if (b == null || p == null) { Text("Nothing to review.", style = T.small, color = C.text2, modifier = Modifier.padding(16.dp)); return }
    val bodyDiff = remember(b, p) { SkillDiff.lines(b.content.body, p.second.body) }
    val hunks = SkillDiff.hunkCount(bodyDiff)
    var keep by remember(p) { mutableStateOf((0 until hunks).toSet()) }
    var keepDesc by remember(p) { mutableStateOf(true) }
    val descChanged = p.second.description != b.content.description
    val next = b.content.copy(description = if (keepDesc && descChanged) p.second.description else b.content.description, body = SkillDiff.apply(bodyDiff, keep))
    val full = b.content.copy(description = p.second.description, body = p.second.body)
    val flags = remember(p) { SkillDiff.flags(b.content, full) }
    val check = SkillRules.check(next, vm::toolState)
    val stale = p.first.baseV != b.row.head
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("${b.row.name} v${p.first.baseV}", style = T.monoB, color = C.text)
        Panel { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Tag("PROPOSED BY THE MODEL", C.amberText)
            if (p.second.why.isNotBlank()) Text("Why: ${p.second.why}", style = T.small, color = C.text)
            if (flags.isNotEmpty()) Text(flags.joinToString("  "), style = T.small, color = C.amberText)
            if (stale) Text("Skill changed since this was proposed", style = T.small, color = C.accentText)
        } }
        if (descChanged) Column {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Stencil("When to use", modifier = Modifier.padding(end = 6.dp))
                Chip("Keep", keepDesc, Modifier.heightIn(min = 48.dp)) { keepDesc = true }
                Chip("Drop", !keepDesc, Modifier.heightIn(min = 48.dp)) { keepDesc = false }
            }
            DiffView(SkillDiff.lines(b.content.description, p.second.description), null)
        }
        Stencil("Steps")
        if (hunks == 0) Text("No change to the steps.", style = T.small, color = C.text3)
        DiffView(bodyDiff, keep) { h -> keep = if (h in keep) keep - h else keep + h }
        check.first.forEach { Text(it.message, style = T.small, color = C.accentText) }
        errs.forEach { Text(it.message, style = T.small, color = C.accentText) }
        check.second.forEach { Text(it.message, style = T.small, color = C.amberText) }
    }
    ButtonPair(Modifier.padding(16.dp), gap = 10.dp) {
        OutlineButton("Not now") { vm.drop(id) }
        PrimaryButton("Approve", enabled = !stale && check.first.isEmpty() && (next.body != b.content.body || next.description != b.content.description)) {
            scope.launch { errs = vm.approve(id, next, p.first.baseV, p.second.why) }
        }
    }
}

@Composable
private fun ColumnScope.SkillReview(vm: SkillsVm, form: SkillForm) {
    val scope = rememberCoroutineScope()
    var name by remember(form) { mutableStateOf(form.content.name) }
    var desc by remember(form) { mutableStateOf(form.content.description) }
    var body by remember(form) { mutableStateOf(form.content.body) }
    var sample by remember(form) { mutableStateOf("") }
    var errs by remember(form) { mutableStateOf<List<Finding>>(emptyList()) }
    var conflict by remember(form) { mutableStateOf(false) }
    val import = form.mode == "IMPORT"
    val c = form.content.copy(name = name.trim(), description = desc.trim(), body = body)
    val (err, warn) = remember(c) { SkillRules.check(c, vm::toolState) }
    val token = SkillText.tokensOf(body)
    val title = when (form.mode) { "IMPORT" -> "Import"; "EDIT" -> "Edit skill"; else -> "Skill draft" }
    ScreenBar(title, leading = { IconBtn(Ic.Close, "Close") { if (form.id != null) vm.go(SkillScreen.Detail(form.id)) else vm.skip(form) } })
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (import) { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Tag("NOT REVIEWED", C.amberText) }; Text("Imported. Read it before it can run.", style = T.small, color = C.text2) }
        Stencil("Name")
        if (form.mode == "EDIT" || import && form.id != null) Text(name, style = T.monoB, color = C.text) else { Field(name, "weekly-report", mono = true, label = "Name") { name = it }; Text("Lowercase letters, digits and hyphens. 64 at most.", style = T.small, color = C.text3) }
        HeadingAction(heading = { Stencil("When to use") }, action = { Text("${desc.length} / 100", style = T.mono, color = if (desc.length > 100) C.amberText else C.text3) })
        Field(desc, "Build the weekly status report. Use when asked for a weekly update.", singleLine = false, label = "When to use") { desc = it }
        Text("Caboose reads only this to decide. Say what it does, then \"Use when\" and what you would ask.", style = T.small, color = C.text3)
        if (desc.length > 240) Text("Too long. Caboose may not see the end.", style = T.small, color = C.amberText) else if (desc.length > 100) Text("A model with little room sees only the first 100 letters.", style = T.small, color = C.amberText)
        Field(sample, "Check it: a phrase you would say") { sample = it }
        if (sample.isNotBlank()) {
            val sc = SkillText.score(SkillText.tokens(sample), SkillEntry(name, desc))
            Text(if (sc >= SkillText.HINT_MIN) "Caboose would think of this skill." else "Caboose would not think of this skill. Add the words you would use.", style = T.small, color = if (sc >= SkillText.HINT_MIN) C.green else C.amberText)
        }
        Row(verticalAlignment = Alignment.CenterVertically) { Stencil("Steps", modifier = Modifier.weight(1f)) }
        if (import) {
            Text("The whole text", style = T.label, color = C.text3)
            Panel { SelectionContainer { Text(form.raw.orEmpty(), style = T.mono.copy(fontSize = 12.sp), color = C.text, modifier = Modifier.padding(10.dp)) } }
        } else Field(body, "1. List this week's calendar events.", singleLine = false, mono = true, label = "Steps") { body = it }
        if (token > 500) Text("Long. A model with little room reads only the first part, so put the important steps first.", style = T.small, color = C.amberText)
        if (c.allowedTools.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Stencil("Needs")
            c.allowedTools.forEach { n -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { Text(n, style = T.mono, color = C.text); val l = vm.level(n); Tag(l ?: "NOT AVAILABLE HERE", if (l == null || l == "OFF") C.text3 else C.green) } }
            Text("The skill does not change what these tools may do.", style = T.small, color = C.text3)
        }
        if (c.files.isNotEmpty()) Column { Section("Files"); c.files.forEach { f -> Text("${f.path}  ${app.caboose.data.humanSize(f.bytes.toLong())}" + if (f.kind == "SCRIPT") "  Runs on its own, without internet." else "", style = T.mono.copy(fontSize = 12.sp), color = C.text2) } }
        form.warnings.forEach { Text(it.message, style = T.small, color = C.amberText) }
        (err + errs).distinctBy { it.message }.forEach { Text(it.message, style = T.small, color = C.accentText) }
        warn.forEach { Text(it.message, style = T.small, color = C.amberText) }
        if (import) Text("A skill cannot change what Caboose may do.", style = T.small, color = C.text3)
    }
    ButtonPair(Modifier.imePadding().padding(16.dp), gap = 10.dp, even = !import) {
        if (form.mode == "DRAFT") OutlineButton("Not now") { vm.home() }
        if (import) {
            OutlineButton("Skip") { if (form.id != null) vm.go(SkillScreen.Detail(form.id)) else vm.skip(form) }
            PrimaryButton("I read it. Enable.", enabled = err.isEmpty()) {
                if (form.id != null) { vm.review(form.id); vm.go(SkillScreen.Detail(form.id)) }
                else if (form.exists) conflict = true else scope.launch { errs = vm.enable(form, c, "keep") }
            }
        } else {
            // The text under test may differ from the saved version, so the run is not logged against it.
            OutlineButton("Test run", enabled = err.isEmpty()) { vm.go(SkillScreen.Test(c, null, 1, "LOCAL", SkillScreen.Edit(form.copy(content = c)))) }
            PrimaryButton("Save skill", enabled = err.isEmpty()) { scope.launch { errs = vm.save(form, c) } }
        }
    }
    if (conflict) AlertDialog(onDismissRequest = { conflict = false }, containerColor = C.surface,
        title = { Text("A skill named ${c.name} exists.", style = T.bold, color = C.text) },
        confirmButton = { Row { TextAction("Keep both") { conflict = false; scope.launch { errs = vm.enable(form, c, "keep") } }; TextAction("Replace") { conflict = false; scope.launch { errs = vm.enable(form, c, "replace") } } } },
        dismissButton = { TextAction("Skip", C.text2) { conflict = false; vm.skip(form) } })
}
