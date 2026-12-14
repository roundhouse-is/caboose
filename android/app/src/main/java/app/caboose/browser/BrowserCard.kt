package app.caboose.browser

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import app.caboose.data.AppDb
import app.caboose.ui.ApprovalButtons
import app.caboose.ui.ButtonPair
import app.caboose.ui.C
import app.caboose.ui.CardShape
import app.caboose.ui.Display
import app.caboose.ui.Lamp
import app.caboose.ui.OutlineButton
import app.caboose.ui.Panel
import app.caboose.ui.PrimaryButton
import app.caboose.ui.Stencil
import app.caboose.ui.T
import app.caboose.ui.TextAction
import app.caboose.ui.focusRing
import app.caboose.ui.rememberWin
import app.caboose.ui.wholeSheet

/** The browser as the chat [chat] shows it: its own task, and one line for those of other chats. The steps also stay in the thread as tool steps. */
@Composable
fun BrowserCard(chat: String?) {
    val modes by remember { Browser.modes }.collectAsState(emptyList())
    val (mine, others) = modes.partition { it.first.chat.isNotEmpty() && it.first.chat == chat }
    mine.forEach { (t, _) -> key(t.id) { TaskCard(t, null) } }
    OtherTasks(others, alone = mine.isEmpty())
}

/** One task. [name]: its chat, where that is not the one on the screen. The text gives way and scrolls, so that the buttons stay whole on a small screen with large text. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TaskCard(t: BrowserTask, name: String?, onOpen: () -> Unit = {}) {
    val ui by t.ui.collectAsState(); val still by t.still.collectAsState()
    if (!ui.mode.active) return
    val big = rememberWin().bigFont
    val screen = LocalConfiguration.current.screenHeightDp.dp
    val high = when {
        ui.approval == null -> screen * if (big) 0.33f else 0.25f
        // A question has to be read whole, so it gets more room, less what its buttons and the bars need in large letters.
        big -> (screen - 530.dp).coerceIn(110.dp, screen * 0.4f)
        else -> screen * 0.4f
    }
    val about = name ?: "Browser"
    Panel(if (name == null) Modifier.padding(horizontal = 16.dp, vertical = 8.dp) else Modifier, border = if (ui.mode == Mode.Queued) C.edge else C.amber) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(Modifier.heightIn(max = high).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth().clearAndSetSemantics { liveRegion = LiveRegionMode.Polite; contentDescription = "$about. ${ui.mode.tag.lowercase()}" + if (ui.mode.needsYou) ". ${ui.doing()}" else "" }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Lamp(if (ui.mode == Mode.Queued) C.text3 else C.amber, pulse = ui.mode == Mode.Running)
                    if (name == null || big) Stencil(if (name == null) about else "", color = C.text, modifier = Modifier.weight(1f)) else Text(name, style = T.bold, color = C.text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Stencil(ui.mode.tag, color = C.text2)
                }
                // Beside the state there is no room for a name in large letters, and the names tell the tasks apart.
                if (name != null && big) Text(name, style = T.bold, color = C.text, modifier = Modifier.clearAndSetSemantics { })
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (ui.site.isNotBlank() && ui.approval == null) Text(ui.site, style = T.mono, color = C.text2, maxLines = if (big) 2 else 1, overflow = TextOverflow.Ellipsis)
                        val a = ui.approval
                        if (a == null) Text(ui.doing(), style = if (ui.mode.needsYou) T.bold else T.small, color = C.text)
                        else { (listOf(a.head) + a.rest).forEach { Text(it, style = T.bold, color = C.text) }; Text(a.consequence, style = T.small, color = C.text2) }
                    }
                    // Large letters need the width, and the words say the same.
                    if (!big) still?.let { Image(it.asImageBitmap(), null, Modifier.size(64.dp, 84.dp).clip(RoundedCornerShape(6.dp)).border(BorderStroke(1.dp, C.line), RoundedCornerShape(6.dp)), alignment = Alignment.TopCenter, contentScale = ContentScale.Crop) }
                }
            }
            // Before the first page there is nothing to open.
            if (ui.approval == null) ButtonPair {
                val open = { onOpen(); Browser.show(t) }
                if (ui.mode == Mode.Yours) { OutlineButton("Stop", spoken = "Stop Caboose") { t.stop() }; PrimaryButton("Open", onClick = open) }
                else { if (ui.drawn) OutlineButton("Open", onClick = open); PrimaryButton("Stop", spoken = "Stop Caboose") { t.stop() } }
            }
        }
        ui.approval?.let { a ->
            ApprovalButtons(always = null, onNo = { t.answer(a, BrowserTask.NO) }, onAlways = {}, onYes = { t.answer(a, BrowserTask.ONCE) })
            FlowRow(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, bottom = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                if (a.always) TextAction("Always for this site", C.text) { t.answer(a, BrowserTask.ALWAYS) }
                if (ui.drawn) TextAction("See the page", C.text) { onOpen(); Browser.show(t) }
                TextAction("Stop", C.accentText, "Stop Caboose") { t.stop() }
            }
        }
    }
}

/** What the line about other chats says. [more]: this chat has a task of its own above it. */
internal fun othersLine(modes: List<Mode>, more: Boolean): String {
    val n = modes.size; val you = modes.count { it.needsYou }
    val need = if (you == 1) "needs you" else "need you"
    return "$n ${if (more) "more " else ""}browser task${if (n == 1) "" else "s"}" + when (you) { 0 -> ""; n -> " $need"; else -> ", $you $need" }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OtherTasks(others: List<Pair<BrowserTask, Mode>>, alone: Boolean) {
    var listed by remember { mutableStateOf(false) }
    if (others.isNotEmpty()) {
        val you = others.any { it.second.needsYou }; val words = othersLine(others.map { it.second }, !alone)
        Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().clip(CardShape).background(if (you) C.amberBg else C.surface).border(1.dp, if (you) C.amber else C.line, CardShape)
            .heightIn(min = 48.dp).focusRing(CardShape).clickable(onClickLabel = "Show them", role = Role.Button) { listed = true }.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Lamp(C.amber, pulse = !you); Text(words, style = T.small, color = C.text, modifier = Modifier.weight(1f)); Text("Show", style = T.bold, color = C.text, modifier = Modifier.clearAndSetSemantics { })
        }
    }
    if (listed) {
        val all by remember { Browser.modes }.collectAsState(null)
        LaunchedEffect(all) { if (all?.isEmpty() == true) listed = false }
        ModalBottomSheet(onDismissRequest = { listed = false }, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Display("Browser tasks", 24)
                // What needs the person comes first, what waits its turn last.
                all.orEmpty().sortedBy { (_, m) -> if (m.needsYou) 0 else if (m == Mode.Queued) 2 else 1 }.forEach { (t, _) -> key(t.id) { TaskCard(t, nameOf(t)) { listed = false } } }
            }
        }
    }
}

/** The name of the chat of [t]. */
@Composable
internal fun nameOf(t: BrowserTask): String {
    val db = AppDb.get(LocalContext.current)
    val name by produceState(if (t.temporary) "Temporary chat" else "", t) { if (!t.temporary && t.chat.isNotEmpty()) db.dao().conversationFlow(t.chat).collect { value = it?.title.orEmpty() } }
    return name.ifBlank { "A chat" }
}
