package app.caboose.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import app.caboose.agent.ContextEngine
import app.caboose.agent.Gates
import app.caboose.computer.CardList
import app.caboose.computer.CardLists
import app.caboose.computer.ComputerCall
import app.caboose.computer.ComputerCallShowListInner
import app.caboose.computer.ComputerDesk
import app.caboose.computer.ComputerPageWords
import app.caboose.computer.ComputerStanding
import app.caboose.computer.ComputerTools
import app.caboose.computer.ComputerWhy
import app.caboose.computer.ComputerWords
import app.caboose.computer.ComputerWorkState
import app.caboose.computer.ComputerWebsites
import app.caboose.computer.JobFace
import app.caboose.computer.JobNote
import app.caboose.computer.JobNotes
import app.caboose.computer.JobRun
import app.caboose.computer.JobTap
import app.caboose.computer.SignInNote
import app.caboose.computer.BrowserLinks
import app.caboose.data.Message
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What goes on at a computer, or went on there. It follows the computer as long as it is on the screen, and says at once what is known. */
@Composable
fun JobCardRow(m: Message) {
    val kept = remember(m.content) { JobNote.of(m.content) } ?: return
    val ctx = LocalContext.current
    val desk = remember(kept.computer) { ComputerDesk.of(ctx, kept.computer) }
    val view by desk.view.collectAsState()
    val work = remember(view, kept) { desk.work(kept.work) }
    // The app was closed while it began, and the computer knows nothing of it: the same one can be asked for again.
    val note = if (work == null && kept.last == null && kept.refused == null && view.reach == ComputerDesk.Reach.Here && kept.work !in JobRun.starts) kept.copy(refused = ComputerWhy.Unreachable) else kept
    val until = ((work ?: note.last)?.state as? ComputerWorkState.NeedsOk)?.content?.until
    var now by remember { mutableLongStateOf(System.currentTimeMillis() / 1000) }
    LaunchedEffect(until) { now = System.currentTimeMillis() / 1000; until?.let { delay(maxOf(0, it - now) * 1000 + 1000); now = System.currentTimeMillis() / 1000 } }
    val here = view.reach == ComputerDesk.Reach.Here || view.reach == ComputerDesk.Reach.Asking
    val face = JobFace.of(note, work, here, view.computer?.access == ComputerStanding.In, now)
    val open = face.tone == JobFace.Tone.Going || face.tone == JobFace.Tone.Asks || note.refused != null && work == null
    if (open && view.computer != null) LaunchedEffect(desk) { desk.watch() }
    LaunchedEffect(work) { if (work != null && work != note.last) JobNotes.change(ctx, note.work) { it.copy(last = work) } }

    var busy by remember { mutableStateOf<JobTap?>(null) }
    var said by remember { mutableStateOf<ComputerDesk.Said?>(null) }
    val card = (work?.state as? ComputerWorkState.NeedsOk)?.content
    var list by remember(card?.ok) { mutableStateOf<CardList?>(null) }
    val gates by Gates.openFlow.collectAsState()
    // It goes on when the chat is left: a yes must reach the computer.
    fun tap(t: JobTap) {
        if (busy != null) return
        busy = t; said = null
        ContextEngine.scope.launch { try {
            if (t == JobTap.ShowList) card?.let { c -> list = CardLists { w, after -> desk.hear(ComputerCall.ShowList(ComputerCallShowListInner(w, after))).result }.next(note.work, c, list) ?: list.also { said = ComputerDesk.Said.NotReached } }
            else said = JobNotes.tap(ctx, m, note, t, list)
        } finally { busy = null } }
    }
    JobCard(face, yes = card?.let(ComputerTools::yes), always = gates.firstOrNull { it.gate.work == note.work && it.gate.tool.isNotEmpty() }?.let { "Always for this tool" }, other = gates.firstOrNull { it.gate.work == note.work }?.gate?.other?.label, busy = busy, list = list,
        fault = said?.let { ComputerPageWords.said(it, ComputerWords.name(note.name), now) }?.let { "${it.title} ${it.rest}".trim() }, onAlways = { JobNotes.always(ctx, note.work) }, onOther = { JobNotes.other(note.work) }, onTap = ::tap)
}

@Composable
fun JobCard(face: JobFace, yes: String? = null, always: String? = null, /** The other folder that may be meant. */ other: String? = null, busy: JobTap? = null, list: CardList? = null, fault: String? = null, onAlways: () -> Unit = {}, onOther: () -> Unit = {}, onTap: (JobTap) -> Unit = {}) {
    val asks = face.tone == JobFace.Tone.Asks
    Column(Modifier.fillMaxWidth().padding(start = gutter()).clip(CardShape).background(C.surface).border(if (asks) 2.dp else 1.dp, if (asks) C.amber else C.edge, CardShape)
        .semantics { if (asks) liveRegion = LiveRegionMode.Polite }) {
        Column(Modifier.fillMaxWidth().then(if (asks) Modifier.background(C.amberBg) else Modifier).padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Lamp(when (face.tone) { JobFace.Tone.Going, JobFace.Tone.Asks -> C.amber; JobFace.Tone.Done -> C.green; JobFace.Tone.Bad -> C.accent; JobFace.Tone.Over -> C.text3 }, pulse = face.tone == JobFace.Tone.Going || asks)
                Text(face.title, style = T.bold, color = C.text, modifier = Modifier.weight(1f).semantics { heading() })
            }
            face.lines.forEach { Text(it, style = T.small, color = if (asks) C.text else C.text2) }
        }
        val rows = list?.moves?.map { "${it.from.substringAfterLast('/')} to ${it.to}" }?.let { r -> if (list.count > r.size) r + "and ${list.count - r.size} more" else r } ?: face.rows
        rows.forEach { row -> Rule(); Text(row, style = T.small, color = C.text, modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(horizontal = 14.dp, vertical = 10.dp)) }
        val more = JobTap.ShowList in face.taps && (list == null || list.more != null)
        if (rows.isNotEmpty() && (more || face.taps.isNotEmpty() || fault != null)) Rule()
        fault?.let { Text(it, style = T.small, color = C.accentText, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) }
        if (more) Row(Modifier.padding(horizontal = 6.dp)) { TextAction(if (busy == JobTap.ShowList) "Getting the list" else if (list == null) "Show the whole list" else "Show more", C.text) { onTap(JobTap.ShowList) } }
        if (other != null && JobTap.Yes in face.taps) Row(Modifier.padding(horizontal = 6.dp)) { TextAction(other, C.text) { if (busy == null) onOther() } }
        if (JobTap.Yes in face.taps && rows.isNotEmpty() && face.at.isNotEmpty() && Adaptive.bigFont(androidx.compose.ui.platform.LocalDensity.current.fontScale)) Text(face.at, style = T.small, color = C.text, modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 8.dp))
        if (JobTap.Yes in face.taps) ApprovalButtons(Modifier.padding(top = 10.dp), always, yes ?: "Go on", ready = busy == null, onNo = { onTap(JobTap.No) }, onAlways = onAlways, onYes = { onTap(JobTap.Yes) })
        val others = face.taps.filter { it != JobTap.Yes && it != JobTap.No && it != JobTap.ShowList }
        if (others.isNotEmpty()) ButtonPair(Modifier.padding(start = 14.dp, end = 14.dp, top = if (rows.isEmpty()) 0.dp else 12.dp, bottom = 14.dp)) {
            others.forEach { t -> OutlineButton(if (busy == t) going(t) else word(t), enabled = busy == null) { onTap(t) } }
        }
    }
}

private fun word(t: JobTap) = when (t) { JobTap.Stop -> "Stop it"; JobTap.Undo -> "Undo"; JobTap.GoOn -> "Go on"; JobTap.TryAgain -> "Try again"; JobTap.Without -> "Start without them"; JobTap.Yes -> "Go on"; JobTap.No -> "Not now"; JobTap.ShowList -> "Show the whole list" }
private fun going(t: JobTap) = when (t) { JobTap.Stop -> "Stopping"; JobTap.Undo -> "Taking it back"; else -> "Starting" }

/** A website that asked for a password, where the phone types nothing, or one that no browser at the computer could open. It follows the list of the computer while it is on the screen, and starts nothing by itself. */
@Composable
fun SignInCardRow(m: Message, ready: Boolean, onAgain: () -> Unit) {
    val note = remember(m.content) { SignInNote.of(m.content) } ?: return
    val ctx = LocalContext.current
    val desk = remember(note.computer) { ComputerDesk.of(ctx, note.computer) }
    val view by desk.view.collectAsState()
    if (view.computer != null) LaunchedEffect(desk) { desk.watch() }
    val connected = view.computer?.access == ComputerStanding.In; val said by BrowserLinks.said.collectAsState()
    if (note.noBrowser == null) SignInCard(ComputerWebsites.face(note, view.sites, connected, System.currentTimeMillis() / 1000), ready, onAgain)
    // It goes on when the chat is left.
    else SignInCard(ComputerWebsites.browserFace(note, said[note], connected), ready && said[note] != BrowserLinks.Said.Asking, onAgain) { ContextEngine.scope.launch { BrowserLinks.tap(note, desk, System.currentTimeMillis() / 1000) } }
}

@Composable
fun SignInCard(face: ComputerWebsites.Face, ready: Boolean = true, onAgain: () -> Unit = {}, onShow: () -> Unit = {}) =
    Column(Modifier.fillMaxWidth().padding(start = gutter()).clip(CardShape).background(C.surface).border(1.dp, C.edge, CardShape).padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(ComputerWebsites.whole(face.title), style = T.bold, color = C.text, modifier = Modifier.semantics { heading(); contentDescription = face.title })
            face.lines.forEach { Text(it, style = T.small, color = C.text) }
        }
        if (face.show.isNotEmpty()) Box(Modifier.padding(top = 8.dp)) { PrimaryButton(face.show, enabled = ready, onClick = onShow) }
        if (face.again) Box(Modifier.padding(top = 8.dp)) {
            if (face.ready) PrimaryButton(ComputerPageWords.TRY_AGAIN, enabled = ready, onClick = onAgain) else OutlineButton(ComputerPageWords.TRY_AGAIN, enabled = ready, onClick = onAgain)
        }
    }

/** Words that can name a website: the name breaks only after a dot, see [ComputerWebsites.fitted]. */
@Composable
fun SiteWords(text: String, style: TextStyle, color: Color) {
    val measure = rememberTextMeasurer(); val density = LocalDensity.current
    var room by remember { mutableIntStateOf(0) }
    val fit = remember(text, style, density, room) { ComputerWebsites.fitted(text, room.toFloat()) { measure.measure(it, style, softWrap = false, density = density).size.width.toFloat() } }
    Text(fit.text, style = if (fit.scale == 1f) style else style.copy(fontSize = style.fontSize * fit.scale, lineHeight = style.lineHeight * fit.scale), color = color,
        modifier = Modifier.fillMaxWidth().onSizeChanged { room = it.width }.then(if (fit.text == text) Modifier else Modifier.clearAndSetSemantics { this.text = AnnotatedString(text) }))
}

/** The field of a card that asks for a password or a code of a website, see [app.caboose.computer.TypedSecret]. */
@Composable
fun SecretEntry(secret: app.caboose.computer.TypedSecret) {
    val text by secret.text.collectAsState()
    val name = if (secret.code) "Code" else "Password"
    Field(text, name, Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp), secret = true, onChange = secret::type)
}
