package app.caboose.ui

import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.foundation.Image
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.agent.Caps
import app.caboose.agent.ToolStep
import app.caboose.data.AppDb
import app.caboose.data.plural
import app.caboose.skills.*
import kotlinx.coroutines.launch

/** Draft cards and receipt lines for the skill steps of one answer. */
@Composable
fun SkillChat(steps: List<ToolStep>, onOpen: () -> Unit) {
    val ctx = LocalContext.current
    val dao = remember { AppDb.get(ctx).skills() }
    val rows by dao.skills().collectAsStateWithLifecycle(emptyList())
    val sugg by dao.suggestions().collectAsStateWithLifecycle(emptyList())
    val vm: SkillsVm = androidx.lifecycle.viewmodel.compose.viewModel()
    steps.forEach { st ->
        SkillOffer.draftOf(st.name, st.args, st.result)?.let { d ->
            var discarded by rememberSaveable(st.id) { mutableStateOf(false) }
            val row = rows.firstOrNull { it.name == d.name }
            // Only this card's own proposal. One prepared from use never shows in a chat.
            val pending = row != null && sugg.any { s -> s.skillId == row.id && SkillRepo.read(s)?.let { it.description == d.description && it.body == d.body } == true }
            val saved = row != null && !pending
            Panel(border = if (saved) C.green else if (discarded) C.line else C.amber) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Lamp(if (discarded) C.text3 else if (saved) C.green else C.amber, 10.dp)
                        Stencil("Skill draft"); Text(if (discarded) "DISCARDED" else if (saved) "SAVED" else "DRAFT", style = T.label.copy(fontSize = 10.sp), color = C.text3)
                    }
                    Text(d.name, style = T.monoB, color = C.text)
                    Text(d.description, style = T.small, color = C.text2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("${plural(d.steps, "step")}. " + if (discarded) "Draft discarded." else if (saved) "Skill saved: ${d.name} v${row?.head}." else "Not saved.", style = T.small, color = C.text3)
                    if (!discarded && !saved) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PrimaryButton("Review and save") { SkillsBridge.request.value = SkillsBridge.Open.Draft(d); onOpen() }
                        OutlineButton("Not now") { discarded = true }
                    } else if (saved && row != null) TextAction("Open") { SkillsBridge.request.value = SkillsBridge.Open.Skill(row.id); onOpen() }
                }
            }
        }
    }
    // One receipt per skill per answer.
    steps.mapNotNull { SkillOffer.loadedOf(it.name, it.result)?.let { l -> l to it } }.distinctBy { it.first.first }.forEach { (l, st) ->
        val (name, v) = l
        var vote by rememberSaveable(st.id) { mutableStateOf(0) }
        var note by rememberSaveable(st.id) { mutableStateOf("") }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.heightIn(min = 48.dp).clickable { rows.firstOrNull { it.name == name }?.let { r -> SkillsBridge.request.value = SkillsBridge.Open.Skill(r.id); onOpen() } }, contentAlignment = Alignment.Center) {
                    Box(Modifier.border(2.dp, C.line, androidx.compose.foundation.shape.RoundedCornerShape(2.dp)).padding(horizontal = 6.dp, vertical = 3.dp)) { Text("$name v$v", style = T.monoB.copy(fontSize = 12.sp), color = C.text) }
                }
                // A Nowledge Mem skill keeps no usage here, so there is nothing to vote on.
                if (vote == 0 && rows.none { it.name == name }) Unit
                else if (vote == 0) { TextAction("Helped", C.text2) { vote = 1; vm.thumb(name, v, true) }; TextAction("Not quite", C.text2) { vote = -1 } }
                else Text(if (vote == 1) "Helped" else "Not quite", style = T.small, color = C.text3)
            }
            if (vote == -1) Row(verticalAlignment = Alignment.CenterVertically) {
                Field(note, "What went wrong?", Modifier.weight(1f)) { note = it.take(200) }
                TextAction("Send") { vm.thumb(name, v, false, note); vote = -2 }
            }
            st.result.lines().getOrNull(1)?.takeIf { it.startsWith("needs: ") }?.removePrefix("needs: ")?.split(", ")?.forEach { n ->
                val tool = n.substringBefore(" (")
                Text("Needs $tool. " + if (n.endsWith("(off)")) "It is off." else "It is not installed.", style = T.small, color = C.amberText)
            }
        }
    }
}

/** What a chat opened from the icon of a skill shows before its first message. */
@Composable
fun SkillStartNote(f: SkillFull) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Stencil("Skill")
        Display(SkillStart.title(f.row.name), 40)
        Text(f.content.description, style = T.body, color = C.text2)
    }
}

/** The line under a finished multi-step answer. Drawn by the client with no model tokens. */
@Composable
fun SkillOfferLine(m: app.caboose.data.Message, steps: List<ToolStep>, onSave: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { SkillPrefs.get(ctx) }
    val offerOn by prefs.offer.collectAsStateWithLifecycle()
    val pairs = steps.map { it.name to it.status }
    var visible by remember(m.id) { mutableStateOf(SkillOffer.show(pairs, steps.any { it.status == "failed" } || m.kind == "error", offerOn, prefs.mutedUntil, System.currentTimeMillis(), prefs.wasOffered(m.conversationId))) }
    LaunchedEffect(visible) { if (visible) prefs.markOffered(m.conversationId) }
    if (!visible) return
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("This took ${SkillOffer.count(pairs)} steps. Save it as a skill?", style = T.small, color = C.text2, modifier = Modifier.weight(1f))
        TextAction("Save as skill") { prefs.accepted(); visible = false; onSave() }
        TextAction("No", C.text2) { prefs.dismissed(System.currentTimeMillis()); visible = false }
    }
}

/** The row at the top of the Tools tab. Absent when no model on the server can use tools. */
@Composable
fun SkillsRow(caps: Caps, onClick: () -> Unit) {
    if (!caps.skills) return
    val ctx = LocalContext.current
    val dao = remember { AppDb.get(ctx).skills() }
    val rows by dao.skills().collectAsStateWithLifecycle(emptyList())
    val sugg by dao.suggestions().collectAsStateWithLifecycle(emptyList())
    val mem by dao.memCacheFlow().collectAsStateWithLifecycle(emptyList())
    val on by SkillPrefs.get(ctx).on.collectAsStateWithLifecycle()
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Lamp(if (!on) C.text3 else if (sugg.isNotEmpty()) C.amber else C.green, 10.dp)
        Column(Modifier.weight(1f)) {
            Text(if (on) "Skills" else "Skills, off", style = T.body, color = C.text)
            Text(when { !on -> "Caboose does not use them"; rows.isEmpty() && mem.isEmpty() -> "None saved yet"; else -> "${rows.size} saved" + (if (mem.isNotEmpty()) ", ${mem.size} in Mem" else "") + if (sugg.isNotEmpty()) ", ${plural(sugg.size, "suggestion")} ready" else "" }, style = T.small.copy(fontSize = 13.sp), color = C.text3)
        }
        Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text3), modifier = Modifier.size(18.dp))
    }
    Rule()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SkillsSettings(caps: Caps) {
    val ctx = LocalContext.current
    val prefs = remember { SkillPrefs.get(ctx) }
    val on by prefs.on.collectAsStateWithLifecycle()
    val offer by prefs.offer.collectAsStateWithLifecycle()
    val vm: SkillsVm = androidx.lifecycle.viewmodel.compose.viewModel()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!caps.skills) { Text("Skills need a model that can use tools.", style = T.small, color = C.text2); return@Column }
        SwitchRow("Use skills", on) { prefs.setOn(it) }
        SwitchRow("Offer to save skills", offer) { prefs.setOffer(it) }
        val every by prefs.suggestEvery.collectAsStateWithLifecycle()
        Text("Suggest improvements", style = T.body, color = C.text)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SuggestRule.CHOICES.forEach { n -> Chip(if (n == 0) "Off" else "After $n uses", every == n) { prefs.setSuggestEvery(n); if (n == 0) SkillCheckWorker.cancel(ctx) } }
        }
        Text("Caboose checks a skill after that many uses. If it went wrong often, it prepares a suggestion. It never changes a skill by itself.", style = T.small, color = C.text3)
        val s by app.caboose.data.Prefs.get(ctx).flow.collectAsStateWithLifecycle()
        if (every > 0 && app.caboose.agent.Catalog.models.isNotEmpty() && SkillImprove.autoPick(s) == null) Text("This server has no small model, so nothing is checked.", style = T.small, color = C.amberText)
        TextAction("Forget the record of uses", C.accentText) { vm.clearUsage() }
    }
}
