package app.caboose.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.agent.Catalog

/** Says what it costs, then lists who can be asked. A tap on a name asks. [why] says why the model for second opinions was not asked. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AskAnotherSheet(app: AppVm, o: AskAnother.Offer, why: String, tokens: Int, onClose: () -> Unit, onAsk: (AskAnother.Choice) -> Unit) {
    val s by app.settings.collectAsStateWithLifecycle()
    val lists by Catalog.lists.collectAsStateWithLifecycle()
    val links by GatewayLink.all.collectAsStateWithLifecycle()
    // A server with no job is not looked at until now.
    LaunchedEffect(Unit) { s.servers.filter { it.ready && it.id !in lists }.forEach { app.watch.check(it.id) } }
    fun down(id: String) = links[id]?.link == Link.Down || links[id]?.link == Link.Refused
    val all = remember(s, lists, o, links) { AskAnother.choices(s, lists, o).filter { !down(it.server) } }
    val away = s.servers.filter { it.ready && down(it.id) }.map { s.label(it).ifBlank { "Your server" } }
    val looking = s.servers.any { it.ready && it.id !in lists && !down(it.id) }
    var whole by remember { mutableStateOf(false) }
    var words by remember { mutableStateOf("") }
    val few = remember(all) { AskAnother.short(all, s.lastAsked) }
    val shown = if (whole) AskAnother.find(all, words) else few
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        LazyColumn(Modifier.fillMaxWidth().navigationBarsPadding(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
            item("head") {
                Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Display("Ask another model", 28)
                    if (why.isNotEmpty()) Text(why, style = T.bold, color = C.text)
                    Text("The same question goes to one other model, once." + if (o.failed) "" else " Your first answer stays.", style = T.body, color = C.text)
                    Text(listOf(AskAnother.reread(tokens), "The first answer of a model can take a minute.", if (o.photo) "Models that cannot read photos are left out." else "").filter { it.isNotEmpty() }.joinToString(" "), style = T.small, color = C.text2)
                    if (whole && all.size > 12) SearchField(words, "Find a model") { words = it }
                }
            }
            items(shown, key = { it.server + "\n" + it.model }) { c ->
                Asked(c.model, AskAnother.about(c, s.lastAsked), T.monoB.copy(fontSize = 15.sp, lineHeight = 20.sp), "Ask ${c.model}") { onClose(); onAsk(c) }
            }
            if (!whole && few.size < all.size) item("all") { TextAction("All ${all.size} chat models") { whole = true } }
            item("foot") {
                Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (looking) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Lamp(C.amber, pulse = true); Text("Asking your servers what they have", style = T.small, color = C.text2) }
                    away.forEach { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Lamp(C.accent); Text("$it is not answering.", style = T.small, color = C.text2) } }
                    if (shown.isEmpty() && !looking && away.isEmpty()) Text(if (words.isNotBlank()) "No model has that name." else "Your server lists no other chat model" + if (o.photo) " that reads photos." else ".", style = T.small, color = C.text)
                }
            }
        }
    }
}

@Composable
private fun Asked(name: String, about: String, style: TextStyle, said: String = name, onAsk: () -> Unit) =
    Column(Modifier.fillMaxWidth().focusRing(CardShape).clickable(role = Role.Button, onClickLabel = "Ask", onClick = onAsk).clearAndSetSemantics { contentDescription = said + if (about.isBlank()) "" else ". $about" }) {
        Column(Modifier.heightIn(min = 56.dp).padding(vertical = 8.dp), verticalArrangement = Arrangement.Center) {
            Text(name, style = style, color = C.text)
            if (about.isNotBlank()) Text(about, style = T.small, color = C.text2)
        }
        Rule()
    }

/** Stands above an answer that did not come from the usual model, so that two answers are never taken for one. [first]: it is the only one. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AnotherAnswer(model: String, server: String, first: Boolean = false) = Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Rule()
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.Center) {
        Stencil(if (first) "Answered by" else "Another answer, by", C.text2, Modifier.align(Alignment.CenterVertically))
        Text(model, style = T.monoB, color = C.text)
        if (server.isNotBlank()) Text("on $server", style = T.small, color = C.text2, modifier = Modifier.align(Alignment.CenterVertically))
    }
}
