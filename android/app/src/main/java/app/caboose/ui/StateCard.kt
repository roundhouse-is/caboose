package app.caboose.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.caboose.agent.AgentEvent
import app.caboose.agent.FixOpt
import app.caboose.agent.SelfHelp
import app.caboose.agent.SelfHelpApp
import app.caboose.agent.ToolEnv
import app.caboose.data.AppDb
import app.caboose.data.Message
import app.caboose.data.Prefs
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A state card in the chat, drawn by the app from the same report that `app_status` returned. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StateCardRow(m: Message, onScreen: (String) -> Unit) {
    val st = remember(m.content) { SelfHelp.readState(m.content) } ?: return
    val card = remember(st) { SelfHelp.card(st) }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val edge = when (card.tone) { "red" -> C.accent; "amber" -> C.amber; "green" -> C.green; else -> C.line }
    val ground = when (card.tone) { "red" -> C.redBg; "amber" -> C.amberBg; "green" -> C.greenBg; else -> C.surface }
    val lamp = when (card.tone) { "red" -> C.accent; "amber" -> C.amber; "green" -> C.green; else -> C.text3 }
    var asking by remember(m.id) { mutableStateOf<FixOpt?>(null) }
    val fix = st.fixes.firstOrNull()
    val openLabel = if (fix != null) card.buttons.getOrNull(1) else card.buttons.getOrNull(0)
    val spoken = listOf(card.head, card.state, card.why).filter { it.isNotBlank() }.joinToString(". ")

    fun run(f: FixOpt) {
        scope.launch {
            val env = ToolEnv(ctx, AppDb.get(ctx), Prefs.get(ctx), {}, chat = "")
            val args = JsonObject(buildMap {
                put("action", JsonPrimitive(f.action))
                if (f.target.isNotEmpty()) put("target", JsonPrimitive(f.target))
            })
            SelfHelpApp.change(ctx, args, env)
        }
    }

    Column(
        Modifier.padding(start = gutter()).fillMaxWidth().clip(CardShape).background(ground).border(2.dp, edge, CardShape).padding(14.dp)
            .semantics { contentDescription = spoken },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Lamp(lamp, 10.dp)
            Stencil(card.head.uppercase(), C.text2)
        }
        if (card.state.isNotBlank()) Text(card.state, style = T.bold, color = C.text)
        if (card.jobs.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                card.jobs.forEach { row ->
                    if (bigText()) Column { Text(row.getOrElse(0) { "" }, style = T.bold, color = C.text); Text(row.getOrElse(1) { "" }, style = T.small, color = C.text) }
                    else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(row.getOrElse(0) { "" }, style = T.bold, color = C.text, modifier = Modifier.width(88.dp))
                        Text(row.getOrElse(1) { "" }, style = T.small, color = C.text, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
        if (card.why.isNotBlank()) Text(card.why, style = T.body, color = C.text)
        if (card.buttons.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val w = if (bigText()) Modifier.fillMaxWidth() else Modifier
                if (fix != null && card.buttons.firstOrNull() == fix.label) {
                    PrimaryButton(fix.label, w) { if (fix.confirms(Prefs.get(ctx).value.autoMode)) asking = fix else run(fix) }
                }
                openLabel?.let { label -> OutlineButton(label, w) { onScreen(st.screen) } }
            }
        }
        Text("From Caboose, as it is now", style = T.small, color = C.text2)
    }

    asking?.let { f ->
        AlertDialog(onDismissRequest = { asking = null }, containerColor = C.surface,
            title = { Text(f.label, style = T.bold, color = C.text) },
            text = { Text(if (f.action == "download_ear") "This downloads a file to the phone." else "This costs one search on your account.", style = T.small, color = C.text2) },
            confirmButton = { PrimaryButton("Allow once") { asking = null; run(f) } },
            dismissButton = { OutlineButton("Not now") { asking = null } })
    }
}
