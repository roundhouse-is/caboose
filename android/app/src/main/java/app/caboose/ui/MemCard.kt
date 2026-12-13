package app.caboose.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.mem.*
import java.time.LocalDate

/** A glance at Working Memory on an empty chat. It reads Mem once and draws nothing unless Mem is on, reachable and has content. */
@Composable
fun WorkingMemoryCard(prefs: Prefs, s: Settings, onShown: (Boolean) -> Unit, onUse: (String) -> Unit) {
    val today = remember { LocalDate.now().toString() }
    var card by remember { mutableStateOf<MemHub.Card?>(null) }
    var open by remember { mutableStateOf(false) }
    val on = MemHub.active(s) && s.memCard && s.memHideDay != today
    LaunchedEffect(on, s.memUrl, s.memSpace) { card = if (on) MemHub.card(prefs.value) else null }
    LaunchedEffect(on && card != null) { onShown(on && card != null) }
    DisposableEffect(Unit) { onDispose { onShown(false) } }
    val c = card?.takeIf { on } ?: return
    // Large text leaves less room for the suggestions below.
    val lines = if (LocalDensity.current.fontScale > 1.5f) 2 else MemText.LINES
    Panel(Modifier.padding(bottom = 12.dp)) {
        Column(Modifier.clickable(onClickLabel = "Read all") { open = true }.padding(start = 14.dp, end = 6.dp, bottom = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { FitLabel("WORKING MEMORY", T.label, C.text3) }
                TextAction("Hide today", C.text2) { prefs.update { it.copy(memHideDay = today) } }
            }
            Column(Modifier.padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { c.lines.take(lines).forEach { OneLine(it) } }
        }
    }
    if (open) MemSheet(s, c, onClose = { open = false }) { open = false; onUse(c.lines.first()) }
}

/** One line however large the text is, cut after a word. A screen reader gets all of it. */
@Composable
private fun OneLine(text: String) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val measure = rememberTextMeasurer()
    val style = T.small; val room = constraints.maxWidth; val density = LocalDensity.current
    val shown = remember(text, room, density) { MemText.fit(text) { measure.measure(it, style, maxLines = 1, softWrap = false).size.width <= room } }
    Text(shown, style = style, color = C.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { contentDescription = text })
}

/** All of Working Memory. A memory it names opens in a sheet above this one, so going back leads here. */
@Composable
private fun MemSheet(s: Settings, c: MemHub.Card, onClose: () -> Unit, onUse: () -> Unit) {
    var id by remember { mutableStateOf<String?>(null) }
    val links = remember { OwnLinks(MemText.MEMORY) { id = MemText.memoryId(it) } }
    Sheet(onClose) {
        Display("Working memory", 28)
        Markdown(c.text, own = links)
        TextAction("Use as context", onClick = onUse)
    }
    id?.let { one ->
        Sheet({ id = null }) {
            var hit by remember(one) { mutableStateOf<MemHit?>(null) }
            var line by remember(one) { mutableStateOf("Opening") }
            LaunchedEffect(one) { hit = MemHub.memory(s, one); line = "This memory could not be opened." }
            val m = hit
            if (m == null) Text(line, style = T.body, color = C.text2)
            else {
                if (m.title.isNotBlank()) Text(m.title, style = T.bold, color = C.text)
                Markdown(MemText.clean(m.content), own = links)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Sheet(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
