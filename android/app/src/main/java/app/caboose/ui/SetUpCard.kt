package app.caboose.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.agent.ToolStep
import app.caboose.data.AppDb
import app.caboose.skills.SetUpDesk
import app.caboose.skills.SetUpLink
import app.caboose.skills.SetupOffer
import app.caboose.skills.SkillsBridge
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** The one card of `set_up_from_link`: the offer, or the receipt once it is set up. Its state comes from what is stored, see [SetUpLink.state]. */
@Composable
fun SetUpCard(steps: List<ToolStep>, onSkills: () -> Unit, onSetUp: (ToolStep) -> Job) {
    val st = steps.lastOrNull { it.setup != null } ?: return
    val o = st.setup ?: return
    val ctx = LocalContext.current
    val db = remember { AppDb.get(ctx) }
    val servers by db.dao().servers().collectAsStateWithLifecycle(null)
    val skills by db.skills().skills().collectAsStateWithLifecycle(null)
    val have = servers ?: return; val rows = skills ?: return
    var dismissed by rememberSaveable(st.id) { mutableStateOf(false) }
    var busy by remember(st.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val row = o.skill?.let { k -> rows.firstOrNull { it.name == k.name } }
    val server = o.service?.let { SetUpLink.server(have, it, o.made) }
    val state = SetUpLink.state(o.service != null, o.skill != null, server != null, row != null, dismissed)
    when (state) {
        SetUpLink.State.Dismissed -> Text(SetUpLink.NOT_SET_UP, style = T.small, color = C.text3, modifier = Modifier.testTag("setup-card"))
        SetUpLink.State.Offer -> Offer(o, busy, onNo = { dismissed = true }) {
            busy = true
            scope.launch { try { onSetUp(st).join() } finally { busy = false } }
        }
        SetUpLink.State.Receipt -> Receipt(o, if (busy) null else SetUpLink.takeOut(o, server?.id, row?.id, row?.head ?: 0), skillOn = row?.trust == "REVIEWED", onUndo = { scope.launch { SetUpDesk.undo(ctx, o) } }) {
            row?.let { SkillsBridge.request.value = SkillsBridge.Open.Review(it.id); onSkills() }
        }
    }
}

@Composable
private fun Part(heading: String, name: String, line: String, mono: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Stencil(heading)
        Text(name, style = T.bold, color = C.text)
        Text(line, style = T.small, color = C.text2)
        if (mono != null) Text(mono, style = T.mono, color = C.text3)
    }
}

@Composable
private fun Offer(o: SetupOffer, busy: Boolean, onNo: () -> Unit, onYes: () -> Unit) {
    val big = bigText()
    Panel(Modifier.testTag("setup-card")) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(SetUpLink.title(o), style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text, modifier = Modifier.semantics { heading() })
                // The newer-service reason is why only the skill is offered, so it stays at every size.
                if (!big || (o.service == null && o.newer)) Text(SetUpLink.note(o), style = T.small, color = C.text2)
            }
            o.service?.let { s -> Rule(); Part("Service", s.name, SetUpLink.serviceLine(s), s.url.toHttpUrlOrNull()?.host) }
            o.skill?.let { k -> Rule(); Part("Skill", k.name, SetUpLink.skillLine(k, large = big)) }
            ButtonPair(even = false) {
                OutlineButton(SetUpLink.NOT_NOW, Modifier.heightIn(min = 52.dp), enabled = !busy, onClick = onNo)
                PrimaryButton(SetUpLink.button(o), enabled = !busy, onClick = onYes)
            }
        }
    }
}

@Composable
private fun Receipt(o: SetupOffer, take: SetUpLink.TakeOut?, skillOn: Boolean, onUndo: () -> Unit, onRead: () -> Unit) {
    Panel(Modifier.testTag("setup-card"), border = C.green, fill = C.greenBg) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            o.service?.let { s -> Done(true, SetUpLink.serviceDone(s), SetUpLink.serviceDoneLine(s, o.auto)) }
            o.skill?.let { k -> Done(skillOn, SetUpLink.skillDone(k, skillOn), if (skillOn) null else SetUpLink.SKILL_DONE_LINE) }
            if (!take?.stays.isNullOrEmpty()) Text(take!!.stays, style = T.small, color = C.text2)
            val undo = take == null || take.service || take.skill
            if (undo || o.skill != null && !skillOn) ButtonPair(even = false) {
                if (undo) OutlineButton(SetUpLink.UNDO, Modifier.heightIn(min = 52.dp), enabled = take != null, onClick = onUndo)
                if (o.skill != null && !skillOn) PrimaryButton(SetUpLink.READ_IT, onClick = onRead)
            }
        }
    }
}

/** A filled lamp for what works now, a hollow one for what waits for the person. */
@Composable
private fun Done(on: Boolean, title: String, line: String?) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        // Centred on the first line of the title, at every text size.
        val top = with(androidx.compose.ui.platform.LocalDensity.current) { (T.bold.lineHeight.toDp() - 10.dp) / 2 }
        Box(Modifier.padding(top = top).size(10.dp).then(if (on) Modifier.background(C.green, CircleShape) else Modifier.border(2.dp, C.text2, CircleShape)))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = T.bold, color = C.text)
            if (line != null) Text(line, style = T.small, color = C.text2)
        }
    }
}
