package app.caboose.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.data.*
import kotlinx.coroutines.launch

/** Everything Caboose remembers, pushed over Chats. The phone's backup place lives at the foot. */
@Composable
fun MemoryPage(onBack: () -> Unit, onBackup: () -> Unit) {
    val ctx = LocalContext.current
    val dao = remember { AppDb.get(ctx).dao() }
    val scope = rememberCoroutineScope()
    val mems by dao.memories().collectAsStateWithLifecycle(emptyList())
    val paid by remember { AppDb.get(ctx).bills().all() }.collectAsStateWithLifecycle(emptyList())
    val payees = remember(paid) { app.caboose.bills.BillMemory.payees(paid) }
    val notSuggested by remember { app.caboose.notforme.NotSuggestedStore.places(ctx) }.collectAsStateWithLifecycle(emptyList())
    val s by Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    var draft by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<Memory?>(null) }
    val big = bigText()
    fun forget(m: Memory) = scope.launch {
        dao.deleteMemory(m.id)
        if (snack.offerUndo(ctx, "Forgot: " + app.caboose.agent.shorten(m.text, 40))) dao.insert(m)
    }
    fun add() = scope.launch {
        val text = draft.trim()
        if (text.isNotEmpty()) {
            dao.insert(Memory(text = text, source = "you", createdAt = System.currentTimeMillis()))
            draft = ""
        }
    }
    Box(Modifier.fillMaxSize().background(C.bg)) {
        Column(Modifier.fillMaxSize()) {
            ScreenBar("Memory", calm = true, leading = { IconBtn(Ic.Back, "Back", onClick = onBack) })
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Section("Remembered \u00b7 ${mems.size}", modifier = Modifier.padding(top = 6.dp))
                if (big) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        MemoryAddField(draft, { draft = it }, Modifier.fillMaxWidth())
                        OutlineButton("Add", Modifier.fillMaxWidth(), enabled = draft.isNotBlank()) { add() }
                    }
                } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MemoryAddField(draft, { draft = it }, Modifier.weight(1f))
                    OutlineButton("Add", enabled = draft.isNotBlank()) { add() }
                }
                if (mems.isEmpty()) Text("Nothing remembered yet. Add a fact above.", style = T.body, color = C.text2)
                mems.forEach { m ->
                    key(m.id) { MemoryRow(m, { scope.launch { dao.update(m.copy(pinned = !m.pinned)) } }, { forget(m) }, { t -> scope.launch { dao.update(m.copy(text = t)) } }) }
                }
                if (payees.isNotEmpty()) {
                    Section("Kept payees \u00b7 ${payees.size}", modifier = Modifier.padding(top = 12.dp))
                    Text("Payees and accounts you chose to keep from bills. They warn you when an account changes. They stay on this phone and in a locked backup, and no server gets them.", style = T.small, color = C.text2)
                    payees.forEach { p -> key(p.name, p.account) { PayeeRow(p) { scope.launch { AppDb.get(ctx).bills().forget(p.name, p.account) } } } }
                }
                if (notSuggested.isNotEmpty()) {
                    Section(app.caboose.notforme.NotForMe.partTitle(notSuggested.size), modifier = Modifier.padding(top = 12.dp))
                    Text(app.caboose.notforme.NotForMe.PART_LINE, style = T.small, color = C.text2)
                    Panel {
                        notSuggested.forEachIndexed { i, p ->
                            if (i > 0) Rule()
                            key(p.id) {
                                Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(p.name, style = T.bold, color = C.text)
                                    if (p.address.isNotBlank()) Text(p.address, style = T.small, color = C.text2)
                                    if (p.reason.isNotBlank()) Text(p.reason, style = T.small, color = C.text2)
                                    Box(Modifier.offset(x = (-2).dp)) {
                                        TextAction(app.caboose.notforme.NotForMe.SUGGEST_AGAIN, C.text, "${app.caboose.notforme.NotForMe.SUGGEST_AGAIN}: ${p.name}") {
                                            scope.launch { val undo = app.caboose.notforme.NotSuggestedStore.remove(ctx, p); if (snack.offerUndo(ctx, app.caboose.notforme.NotForMe.againNote(p.name))) undo() }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                Panel(Modifier.padding(top = 6.dp).clickable(onClick = onBackup)) {
                    Column(Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (!big) Image(androidx.compose.ui.graphics.vector.rememberVectorPainter(Ic.Lock), null, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(C.text), modifier = Modifier.size(22.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Stored on this\u00A0phone", style = T.bold, color = C.text)
                                Text(if (s.lastBackup > 0) "Last backup ${whenLabel(s.lastBackup)}" + (if (BackupPlan.fails(s)) ". New ones do not work" else "") else if (BackupPlan.fails(s)) "Backups do not work" else "Not backed up yet", style = T.small, color = C.text2)
                            }
                            if (!big) Text("Backup", style = T.bold.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold), color = C.accentText)
                        }
                        if (big) TextAction("Backup", C.accentText) { onBackup() }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
        PassingMessage(snack, Modifier.align(Alignment.BottomCenter).padding(16.dp))
    }
    editing?.let { m ->
        WriteDialog("Edit memory", "What to remember", m.text, onClose = { editing = null }) { t ->
            if (t.isNotBlank()) scope.launch { dao.update(m.copy(text = t.trim())) }
            editing = null
        }
    }
}

@Composable
private fun MemoryAddField(value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.heightIn(min = 56.dp).border(2.dp, C.edge, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 12.dp), contentAlignment = Alignment.CenterStart) {
        if (value.isEmpty()) Text("Add something to remember", style = T.body, color = C.text3, maxLines = if (bigText()) 2 else 1, overflow = TextOverflow.Ellipsis)
        BasicTextField(value, onChange, textStyle = T.body.copy(color = C.text), cursorBrush = SolidColor(C.accent), maxLines = 4,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Something to remember" })
    }
}
