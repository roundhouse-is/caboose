package app.caboose.ui

import androidx.activity.compose.BackHandler
import app.caboose.docs.ChatMail
import app.caboose.notforme.NotForMeChip
import app.caboose.notforme.NotSuggestedStore
import app.caboose.bills.BillNote
import app.caboose.forms.FormNote
import app.caboose.forms.FormSay
import app.caboose.shop.ShopDesk
import app.caboose.watch.SharedLinkRow
import app.caboose.watch.WatchDesk
import app.caboose.watch.WatchDraftCardRow
import app.caboose.watch.WatchDraftNote
import app.caboose.watch.WatchLimits
import app.caboose.watch.WatchStart
import app.caboose.watch.WatchUiRules
import app.caboose.watch.WatchUpdateCardRow
import app.caboose.watch.WatchUpdateNote
import app.caboose.shop.ShopLinks
import app.caboose.shop.ShopDraftCardRow
import app.caboose.computer.ComputerAsServer
import app.caboose.computer.JobNote
import app.caboose.computer.JobTold
import app.caboose.computer.SignInNote
import app.caboose.shop.ShopDraftNote
import app.caboose.shop.ShopListingNote
import app.caboose.shop.ShopListingCardRow
import app.caboose.shop.ShopIdeasNote
import app.caboose.shop.ShopIdeasCardRow
import app.caboose.documents.DocCard
import app.caboose.folders.FolderTool
import app.caboose.folders.DoctorTool
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderMail
import app.caboose.folders.HealthChats
import app.caboose.folders.HealthOrders
import app.caboose.folders.HealthWords
import app.caboose.folders.PrivateNotes
import app.caboose.folders.PrivatePapers
import app.caboose.agent.ExplainChats
import app.caboose.documents.Reports

import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.TextOverflow
import app.caboose.net.CostMeter
import app.caboose.mem.MemHub
import app.caboose.mem.MemSpaces
import app.caboose.browser.BrowserCard
import app.caboose.browser.ReadCards
import app.caboose.weather.WeatherTool
import app.caboose.browser.ReadPageCard
import app.caboose.browser.ReadStepActions
import app.caboose.actions.ActionBoard
import app.caboose.actions.ActionRules
import app.caboose.actions.ActionsStore
import app.caboose.agent.ContextEngine
import app.caboose.agent.ImageChange
import app.caboose.agent.Router
import app.caboose.agent.SearchKind
import app.caboose.agent.SearchHub
import app.caboose.agent.CutStep
import app.caboose.agent.ToolNames
import app.caboose.connections.ConnOffers
import app.caboose.connections.OfferKind
import app.caboose.suggestions.SuggestionContext
import app.caboose.suggestions.SuggestionKind
import app.caboose.suggestions.SuggestionSurface
import app.caboose.suggestions.SuggestionRules
import app.caboose.mail.MailHub
import app.caboose.agent.Meter
import app.caboose.agent.KeepRules
import app.caboose.agent.MemoryOffer
import androidx.compose.ui.platform.testTag
import app.caboose.scan.PaperPages
import app.caboose.scan.ScanPlan
import app.caboose.scan.rememberPaperScanner
import app.caboose.agent.PartWords
import app.caboose.agent.PastChats
import app.caboose.agent.StepText
import app.caboose.calendar.CalendarText
import app.caboose.agent.GateRule
import app.caboose.calendar.CalendarAccess
import app.caboose.calendar.CalendarAdd
import app.caboose.calendar.CalendarChange
import app.caboose.calendar.EventGroup
import app.caboose.calendar.EventResults
import app.caboose.calendar.UndoChain
import app.caboose.cards.CardsAside
import app.caboose.cards.FactCard
import app.caboose.cards.FactCards
import app.caboose.calendar.EventCard
import app.caboose.remind.Reminders
import app.caboose.work.Notif
import app.caboose.agent.Catalog
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import app.caboose.agent.Jobs
import app.caboose.agent.ResearchDepth
import app.caboose.agent.Modes
import app.caboose.data.AppDb
import app.caboose.data.AppLock
import app.caboose.data.Prefs
import app.caboose.agent.ActCheck
import app.caboose.agent.AnswerTag
import app.caboose.agent.Fault
import app.caboose.agent.SearchCheck
import app.caboose.agent.RedactionEngine
import app.caboose.agent.SendQueue
import app.caboose.agent.TempChat
import app.caboose.agent.TempChatPrivacy
import app.caboose.agent.CardText
import app.caboose.agent.SelfHelp
import app.caboose.agent.UiShow
import app.caboose.audio.AudioStore
import app.caboose.agent.Telemetry
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.Image
import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.focus.focusRequester
import app.caboose.speech.PhoneEar
import app.caboose.surfaces.Handoff
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import app.caboose.agent.IdWords
import app.caboose.agent.StepWords
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.agent.ToolStep
import app.caboose.automation.ScreenLane
import app.caboose.skills.SkillPrefs
import app.caboose.turns.NoticeAsk
import app.caboose.turns.NoticeOffer
import app.caboose.turns.Turns
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.caboose.data.ChatFiles
import app.caboose.data.Message
import app.caboose.share.ShareFiles
import app.caboose.vision.Photo
import app.caboose.data.ModelJob
import app.caboose.agent.ResearchJob
import app.caboose.letters.LetterNote
import app.caboose.mail.MailGate
import app.caboose.net.Json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import java.io.File
import kotlinx.coroutines.launch

/** [fill] covers the whole of a box with a size of its own, and cuts off what does not fit. [onMissing] hears that it cannot be shown. */
@Composable
fun FileImage(path: String, modifier: Modifier = Modifier, maxPx: Int = 1024, desc: String? = null, maxHeight: Dp = Dp.Unspecified, fill: Boolean = false, ground: Color = C.surface2, onMissing: () -> Unit = {}, onClick: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    val turns = Photo.turned[path] ?: 0
    // Here, so that no list, card or viewer draws a private picture while the lock is shut.
    if (AppLockUi.hides(asks(File(path)))) {
        LockTile(if (fill) "" else PrivateWords.PHOTO, modifier.clip(CardShape).heightIn(min = if (fill) 0.dp else 150.dp), desc ?: PrivateWords.PHOTO, onClick?.let { open -> { AppLockUi.unlocked(ctx, true, PrivateWords.UNLOCK, open) } })
        return
    }
    var bmp by remember(path) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(path, turns) {
        bmp = withContext(Dispatchers.IO) { runCatching { Photo.decode(ctx, Uri.fromFile(File(path)), maxPx * 3 / 2) }.getOrNull() }
        if (bmp == null) onMissing()
    }
    Box(modifier.clip(CardShape).background(ground).then(if (onClick != null) Modifier.clickable(onClickLabel = "Open", role = Role.Button, onClick = onClick) else Modifier)) {
        if (fill) bmp?.let { Image(it.asImageBitmap(), desc, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        else bmp?.let { Image(it.asImageBitmap(), desc, Modifier.fillMaxWidth().heightIn(max = maxHeight), contentScale = if (maxHeight == Dp.Unspecified) ContentScale.FillWidth else ContentScale.Fit) }
            ?: Box(Modifier.fillMaxWidth().height(160.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun GateCard(asked: GateReq, onAllow: () -> Unit, onDeny: () -> Unit, onAlways: () -> Unit = {}, stealFocus: Boolean = true, /** In Live: the card gets a height, its words scroll in it when they have to, and its buttons are always whole. */ fits: Boolean = false) {
    val g = asked.call?.state?.collectAsState()?.value?.let { asked.copy(summary = it.summary) } ?: asked
    // The heading and question must be in view whatever the window: the thread itself only scrolls to the top of its last item.
    val top = remember { BringIntoViewRequester() }
    if (stealFocus) InViewOnceTheKeyboardLeaves(top, rememberWin())
    val always = gateAlwaysText(g); val win = rememberWin()
    // Large text and half a screen leave the words little room: then all but the buttons scrolls, and the bar says what the yes is for.
    val low = fits && (bigText() || !win.short && win.heightDp < 560)
    val title = g.summary.substringBefore('\n')
    val rolls = low && g.secret == null; val named = low && g.card == null
    val picked = g.card?.state?.collectAsState()?.value
    val typed = g.secret?.text?.collectAsState()?.value
    val ready = (picked == null || picked.ready) && typed != ""
    val many = remember(g.step.name, g.summary) { MailGate.folded(g.step.name, g.summary) }
    Column(Modifier.fillMaxWidth().clip(CardShape).border(2.dp, C.amber, CardShape)
        .then(if (stealFocus) Modifier.asksNow() else Modifier)
        // What is typed here needs its field and its button in view too.
        .then(if (stealFocus && g.secret != null) Modifier.bringIntoViewRequester(top) else Modifier)
        .semantics {
            if (stealFocus) liveRegion = LiveRegionMode.Assertive
            contentDescription = "Permission request. ${picked?.let { "${EventCardWords.title(g.card, it)} ${g.card.facts()}" } ?: many?.let { (top, to, rest) -> "$top\nTo ${to.size} addresses\n$rest" } ?: g.summary}" + if (picked != null && picked.open > 0) " ${EventCard.asks(picked.open)}" else ""
        }) {
        /** What scrolls in Live. */
        val room: @Composable ColumnScope.(on: Boolean, modifier: Modifier, content: @Composable ColumnScope.() -> Unit) -> Unit = { on, m, content ->
            if (on) ScrollsWithSign(m.weight(1f, fill = false), content) else Column(m, content = content)
        }
        room(rolls, (if (stealFocus && g.secret == null) Modifier.bringIntoViewRequester(top) else Modifier).then(if (fits && !rolls) Modifier.weight(1f, fill = false) else Modifier)) {
            Row(Modifier.fillMaxWidth().background(C.amberBg).padding(horizontal = 14.dp, vertical = if (low) 6.dp else 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                // The words need its room.
                if (!low) Lamp(C.amber, pulse = true)
                if (g.card != null && picked != null) {
                    if (rolls) EventHead(g.card, picked)
                    else Text(EventCardWords.title(g.card, picked), style = T.bold, color = C.text)
                }
                else if (named && g.secret != null) SiteWords(title, T.bold, C.text)
                else if (named) Text(title, style = T.bold, color = C.text)
                else Stencil(if (g.step.risk == "phone") "Phone action · needs your OK" else "Needs your OK", color = C.text)
            }
            // Where a password goes and what happens in the calendar is read whole before the answer, so nothing of it hides in a part that scrolls.
            val events = g.step.name == CalendarAdd.LABEL || g.step.name == CalendarChange.LABEL
            val body = if (bigText() && g.secret == null && !events && !fits) {
                // The card scrolls inside itself, so its buttons rest in view above the composer.
                val cap = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.18f).coerceIn(96f, 140f).dp
                Modifier.heightIn(max = cap).verticalScroll(rememberScrollState())
            } else Modifier
            if (g.card != null) room(fits && !rolls, Modifier) { EventCardBody(g.card, always.takeIf { ready }, onAlways) }
            else room(fits && !rolls, Modifier) { Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = if (rolls) 4.dp else 10.dp).then(body)) {
                if (!named) { if (g.secret != null) SiteWords(title, T.bold, C.text) else Text(title, style = T.bold, color = C.text) }
                val tool = if (!events && !named && g.secret == null) gateToolLine(title, g.step.name) else null
                val own: @Composable () -> Unit = { if (tool != null) Text(tool, style = T.small, color = C.text2) }
                // In Live the day and the time come first, as the room may end there.
                if (!fits) own()
                if (events) EventLines(g.summary)
                else if (many != null) {
                    GateLines(many.first.substringAfter('\n', ""))
                    ToMany(many.second)
                    GateLines(many.third)
                } else GateLines(g.summary.substringAfter('\n', ""))
                if (fits) own()
                // Under the buttons it would take the room of the question.
                if (low && always != null) Box(Modifier.offset(x = (-8).dp)) { TextAction(always, C.text, onClick = onAlways) }
            } }
        }
        g.secret?.let { SecretEntry(it) }
        ApprovalButtons(if (g.card != null) Modifier.padding(top = 12.dp) else Modifier, always.takeIf { g.card == null && !low }, if (g.card != null && picked != null) EventCardWords.yes(g.card, picked) else g.yes, ready, onDeny, onAlways, onAllow)
    }
}

@Composable
private fun GateLines(text: String) = text.lines().filter { it.isNotBlank() }.forEach { Text(it, style = T.small, color = C.text, modifier = Modifier.padding(top = 4.dp)) }

/** Who a mail to many goes to: how many, and each of them with a tap. */
@Composable
private fun ToMany(to: List<String>) {
    var open by remember(to) { mutableStateOf(false) }
    GateLines("To ${to.size} addresses")
    if (open) to.forEach { Text(it, style = T.small, color = C.text, modifier = Modifier.padding(start = 12.dp, top = 4.dp)) }
    Box(Modifier.offset(x = (-8).dp)) { TextAction(if (open) "Show fewer" else "Show all addresses") { open = !open } }
}

/** A step that was cut in the middle, and nobody can tell whether it was done. Only the person can look, so only they can have it done again. */
@Composable
fun UnsureStep(step: ToolStep, onAgain: (() -> Unit)?) {
    Column(Modifier.fillMaxWidth().clip(CardShape).border(2.dp, C.amber, CardShape).padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = if (onAgain != null) 4.dp else 10.dp)) {
        val what = remember(step.name, step.args) { StepWords.say(step.name, step.args, false, emptyMap(), step.acted) }
        Column(Modifier.semantics(mergeDescendants = true) {}) {
            Text(ToolNames.full(step.name), style = T.bold, color = C.text)
            if (what.isNotBlank()) Text(app.caboose.mail.MailCard.breaksIn(what), style = T.small, color = C.text2)
            Text(CutStep.LINE, style = T.body, color = C.text, modifier = Modifier.padding(top = 4.dp))
        }
        if (onAgain != null) Box(Modifier.offset(x = (-8).dp)) { TextAction("Do it again", onClick = onAgain) }
    }
}

/** What a decided gate leaves behind: one line, green when it ran, grey when skipped. */
@Composable
fun Receipt(step: ToolStep, onAskAgain: (() -> Unit)? = null, onUndo: (() -> Unit)? = null) {
    val skipped = step.decision == "skipped" || step.status == "denied"
    val change = step.name in setOf("app.change", "app_change", "App change")
    val failed = step.status == "failed" || change && step.result.startsWith("Still not working")
    val edge = when { skipped -> C.edge; failed -> C.accent; else -> C.green }
    Row(Modifier.fillMaxWidth().clip(CardShape).border(2.dp, edge, CardShape).background(if (skipped || failed) Color.Transparent else C.greenBg).padding(horizontal = 14.dp, vertical = 4.dp)
        .semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Lamp(if (skipped) C.text3 else if (failed) C.accent else C.green)
        if (skipped) {
            Text("Skipped.", style = T.body, color = C.text, modifier = Modifier.weight(1f))
            if (onAskAgain != null) TextAction("Ask again", onClick = onAskAgain)
        } else {
            val words = when {
                change -> app.caboose.agent.SelfHelp.receipt(step.result)
                failed -> "${ToolNames.plain(step.name)}: failed. ${step.result}".take(120)
                else -> receiptText(step.name, step.decision, step.result)
            }
            Text(words, style = T.body, color = C.text, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
            if (onUndo != null) TextAction("Undo", C.accentText, "Undo, take back this change", onUndo)
        }
    }
}

/** What a finished step did, where that says more than its name and its result. */
private fun stepTitle(s: ToolStep): String? = app.caboose.weather.WeatherTool.title(s) ?: app.caboose.docs.DocTool.title(s) ?: PastChats.title(s) ?: CalendarAdd.title(s) ?: app.caboose.folders.FolderTool.title(s) ?: app.caboose.automation.ScreenLane.stepTitle(s)

/** The way to a saved chat that a search found. Quiet, because it stands under an answer and is not a part of it. */
@Composable
private fun ChatLink(title: String, to: String) =
    Row(Modifier.heightIn(min = 48.dp).focusRing().clickable(role = Role.Button, onClickLabel = "Open chat") { ToChat.open(to) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Ic.Chat, null, Modifier.size(16.dp), tint = C.text3)
        Text(title, style = T.small.copy(textDecoration = TextDecoration.Underline), color = C.text2, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }

/** What an answer waits for, while nothing else shows that it goes on. Not read aloud by itself: it comes back after each step. */
@Composable
fun WorkingLine(line: String) {
    if (line.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Lamp(C.amber, pulse = true); Text(line, style = T.small, color = C.text3) }
}

/** A mail in a step asked the assistant to act. Its lamp is the warning, and the words say what became of it. */
@Composable
fun MailWarning() = Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Box(Modifier.padding(top = 5.dp)) { Lamp(C.amber) }
    Text(StepText.WARNS, style = T.small.copy(fontSize = 13.sp), color = C.text)
}

/** Above the text box when the chat model takes no tools, also not in words. */
const val NO_TOOLS = "This model can't use tools here, so mail, folders and the phone are off. Pick another model in Settings."

/** Under the line of a turn whose server has gone silent. Stop stays where it is, and this asks once more. */
@Composable
fun QuietLine(onAgain: () -> Unit) {
    FlowRow(verticalArrangement = Arrangement.Center, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(app.caboose.net.Silence.LINE, style = T.small, color = C.text2, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        TextAction("Try again", onClick = onAgain)
    }
}

internal enum class StepsLamp { Amber, Muted, Red, Green }

/** Summary lamp for [StepsView]: never green while any un-quiet step failed. */
internal fun stepsLamp(steps: List<ToolStep>, quiet: Set<Int>, failed: Int): StepsLamp {
    if (steps.any { it.status == "running" || it.status == "waiting" || it.status == CutStep.UNSURE }) return StepsLamp.Amber
    if (quiet.size == steps.size) return StepsLamp.Muted
    val active = steps.size - quiet.size
    return when {
        failed > 0 && failed >= active -> StepsLamp.Red
        failed > 0 -> StepsLamp.Amber
        steps.all { it.status == "denied" } -> StepsLamp.Muted
        else -> StepsLamp.Green
    }
}

@Composable
fun StepsView(steps: List<ToolStep>, startOpen: Boolean = false, live: Boolean = false, chat: String? = null, temporary: Boolean = false, /** The steps whose list is not under the answer. */ behind: List<ToolStep> = emptyList()) {
    if (steps.any { it.parts.isNotEmpty() }) {
        // A job in parts is a list of its own, in its place among the other steps.
        val (jobs, rest) = steps.partition { it.parts.isNotEmpty() }
        if (rest.isNotEmpty()) StepsView(rest, startOpen, live, chat, temporary, behind)
        jobs.forEach { key(it.id) { if (live && PartWords.above(it)) WorkingLine("Working on ${PartWords.title(it)}, see the card above") else PartsView(it, live) } }
        return
    }
    // A first step that waits has its own card, which says the same.
    if (steps.all { it.status == "waiting" }) return
    var open by remember { mutableStateOf(startOpen) }
    val panel = LocalPanel.current
    val names = rememberIdNames("", steps)
    // The time of the tools alone. For several it reads like that of the whole answer, which is mostly the model, so each has its own in the list.
    val time = steps.singleOrNull()?.let { took(it.ms) }
    val quiet = remember(steps, live) { JobTold.quiet(steps.map { it.name to it.status }, live) }
    val failed = steps.withIndex().count { (i, it) -> i !in quiet && it.status == "failed" || it.readPage?.failed == true }
    val corrected = steps.count { it.corrected.isNotEmpty() }
    val lamp = when (stepsLamp(steps, quiet, failed)) {
        StepsLamp.Amber -> C.amber
        StepsLamp.Muted -> C.text3
        StepsLamp.Red -> C.accent
        StepsLamp.Green -> C.green
    }
    Column {
        Row(Modifier.heightIn(min = 48.dp).focusRing().clickable { open = !open }.semantics { stateDescription = if (open) "Expanded" else "Collapsed" }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Lamp(lamp, pulse = steps.any { it.status == "running" || it.status == "waiting" })
            Text(if (steps.size == 1) stepTitle(steps[0]) ?: ToolNames.full(steps[0].name) else "${steps.size} steps" + (if (failed > 0) ", $failed failed" else "") + (if (corrected > 0) ", $corrected corrected" else ""), style = T.small, color = C.text2, modifier = Modifier.weight(1f, fill = false))
            Text(listOfNotNull(if (live) null else time, if (open) "hide" else "show").joinToString("  "), style = T.small, color = C.text3)
        }
        AnimatedVisibility(open) {
            Track(Modifier.padding(top = 4.dp, bottom = 4.dp)) {
                steps.forEachIndexed { i, s ->
                    val failedRead = remember(s) { ReadPageCard.failedCard(s) }
                    val col = when { failedRead != null -> C.accent; s.corrected.isNotEmpty() -> C.amber; s.status == "done" -> C.green; i in quiet -> C.text3; s.status == "failed" -> C.accent; s.status == "denied" -> C.text3; else -> C.amber }
                    TrackStop(col, pulse = s.status == "running" || s.status == "waiting") {
                        Column {
                            Column(if (panel == null) Modifier else Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(RoundedCornerShape(4.dp)).clickable(onClickLabel = "Show details") { panel.pick(s) }) {
                                // The pages of a file say all there is to say. Its words are not shown here.
                                val read = remember(s.result) { if (s.corrected.isNotEmpty()) ActCheck.titled(s.name) else stepTitle(s) }
                                val chats = remember(s.result) { PastChats.chats(s) }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(read ?: ToolNames.full(s.name), style = T.small.copy(fontWeight = FontWeight.SemiBold), color = C.text, modifier = Modifier.weight(1f, fill = false))
                                    Text(when { failedRead != null -> "failed"; s.status == "waiting" -> "needs approval"; s.status == "running" -> "running"; s.status == "denied" -> "skipped"; s.status == CutStep.UNSURE -> "not sure"; i in quiet -> "tried"; s.status == "failed" -> "failed"; else -> took(s.ms) ?: "done" }, style = T.small, color = C.text3)
                                }
                                // What the model wrote before this call: the model at work, quiet and under the step it led to.
                                if (s.said.isNotBlank()) Text(remember(s.said, names) { IdWords.plain(s.said, names) }, style = T.small, color = C.text2, maxLines = 4, overflow = TextOverflow.Ellipsis)
                                if (s.corrected.isNotEmpty()) Text(s.corrected, style = T.small.copy(fontSize = 13.sp), color = C.text2)
                                chats.forEach { (title, to) -> ChatLink(title, to) }
                                if (failedRead != null) {
                                    Text(failedRead.host, style = T.mono.copy(fontSize = 13.sp), color = C.text2, maxLines = if (bigText()) 2 else 1, overflow = TextOverflow.Ellipsis)
                                    Text(failedRead.reason.ifBlank { "Could not read this page." }, style = T.small.copy(fontSize = 13.sp), color = C.text2)
                                } else {
                                    // While a step waits, the card under it says what it would do.
                                    val args = remember(s.args, s.status, s.acted, names) { StepWords.say(s.name, s.args, s.status == "done", names, s.acted) }
                                    if (args.isNotBlank() && read == null && s.status != "waiting") Text(args, style = T.small, color = C.text3, maxLines = upTo(2), overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                    // While a step runs this is its progress, which is one line to be read whole.
                                    val shown = remember(s.name, s.result, s.corrected) { StepText.shown(s.name, s.result, s.corrected) }
                                    val (warns, rest) = StepText.warned(shown)
                                    if (warns && read == null) MailWarning()
                                    if (rest.isNotBlank() && (read == null || s.status == "running" && s.name == FolderTool.NAME)) Text(rest.take(200), style = T.small.copy(fontSize = 13.sp), color = C.text2, maxLines = if (s.status == "running") Int.MAX_VALUE else upTo(3), overflow = TextOverflow.Ellipsis)
                                }
                            }
                            if (failedRead != null) ReadStepActions(failedRead, chat, temporary)
                            if (behind.any { it === s }) {
                                var them by remember { mutableStateOf(false) }
                                Box(Modifier.offset(x = (-8).dp)) { TextAction(if (them) "Hide them" else "Show them", C.text, "${if (them) "Hide" else "Show"} what was looked up") { them = !them } }
                                if (them) AnswerCards(listOf(s), listOf(FactCards.Placed("0", true)), live, say = {}, onAsk = {})
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Under "This model could not read the photo": another model, or a claim that this one can, which sends the photo again. */
@Composable
private fun PhotoChoices(model: String, vm: ChatVm, app: AppVm) {
    val s by app.settings.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    if (s.chatModel != model) TextAction("Try again") { vm.regenerate() }
    else {
        TextAction("Pick another model") { note = ""; picking = true }
        TextAction("It can, try again") { Catalog.photo(s.of(ModelJob.Chat).id, model, refused = false); vm.regenerate() }
    }
    Spoken(note)
    if (picking) JobPicker(app, ModelJob.Chat, s.of(ModelJob.Chat), say = { note = it }) { picking = false }
}

/** The calls whose events are on the cards [l], so that no line says "Added" a second time. */
private fun calls(l: List<EventGroup>) = l.flatMap { g -> g.events.flatMap { e -> e.acts.map { it.made.call } } }.filter { it.isNotEmpty() }.toSet()

/** The model name above a reply: only an answer the server named, and not one added under its own heading. The name of a choice, such as "auto", says nobody. */
internal fun answerModelName(m: Message): String? =
    if (m.kind == "error") null else m.model?.ifBlank { null }?.takeIf { AnswerTag.added(m.mediaPath) == null && !AnswerTag.choice(it) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AssistantRow(m: Message, snack: SnackbarHostState, last: Boolean, /** Nobody answered before it. */ first: Boolean, vm: ChatVm, app: AppVm, onPage: (String) -> Unit, speaking: Boolean, canSpeak: Boolean, canDraw: Boolean, skills: Boolean = false, onSkills: () -> Unit = {}, unsearched: Boolean = false, /** Opens the page to pick mails, null without a mailbox. */ onMail: (() -> Unit)? = null, /** Opens a mail that a search found. */ onFound: ((app.caboose.cards.FactRow) -> Unit)? = null, another: List<MsgAction> = emptyList(), onServer: (String) -> String = { "" }, next: String = "", goOn: (() -> Unit)? = null, retry: Boolean = true, onSource: (Long) -> Unit = {}, onModels: () -> Unit = {}, onConnections: (String) -> Unit = {}, /** Given where the chat has a working web search. */ search: ((String) -> Unit)? = null, suggestionAnswering: Boolean = false, suggestionApprovalWaiting: Boolean = false, suggestionResearchRunning: Boolean = false, suggestionComposerNotEmpty: Boolean = false, suggestionComposerFocused: Boolean = false, /** What the answer did in the calendar. */ results: List<EventGroup> = emptyList(), result: @Composable (EventGroup, List<ToolStep>) -> Unit = { _, _ -> }, onImage: (Viewing) -> Unit) {
    val drawing by vm.drawing.collectAsStateWithLifecycle()
    val steps = remember(m.toolJson) { m.toolJson?.let { runCatching { Json.decodeFromString<List<ToolStep>>(it) }.getOrNull() }.orEmpty().filter { it.name.isNotEmpty() } }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val added = AnswerTag.added(m.mediaPath)
        // An added answer is named above by AnotherAnswer; an answer whose model was not named keeps no guessed name.
        val answerModel = answerModelName(m)
        if (answerModel != null) Text(answerModel, style = T.small, color = C.text3, modifier = Modifier.semantics { contentDescription = "Answered by $answerModel" })
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                m.kind == "error" -> Column(Modifier.fillMaxWidth().clip(CardShape).border(2.dp, C.accent, CardShape).padding(12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { Lamp(C.accent); Stencil(Fault.title(m), C.accentText) }
                    Text(m.content, style = T.small, color = C.text, modifier = Modifier.padding(top = 6.dp))
                    val blind = Fault.blind(m); val service = Fault.service(m)
                    if (last) when {
                        blind != null -> PhotoChoices(blind, vm, app)
                        Fault.several(m) != null -> if (retry) FlowRow(Modifier.offset(x = (-8).dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextAction("Change it without ${Fault.several(m)}") { vm.regenerate(alone = true) }; TextAction("Try again") { vm.regenerate() }
                        }
                        service != null && retry -> Fault.asked(m).let { tag -> ServiceChoices(service.first, service.second, app, onPage, onRetry = { vm.regenerate() }, onOther = another.lastOrNull()?.run.takeIf { tag != null }, once = tag != null) }
                        else -> FlowRow(Modifier.offset(x = (-8).dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (goOn != null) TextAction("Go on", onClick = goOn)
                            if (retry) TextAction("Try again") { vm.regenerate() }
                            another.firstOrNull()?.let { a -> TextAction(a.label, onClick = a.run) }
                        }
                    }
                }
                m.tiles != null -> {
                    TileGrid(m, active = m.id in drawing, onRetry = { vm.retryTile(m, it) }, onOpen = onImage)
                    Text(m.content, style = T.small, color = C.text3, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    m.model?.let { Text(it, style = T.mono.copy(fontSize = 12.sp), color = C.text3) }
                }
                m.kind == "image" && m.mediaPath == ChatFiles.DELETED -> {
                    DeletedLine("Picture deleted")
                    Text(m.content, style = T.small, color = C.text2)
                }
                m.kind == "image" && m.mediaPath != null -> {
                    FileImage(m.mediaPath, Modifier.fillMaxWidth(), desc = m.content.ifBlank { "Picture from a service" }, maxHeight = 420.dp) { onImage(Viewing(listOf(m.mediaPath))) }
                    if (m.content.isNotBlank()) Text(m.content, style = T.small, color = C.text3, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                else -> {
                    if (added != null) AnswerTag.server(m.mediaPath)?.let(onServer).orEmpty().let { on ->
                        // A computer has one name, which the answer keeps.
                        if (ComputerAsServer.row(added)) AnotherAnswer(m.model?.takeUnless { it.isBlank() || ComputerAsServer.row(it) } ?: AskAnother.named(added, on), "", first) else AnotherAnswer(added, on, first)
                    }
                    val rowChat by vm.convId.collectAsStateWithLifecycle()
                    val rowTemp by vm.temporary.collectAsStateWithLifecycle()
                    val hasAnswer = m.content.isNotBlank()
                    val cards = remember(steps, m.content) { CardsAside.placed(steps, m.content) }
                    // The card names its source and opens the step, so the weather alone needs no step line.
                    if (!WeatherTool.alone(steps)) StepsView(steps, chat = rowChat, temporary = rowTemp, behind = remember(steps) { CardsAside.behind(steps).map { steps[it] } })
                    val told = remember(results) { calls(results) }
                    results.forEach { g -> key(g.id) { result(g, steps) } }
                    val quiet = remember(steps) { JobTold.quiet(steps.map { it.name to it.status }, live = false) }
                    steps.filterIndexed { i, st -> i !in quiet && (st.decision.isNotBlank() || st.status == CutStep.UNSURE) && (st.card?.kind != FactCard.REMINDER || cards.none { it.id == "$i" }) && !CalendarAdd.isBack(st) && st.id !in told && st.corrected.isEmpty() }.forEach { st -> if (st.status == CutStep.UNSURE) UnsureStep(st, if (KeepRules.whole(st)) ({ vm.askAgain(m, st) }) else null) else Receipt(st, if (st.decision == "skipped" && st.status == "denied" && KeepRules.whole(st)) ({ vm.askAgain(m, st) }) else null, if (st.undo.isNotBlank()) ({ vm.undoChange(m, st) }) else null) }
                    if (skills) SkillChat(steps, onSkills)
                    SetUpCard(steps, onSkills) { vm.setUpFromLink(m, it) }
                    val names = rememberIdNames(m.content, steps)
                    if (hasAnswer) {
                        val shownBase = remember(m.content, names) { IdWords.plain(m.content, names) }
                        val (shown, restored) = remember(shownBase, rowTemp) {
                            if (rowTemp) vm.tempRestoreResult(shownBase) else shownBase to false
                        }
                        val rowCtx = LocalContext.current
                        val listed by remember(rowCtx) { NotSuggestedStore.live(rowCtx) }.collectAsStateWithLifecycle()
                        val places = remember(shown, steps, listed) {
                            AnswerPlaces(shown, steps.flatMap { it.sources }.map { NotForMeChip.Source(it.title, it.url) }.distinctBy { it.url }, listed)
                        }
                        CompositionLocalProvider(LocalAnswerPlaces provides places) { AnswerText(shown, vm::sharing, search, vm::askAbout) }
                        if (restored) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Lamp(C.green, size = 7.dp)
                                Text(TempPrivacyUiLogic.RESTORED_REPLY_LINE, style = T.small.copy(fontSize = 12.sp), color = C.text2)
                            }
                        }
                    }
                    AnswerCards(steps, cards, say = { vm.notice.tryEmit(it) }, onAsk = vm::askAbout, said = m.content, onMail = onFound, onChange = { at, c -> vm.changeCard(m, at, c) })
                    SearchSourceLine(
                        steps,
                        chat = rowChat,
                        temporary = rowTemp,
                        onRetryNow = {
                            app.prefs.update { it.copy(searchRests = emptyMap(), searchLast = emptyMap()) }
                            SearchHub.fault(null)
                        },
                        onSettings = { onConnections("search") },
                    )
                    val readUrls = remember(steps, hasAnswer) { ReadPageCard.shownUrls(steps, hasAnswer = hasAnswer, finished = true) }
                    ReadCards(steps, rowChat, rowTemp, hasAnswer = hasAnswer, finished = true)
                    PageButtons(steps, m.content, skip = readUrls)
                    if (last) AllowButton(steps) { vm.regenerate() }
                    if (last && onMail != null && remember(steps) { ChatMail.nothingFound(steps) }) Panel { GoRow("Look for it yourself", "Your newest mails, with a search", "pick mails", onMail) }
                    remember(m.content, steps) { PastChats.unlinked(m.content, steps) }.takeIf { it.isNotEmpty() }?.let { l -> Column { l.forEach { (title, to) -> ChatLink(title, to) } } }
                    if (unsearched) Text(SearchCheck.NOTE, style = T.small, color = C.text3)
                    val lists by Catalog.lists.collectAsStateWithLifecycle(); val chats by Catalog.chat.collectAsStateWithLifecycle()
                    val served = m.model?.ifBlank { null }?.takeIf { AnswerTag.unusual(m.mediaPath, it, lists[chats]?.models.orEmpty()) }
                    val foot = listOfNotNull(served, m.cost?.takeIf { it > 0 }?.let(CostMeter::line)).joinToString(" · ")
                    if (foot.isNotEmpty()) Text(foot, style = T.mono.copy(fontSize = 12.sp), color = C.text3)
                    if (last) {
                        val offerCtx = LocalContext.current
                        val offerConvId by vm.convId.collectAsStateWithLifecycle()
                        val offerTemporary by vm.temporary.collectAsStateWithLifecycle()
                        val offerCaps by app.caps.collectAsStateWithLifecycle()
                        val offerSettings by app.settings.collectAsStateWithLifecycle()
                        val offerMails by remember { MailHub.accounts(offerCtx) }.flow.collectAsStateWithLifecycle()
                        val offerMailIds by vm.offerMailMessages.collectAsStateWithLifecycle()
                        val nowMs = remember(m.id, offerSettings.suggestionLedger) { System.currentTimeMillis() }
                        val searchContext = SuggestionContext(
                            suggestionsEnabled = offerSettings.suggestionsOn,
                            relevant = ConnOffers.searchTriggered(steps),
                            alreadySetUp = offerSettings.searchKind != SearchKind.BuiltIn,
                            canWork = offerCaps.tools,
                            isNewestAnswer = true,
                            hasCompletedFirstAnswer = true,
                            temporary = offerTemporary,
                            surface = SuggestionSurface.Chat,
                            answering = suggestionAnswering,
                            approvalWaiting = suggestionApprovalWaiting,
                            researchRunning = suggestionResearchRunning,
                            runGoing = false,
                            composerTextNotEmpty = suggestionComposerNotEmpty,
                            composerFocused = suggestionComposerFocused,
                            chatId = offerConvId.orEmpty(),
                            messageId = m.id.toString(),
                            alreadyHasCardOnAnswer = false,
                        )
                        val searchOffer = ConnOffers.eligible(
                            kind = OfferKind.Search,
                            ledger = offerSettings.suggestionLedger,
                            context = searchContext,
                            nowMs = nowMs,
                        )
                        val mailContext = SuggestionContext(
                            suggestionsEnabled = offerSettings.suggestionsOn,
                            relevant = m.id in offerMailIds,
                            alreadySetUp = offerMails.isNotEmpty(),
                            canWork = offerCaps.tools,
                            isNewestAnswer = true,
                            hasCompletedFirstAnswer = true,
                            temporary = offerTemporary,
                            surface = SuggestionSurface.Chat,
                            answering = suggestionAnswering,
                            approvalWaiting = suggestionApprovalWaiting,
                            researchRunning = suggestionResearchRunning,
                            runGoing = false,
                            composerTextNotEmpty = suggestionComposerNotEmpty,
                            composerFocused = suggestionComposerFocused,
                            chatId = offerConvId.orEmpty(),
                            messageId = m.id.toString(),
                            alreadyHasCardOnAnswer = searchOffer != null,
                        )
                        val mailOffer = ConnOffers.eligible(
                            kind = OfferKind.Mail,
                            ledger = offerSettings.suggestionLedger,
                            context = mailContext,
                            nowMs = nowMs,
                        )
                        val activeOffer = searchOffer ?: mailOffer
                        val habit = if (offerTemporary || first || next.isBlank()) null else AskAnother.habit(offerSettings, m)
                        val secondContext = SuggestionContext(
                            suggestionsEnabled = offerSettings.suggestionsOn,
                            relevant = habit != null,
                            alreadySetUp = offerSettings.second != null,
                            canWork = offerCaps.tools,
                            isNewestAnswer = true,
                            hasCompletedFirstAnswer = true,
                            temporary = offerTemporary,
                            surface = SuggestionSurface.Chat,
                            answering = suggestionAnswering,
                            approvalWaiting = suggestionApprovalWaiting,
                            researchRunning = suggestionResearchRunning,
                            runGoing = false,
                            composerTextNotEmpty = suggestionComposerNotEmpty,
                            composerFocused = suggestionComposerFocused,
                            chatId = offerConvId.orEmpty(),
                            messageId = m.id.toString(),
                            alreadyHasCardOnAnswer = activeOffer != null,
                        )
                        val secondShown = activeOffer == null && habit != null &&
                            SuggestionRules.evaluate(offerSettings.suggestionLedger, SuggestionKind.Second, secondContext, nowMs).shown
                        LaunchedEffect(m.id, activeOffer?.kind, secondShown) {
                            if (activeOffer != null) vm.recordSuggestionShown(offerConvId, activeOffer.kind, m.id)
                            else if (secondShown) vm.recordSuggestionShown(offerConvId, SuggestionKind.Second, m.id)
                        }
                        if (activeOffer != null) {
                            ConnOfferCard(
                                activeOffer,
                                onAccept = {
                                    vm.acceptSuggestion(offerConvId, activeOffer.kind, m.id)
                                    onConnections(if (activeOffer.kind == OfferKind.Search) "search" else "mail_add")
                                },
                                onDecline = { vm.declineSuggestion(offerConvId, activeOffer.kind, m.id) },
                            )
                        } else if (secondShown && habit != null) {
                            SuggestionCard(
                                line = "Always ask ${AskAnother.named(habit.model, offerSettings.server(habit.server)?.name.orEmpty())} for a second opinion?",
                                button = "Always ask",
                                onAccept = {
                                    vm.acceptSuggestion(offerConvId, SuggestionKind.Second, m.id)
                                    app.prefs.update { it.choose(ModelJob.Second, habit.model, habit.server) }
                                    vm.notice.tryEmit("Ask another model asks ${AskAnother.named(habit.model, offerSettings.server(habit.server)?.name.orEmpty())} now. Change it in Settings, Models.")
                                },
                                onDecline = { vm.declineSuggestion(offerConvId, SuggestionKind.Second, m.id) },
                            )
                        } else {
                            ConnOffers.searchFactLine(steps, offerShown = false)?.let { fact ->
                                Text(fact, style = T.small, color = C.text3)
                            }
                        }
                    }
                }
            }
            if (m.kind != "error" && m.id !in drawing) FromAboutMe(m, snack) { vm.open(it) }
            MadeLine(m, canDraw, onSource, onModels) { vm.newPicture(m) }
            // Nothing is finished yet, so there is nothing to act on.
            if (m.id !in drawing) MessageActions(m, vm, last, canSpeak, speaking, skills, canDraw, another)
            if (last) FolderOfferLine(m, vm::keepTrack) { if (skills) SkillOfferLine(m, steps) { vm.send("Save this as a skill.", emptyList(), "Text") } }
            if (next.isNotEmpty() && last) Text(next, style = T.small, color = C.text3)
        }
    }
}

/** Stands where a picture, a clip or a file was. */
@Composable
internal fun DeletedLine(text: String) = Text(text, style = T.small, color = C.text2, modifier = Modifier.padding(vertical = 6.dp))

@Composable
internal fun UserBubble(text: String, modifier: Modifier = Modifier) =
    Box(modifier.widthIn(max = 320.dp).clip(RoundedCornerShape(14.dp, 14.dp, 2.dp, 14.dp)).background(C.inv).padding(horizontal = 16.dp, vertical = 12.dp)) { SentWords(text) }

@Composable
private fun UserRow(m: Message, vm: ChatVm, onImage: (Viewing) -> Unit) {
    val (typed, files) = remember(m.content) { splitDocs(m.content) }; val ctx = LocalContext.current
    val rowTemp by vm.temporary.collectAsStateWithLifecycle()
    val hiddenCount = remember(m.content, rowTemp) { if (rowTemp) vm.tempHiddenCount(m.content) else 0 }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (m.kind == "image" && m.mediaPath == ChatFiles.DELETED) DeletedLine("Photo deleted")
        else if (m.kind == "image" && m.mediaPath != null) FileImage(m.mediaPath, Modifier.fillMaxWidth(0.6f), 600, desc = "Attached photo") { onImage(Viewing(listOf(m.mediaPath), own = true)) }
        val kept = remember(m.content) { app.caboose.docs.DocMessage.refs(m.content) }
        var open by rememberSaveable { mutableStateOf<String?>(null) }
        // A mail stands with its files in one card, see [MailCards]. One whose words were deleted is a line like any file.
        val cards = remember(kept) { app.caboose.docs.ChatMail.cards(kept.map { Triple(it.name, it.status, it.whole) }) }
        if (cards.isNotEmpty()) { val private = cards.any { asks(PrivatePapers.kept(vm.filesDir().resolve(kept[it.at].id))) }
            MailCards(cards, Modifier.widthIn(max = 320.dp), locked = AppLockUi.hides(private), onOpen = { c -> AppLockUi.unlocked(ctx, private, PrivateWords.UNLOCK) { open = kept[c.at].id } }) }
        files.filter { (_, status) -> !app.caboose.docs.ChatMail.isMail(status) && !app.caboose.docs.ChatMail.isWith(status) }.forEach { (name, status) ->
            val ref = kept.firstOrNull { it.name == name }; val private = ref != null && asks(PrivatePapers.kept(vm.filesDir().resolve(ref.id))); val shut = AppLockUi.hides(private)
            DocCard(name, if (shut) PrivateWords.PRIVATE else if (private) PrivateWords.line(status) else status, Modifier.widthIn(max = 320.dp), ref?.let { { AppLockUi.unlocked(ctx, private, PrivateWords.UNLOCK) { open = it.id } } }, locked = shut)
        }
        kept.firstOrNull { it.id == open }?.let { vm.filesDir().resolve(it.id).let { f -> AppLockUi.UnderLock(asks(PrivatePapers.kept(f)), { open = null }) { SentFile(it.name, f) { open = null } } } }
        // The menu sits beside the words, so it adds no height.
        if (typed.isNotBlank()) Row(Modifier.fillMaxWidth().semantics { isTraversalGroup = true }, horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            // Close to the bubble, so it reads as part of it. A screen reader comes to it after the words.
            Box(Modifier.offset(x = 10.dp).semantics { isTraversalGroup = true; traversalIndex = 1f }) { MessageActions(m, vm, last = false, canSpeak = false, speaking = false, skills = false) }
            UserBubble(app.caboose.vision.Look.shown(typed), Modifier.weight(1f, fill = false))
        }
        if (hiddenCount > 0) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Lamp(C.green, size = 7.dp)
                Text(TempPrivacyUiLogic.hiddenCountLine(hiddenCount), style = T.small.copy(fontSize = 12.sp), color = C.text2)
            }
        }
    }
}

/** A thing that About me kept from the chat, kept in the thread. */
@Composable
private fun MemoryChip(m: Message, onUndo: () -> Unit) {
    val bar = C.accent
    Column(Modifier.fillMaxWidth().padding(start = gutter()).clip(RoundedCornerShape(topEnd = 14.dp, bottomEnd = 14.dp)).background(C.surface).drawBehind { drawRect(bar, size = Size(4.dp.toPx(), size.height)) }.padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp)) {
        HeadingAction(heading = { Stencil("Kept in About me") }, action = { TextAction("Undo", onClick = onUndo) })
        Text(m.content, style = T.small, color = C.text, modifier = Modifier.padding(top = 4.dp, end = 8.dp))
    }
}

/** A fact from a photo, a file, a mail or a page. It is kept only when the person says so. */
@Composable
internal fun MemoryOfferCard(m: Message, onAnswer: (Boolean) -> Unit) {
    val o = remember(m.content) { MemoryOffer.of(m) }?.takeIf { it.state == MemoryOffer.OPEN } ?: return
    Column(Modifier.padding(start = gutter()).testTag("memory-offer").cardBox().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Stencil(MemoryOffer.ASK)
            Text(o.text, style = T.body, color = C.text)
            Text(MemoryOffer.line(o.from), style = T.small, color = C.text2)
        }
        ButtonPair {
            OutlineButton(MemoryOffer.NOT, spoken = "${MemoryOffer.NOT}, ${o.text}") { onAnswer(false) }
            OutlineButton(MemoryOffer.YES, spoken = "${MemoryOffer.YES}, ${o.text}") { onAnswer(true) }
        }
    }
}

internal fun shareImage(ctx: Context, path: String, tempDir: File? = null) {
    val src = File(path)
    val k = runCatching {
        require(src.isFile)
        ShareFiles.copyStripped(ctx, ShareFiles.folder(ctx, tempDir), src.name, "image/*", src)
    }.getOrNull() ?: return ShareFiles.tell(ctx, ShareFiles.Sent.NO_FILE.why)
    val chooser = Intent.createChooser(Intent(Intent.ACTION_SEND).setType("image/*").putExtra(Intent.EXTRA_STREAM, k.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share image")
    app.caboose.agent.TempResidue.requestCopyShareWarning(app.caboose.agent.TempResidue.ExportKind.SHARE, tempDir != null) {
        ShareFiles.startOrSay(ctx, chooser, false)
    }
}
internal fun saveImage(ctx: Context, path: String) {
    val src = File(path)
    if (!src.isFile) return
    val bytes = runCatching { app.caboose.vision.ImageMeta.strip(src.readBytes()) }.getOrElse {
        android.widget.Toast.makeText(ctx, "Could not save image.", android.widget.Toast.LENGTH_SHORT).show()
        return
    }
    val mime = app.caboose.vision.ImageMeta.mimeOf(bytes) ?: if (path.endsWith("png", ignoreCase = true)) "image/png" else "image/jpeg"
    val name = app.caboose.vision.ImageMeta.outputName(src.name, mime)
    val cv = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, name); put(MediaStore.Images.Media.MIME_TYPE, mime)
        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Caboose")
    }
    val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv) ?: return
    val wrote = runCatching {
        (ctx.contentResolver.openOutputStream(uri) ?: error("no stream")).use { o -> o.write(bytes) }
    }.isSuccess
    if (!wrote) {
        runCatching { ctx.contentResolver.delete(uri, null, null) }
        android.widget.Toast.makeText(ctx, "Could not save image.", android.widget.Toast.LENGTH_SHORT).show()
        return
    }
    android.widget.Toast.makeText(ctx, "Saved to Pictures/Caboose", android.widget.Toast.LENGTH_SHORT).show()
}

@Composable
fun SearchField(value: String, hint: String, modifier: Modifier = Modifier, spoken: String = hint, onChange: (String) -> Unit) {
    Row(modifier.fillMaxWidth().clip(PillShape).background(C.surface).border(2.dp, C.edge, PillShape).padding(horizontal = 16.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Image(androidx.compose.ui.graphics.vector.rememberVectorPainter(Ic.Search), null, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(C.text3), modifier = Modifier.size(20.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(hint, style = T.body, color = C.text3, maxLines = if (bigText()) 2 else 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            BasicTextField(value, onChange, textStyle = T.body.copy(color = C.text), cursorBrush = SolidColor(C.accent), singleLine = true, modifier = Modifier.fillMaxWidth().semantics { contentDescription = spoken })
        }
        if (value.isNotEmpty()) IconBtn(Ic.Close, "Clear", C.text3) { onChange("") }
    }
}


@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ChatScreen(vm: ChatVm, app: AppVm, onSkills: () -> Unit = {}, onSettings: () -> Unit = {}, onModels: () -> Unit = onSettings, onConnections: (String) -> Unit = {}, onPage: (String) -> Unit = {}, onSelfHelp: (String) -> Unit = {}, gear: Boolean = true, onTalk: (() -> Unit)? = null, onLibrary: (() -> Unit)?, actions: ActionBoard = ActionBoard(emptyList(), 0, 0), onYourTurn: (() -> Unit)? = null, sheet: ChatSheet? = null) {
    val ctx = LocalContext.current
    val messages by vm.messages.collectAsStateWithLifecycle()
    val live by vm.live.collectAsStateWithLifecycle()
    val title by vm.title.collectAsStateWithLifecycle()
    val s by app.settings.collectAsStateWithLifecycle()
    val link by app.link.collectAsStateWithLifecycle()
    val speaking by vm.speakingId.collectAsStateWithLifecycle()
    val drawing by vm.drawing.collectAsStateWithLifecycle()
    val recording by vm.recording.collectAsStateWithLifecycle()
    val transcribing by vm.transcribing.collectAsStateWithLifecycle()
    val convId by vm.convId.collectAsStateWithLifecycle()
    val temporary by vm.temporary.collectAsStateWithLifecycle()
    val tempSwitches by vm.tempSwitches.collectAsStateWithLifecycle()
    val tempPrivacy by vm.tempPrivacy.collectAsStateWithLifecycle()
    val lockRevision = AppLock.revision
    val chatFolderId = remember(convId) { HealthChats.folderId(ctx, convId) }
    val secret = remember(convId) { PrivateNotes.of(ctx, convId) > 0 }
    var chatFolderLoaded by remember(chatFolderId, secret) { mutableStateOf(chatFolderId <= 0L) }
    val chatFolder by produceState<Folder?>(null, chatFolderId, secret) {
        value = if (chatFolderId > 0L) HealthChats.healthFolder(ctx, convId) ?: FolderDesk.dao(ctx).one(chatFolderId) else null
        chatFolderLoaded = true
    }
    val chatHealth = chatFolderLoaded && (secret || chatFolder?.kind == Folder.HEALTH)
    var input by vm.draft
    // Told by the chat it came to: what is shared can open that chat, so a state of the chat before would take it.
    var sharedLink by rememberSaveable { mutableStateOf("") }; var sharedTo by rememberSaveable { mutableStateOf("") }
    val shareLink = sharedLink.takeIf { it.isNotEmpty() && sharedTo == convId.orEmpty() }
    var mode by vm.mode
    val caps by app.caps.collectAsStateWithLifecycle()
    val skillsOn = caps.skills && SkillPrefs.get(ctx).on.collectAsStateWithLifecycle().value
    val linkNote by app.linkNote.collectAsStateWithLifecycle()
    // A mode whose backing model has gone away is dropped, so nothing is left selected that can only fail.
    val toolOn = { n: String -> s.toolOn[n] != false && s.toolPerm[n] != "off" }
    val canSearch = caps.tools && toolOn("web_search") && TempPrivacyUiLogic.tempSearchAllowed(temporary, tempSwitches)
    val canPhone = caps.tools && Modes.phoneTools.any(toolOn) && TempPrivacyUiLogic.tempToolsAllowed(temporary, tempSwitches)
    val canImage = caps.image && TempPrivacyUiLogic.tempToolsAllowed(temporary, tempSwitches)
    LaunchedEffect(canImage, caps.clips, canSearch, canPhone, caps.research) {
        if ((!canImage && mode == "Image") || (!caps.clips && mode == "Audio") || (!canSearch && mode == "Search") || (!canPhone && mode == "Phone") || (!caps.research && mode == "Research")) mode = "Text"
    }
    // Research runs as a background job with its own notifications and saved report, which a temporary chat cannot have.
    LaunchedEffect(temporary) { if (temporary && mode == "Research") mode = "Text" }
    val making by vm.making.collectAsStateWithLifecycle()
    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    // A reminder is of no use without its notice, so the question comes once, right after the first one is set, and never again.
    val reminded = live?.steps?.any { it.name == Reminders.LABEL && it.status == "done" } == true
    LaunchedEffect(reminded) {
        val asked = Manifest.permission.POST_NOTIFICATIONS in app.prefs.value.askedPerms
        if (reminded && NoticeAsk.systemQuestion(android.os.Build.VERSION.SDK_INT, Notif.canPost(ctx), asked)) {
            app.prefs.update { it.copy(askedPerms = it.askedPerms + Manifest.permission.POST_NOTIFICATIONS) }
            notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    var attach by vm.attached
    var showAttach by remember { mutableStateOf(false) }
    var camUri by rememberSaveable { mutableStateOf<String?>(null) }
    /** The photo that is being taken is of a bill to pay. */
    var camBill by rememberSaveable { mutableStateOf(false) }
    /** The photo that is being taken is of a form to fill. */
    var camForm by rememberSaveable { mutableStateOf(false) }
    var formRetakeMsgId by rememberSaveable { mutableStateOf<Long?>(null) }
    var formRetakeFieldId by rememberSaveable { mutableStateOf<String?>(null) }
    var formAddMsgId by rememberSaveable { mutableStateOf<Long?>(null) }
    var formAddSheetMsgId by rememberSaveable { mutableStateOf<Long?>(null) }
    var viewImage by remember { mutableStateOf<Viewing?>(null) }
    var readySheet by remember { mutableStateOf(false) }
    var imageCount by rememberSaveable(convId) { mutableIntStateOf(1) }
    val queue by vm.queue.collectAsStateWithLifecycle()
    val waiting = queue.filter { it.conversationId == convId }
    val offline = link == Link.Down
    val density = LocalDensity.current
    // What stands at the foot lies over the page, which leaves room for it at its end, or ends above it where the ground is solid.
    // The thread waits for its height, so that it opens at its place and does not move by it.
    var foot by remember { mutableIntStateOf(-1) }
    val links by GatewayLink.all.collectAsStateWithLifecycle()
    val network by GatewayLink.network.collectAsStateWithLifecycle()
    val lists by Catalog.lists.collectAsStateWithLifecycle()
    // Each feature waits for the server of its own job, so one that is away dims only what it does.
    /** The chat server's name in the away line: given, else Your server, or the host with several unnamed servers. */
    val awayName = ServerLogic.chatAwayName(s)
    val spare by vm.spare.collectAsStateWithLifecycle()
    val atHome = remember(s, lists) { Spare.home(s, lists) != null }
    fun away(job: ModelJob) = links[s.of(job).id]?.link == Link.Down
    fun needs(job: ModelJob) = SendQueue.needs(s.label(job))
    // The app decides this by itself. Here it can be told.
    val menu = listOfNotNull(Todo("Search", Ic.Search, "Search the web").takeIf { canSearch }, Todo("Image", Ic.Palette, "Make a picture", needs(ModelJob.Images).takeIf { away(ModelJob.Images) }).takeIf { canImage },
        Todo("Research", Ic.Library, "Research a question", needs(ModelJob.Chat).takeIf { offline }).takeIf { caps.research && !temporary }, Todo("Audio", Ic.Wave, "Make a clip of my words", needs(ModelJob.Tts).takeIf { away(ModelJob.Tts) }).takeIf { caps.clips },
        Todo("Phone", Ic.Tool, "Do something on this phone").takeIf { canPhone })
    fun blocked(job: ModelJob) { vm.notice.tryEmit(needs(job)) }
    QueueRunner(vm, app)
    val computer = rememberComputerChat(app, s, live)
    val papers by vm.papers.list.collectAsStateWithLifecycle()
    val turn by vm.turn.collectAsStateWithLifecycle()
    LifecycleStartEffect(turn) { Turns.show(turn); onStopOrDispose { Turns.hide(turn); vm.left() } }
    val list = rememberLazyListState()
    StayAtEnd(list)
    val snack = remember { SnackbarHostState() }
    val privacy = rememberPrivacy { snack.offerUndo(ctx, it) }.takeIf { !temporary }
    val scope = rememberCoroutineScope()
    DocumentUndo(vm.papers, snack)
    val kb = LocalSoftwareKeyboardController.current
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val keys = hasKeyboard()
    val busy = live != null
    val spareAsk = (spare as? Spare.Ask)?.takeIf { waiting.isNotEmpty() && !busy }
    val helped = (spare as? Spare.Use)?.name.orEmpty()
    val awayRetry by vm.awayRetry.collectAsStateWithLifecycle()
    val retryState = awayRetry.shown(s.of(ModelJob.Chat).id, link, vm.clock())
    val retry = { vm.retryServer(app) }
    val retryView = androidx.compose.ui.platform.LocalView.current
    LifecycleResumeEffect(vm) { vm.settleRetry(); onPauseOrDispose {} }
    LaunchedEffect(vm) { vm.retrySaid.collect { retryView.announceForAccessibility(it) } }
    // A pick that waits locks its card like one that was sent.
    val picks = remember(messages, queue) { (messages.filter { it.role == "user" }.map { it.mediaPath } + queue.map { it.ref }).mapNotNull { UiShow.picksOf(it) }.toMap() }
    val shownModel = s.chatModel
    val convRow by vm.conv.collectAsStateWithLifecycle()
    val kept by vm.kept.collectAsStateWithLifecycle()
    val unsearched = remember(messages) { SearchCheck.missed(messages) }
    val usual = s.pick(ModelJob.Chat).copy(model = s.chatModel)
    val firsts = remember(messages) { AskAnother.firsts(messages) }
    val second = remember(messages, s, lists) { AskAnother.offer(messages, usual)?.takeIf { AskAnother.offered(s, lists, it) } }
    // While somebody else answers, the next message does not go to the usual model.
    val next = if (vm.spare.collectAsStateWithLifecycle().value is Spare.Use) "" else remember(messages, s) { AskAnother.next(messages, AskAnother.named(shownModel, s.of(ModelJob.Chat).name)) }
    /** The pasted text that is open, with its words as they are now. */
    var pasted by remember { mutableStateOf<Pair<Attachment.Doc, String>?>(null) }
    /** The mail beside the text box that is being read, and the page to pick more of them. */
    var mailOpen by remember { mutableStateOf<Attachment.Doc?>(null) }
    var pickMails by rememberSaveable { mutableStateOf(false) }
    /** A mail of a card that is being read. */
    var found by remember { mutableStateOf<app.caboose.cards.FactRow?>(null) }
    val hasMail = rememberHasMail()
    var asking by remember { mutableStateOf<Pair<AskAnother.Offer, String>?>(null) }
    val reads = { Meter.used(convRow?.sys.orEmpty(), convRow?.summary.orEmpty(), messages, convRow?.summaryUpTo ?: 0, kept) }
    val another = remember(second, s, lists, links) { second?.let { o ->
        val tap = AskAnother.tap(s, lists, o, links.filterValues { it.link == Link.Down }.keys)
        if (tap.ask == null) listOf(MsgAction("Ask another model") { asking = o to tap.why })
        else listOf(MsgAction("Ask another model", note = AskAnother.who(s, tap.ask)) { vm.askAnother(o, tap.ask, AskAnother.reread(reads())) }, MsgAction("Pick another model") { asking = o to "" })
    }.orEmpty() }

    fun add(items: List<Attachment>, note: String = "") {
        scope.launch {
            val good = items.filter { it !is Attachment.Image || readablePhoto(ctx, it.uri) }
            // With Make a picture no more than the model takes at once, the picture of the chat included, when its server says how many.
            val most = if (mode == "Image" && good.any { it is Attachment.Image }) vm.picturesTaken(vm.changing(messages)) else 0
            val free = if (most > 1) most - (if (vm.changing(messages) == null) 0 else 1) - attach.count { it is Attachment.Image } else MAX_ATTACH
            val room = minOf(MAX_ATTACH - attach.own().size, free)
            attach = attach + good.take(room.coerceAtLeast(0))
            val msg = if (good.size < items.size) photoNote(items.size - good.size) else if (good.size > room) (if (room == free) "This model takes $most pictures at once." else "Up to $MAX_ATTACH attachments.") else note
            if (msg.isNotBlank()) snack.showSnackbar(msg)
        }
    }
    val pickPhotos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_ATTACH)) { uris -> add(uris.map { Attachment.Image(it, "photo") }) }
    fun photoTaken(ok: Boolean) {
        val u = camUri?.let(Uri::parse) ?: return
        camUri = null
        val retakeId = formRetakeMsgId
        val retakeField = formRetakeFieldId
        val addId = formAddMsgId
        if (camForm) {
            formRetakeMsgId = null
            formRetakeFieldId = null
            formAddMsgId = null
        }
        val retakeMsg = if (ok && camForm && retakeId != null && retakeField != null) messages.firstOrNull { it.id == retakeId } else null
        val addMsg = if (ok && camForm && addId != null) messages.firstOrNull { it.id == addId } else null
        if (ok && camBill) vm.bills.scan(listOf(u)) { runCatching { ctx.contentResolver.delete(u, null, null) } }
        else if (retakeMsg != null && retakeField != null) vm.forms.retakeField(retakeMsg, retakeField, u) { runCatching { ctx.contentResolver.delete(u, null, null) } }
        else if (addMsg != null) vm.forms.addPages(addMsg, listOf(u)) { runCatching { ctx.contentResolver.delete(u, null, null) } }
        else if (ok && camForm) vm.forms.read(listOf(u)) { runCatching { ctx.contentResolver.delete(u, null, null) } }
        else if (ok) add(listOf(Attachment.Image(u, "photo"))) else runCatching { ctx.contentResolver.delete(u, null, null) }
    }
    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> photoTaken(ok) }
    var scanning by remember { mutableStateOf(false) }
    var formSheet by remember { mutableStateOf(false) }
    val pickBill = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_ATTACH)) { vm.bills.scan(it) }
    val pickBillFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> u?.let { vm.bills.scan(listOf(it)) } }
    val pickForm = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(FormNote.MAX_PAGES)) { vm.forms.read(it) }
    val pickFormFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> u?.let { vm.forms.read(listOf(it)) } }
    val pickFormAdd = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(FormNote.MAX_PAGES)) { uris ->
        val target = formAddMsgId?.let { id -> messages.firstOrNull { it.id == id } }
        formAddMsgId = null
        if (target != null && uris.isNotEmpty()) vm.forms.addPages(target, uris)
    }
    val pickFormAddFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        val target = formAddMsgId?.let { id -> messages.firstOrNull { it.id == id } }
        formAddMsgId = null
        if (target != null && u != null) vm.forms.addPages(target, listOf(u))
    }
    fun openCamera() {
        val u = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", vm.cameraFile())
        camUri = u.toString()
        try { takePhoto.launch(u) } catch (_: ActivityNotFoundException) { photoTaken(false); scope.launch { snack.showSnackbar("No camera app found.") } }
    }
    // The manifest declares the camera for Live, and Android then refuses to open the camera app until the permission is granted.
    val camPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) openCamera() else scope.launch {
            if (snack.showSnackbar("Camera is blocked.", "Open settings", duration = androidx.compose.material3.SnackbarDuration.Long) == androidx.compose.material3.SnackbarResult.ActionPerformed) openAppSettings(ctx)
        }
    }
    fun camera() { if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) openCamera() else camPerm.launch(Manifest.permission.CAMERA) }
    fun copyScanned(uris: List<Uri>): List<Uri> = uris.mapNotNull { u ->
        runCatching {
            val dest = vm.cameraFile()
            (ctx.contentResolver.openInputStream(u) ?: return@mapNotNull null).use { input ->
                dest.outputStream().use { input.copyTo(it) }
            }
            FileProvider.getUriForFile(ctx, ctx.packageName + ".files", dest)
        }.getOrNull()
    }
    val scanPaper = rememberPaperScanner(
        onDelivered = { res ->
            if (camForm) {
                val addId = formAddMsgId
                formAddMsgId = null
                formRetakeMsgId = null
                formRetakeFieldId = null
                val inputs = ScanPlan.paperInputs(res.pdf, res.pages, FormNote.MAX_PAGES)
                val addMsg = addId?.let { id -> messages.firstOrNull { it.id == id } }
                if (addMsg != null) vm.forms.addPages(addMsg, inputs)
                else vm.forms.read(inputs)
            } else if (camBill) {
                vm.bills.scan(ScanPlan.paperInputs(res.pdf, res.pages, PaperPages.MAX_PAGES))
            } else {
                val room = (MAX_ATTACH - attach.own().size).coerceAtLeast(1)
                val pages = res.pages.take(room)
                scope.launch {
                    val copied = withContext(Dispatchers.IO) { copyScanned(pages) }
                    if (copied.isEmpty()) snack.showSnackbar("A picture could not be opened.")
                    else add(copied.map { Attachment.Image(it, "photo") })
                }
            }
        },
        onFallback = ::camera,
    )
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> vm.attachFiles(uris) }
    var askMic by remember { mutableStateOf(false) }
    val micPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        // After a lasting no Android shows no question any more, so the way to change it is offered here.
        if (ok) vm.startDictation() else scope.launch {
            if (snack.showSnackbar("Dictation needs the microphone.", "Open settings", duration = androidx.compose.material3.SnackbarDuration.Long) == androidx.compose.material3.SnackbarResult.ActionPerformed) openAppSettings(ctx)
        }
    }
    fun startMic() {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) vm.startDictation() else askMic = true
    }
    // The mic of the box on a folder page: the sheet opens listening.
    if (sheet?.dictate == true) LaunchedEffect(sheet) { startMic() }
    // Try again on a row of Work asks the failed answer again once it is open.
    if (sheet?.retry == true) LaunchedEffect(sheet, messages.isNotEmpty()) { if (messages.lastOrNull()?.kind == "error") vm.regenerate() }
    var askEar by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.transcript.collect { input = (input + " " + it).trim() } }
    val typeHere = remember { FocusRequester() }; val button = remember { FocusRequester() }
    val window = androidx.compose.ui.platform.LocalWindowInfo.current
    // What another app shares goes to the chat, never into the question of a folder.
    if (sheet == null) LaunchedEffect(Unit) {
        Handoff.pending.collect { p ->
            if (p == null) return@collect
            // It goes to what already waits in the new chat. A temporary chat ends here, any other keeps its own unsent message.
            vm.newChat()
            if (p.text.isNotEmpty() || p.images.isNotEmpty() || p.files.isNotEmpty() || p.pasted.isNotEmpty()) mode = "Text"
            input = Handoff.after(input, p.text)
            if (p.pasted.isNotEmpty()) vm.paste(p.pasted)
            if (p.shared && mode == "Text") { ShopLinks.one(p.text).takeIf { it.isNotEmpty() }?.let { sharedLink = it; sharedTo = vm.convId.value.orEmpty() } }
            vm.bills.shared(p) {
                vm.paper.value = p.files.all { classify(it.mime, it.name) == FileKind.Pdf }
                if (p.images.isNotEmpty()) add(p.images.map { Attachment.Image(it, "shared image") })
                p.files.forEach { vm.attachFile(it.uri, it) }
            }
            Handoff.consume(p)
            typeHere.focusAndShow(window, kb)
        }
    }
    // Turning or folding the phone rebuilds the screen and drops focus. With a keyboard it would land on New chat, where Enter leaves the chat.
    var typing by rememberSaveable { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    // The loss during that rebuild comes before the state is saved, and must not count as leaving the field.
    val life = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(Unit) { if (typing) typeHere.focusSoon() }
    // A reader that opens with the same change covers the chat, and its own text box takes the focus.
    LaunchedEffect(Unit) { ComposerFocus.wanted.collect { if (it) { composed(); if (!vm.papers.covers) { typeHere.focusAndShow(window, kb); ComposerFocus.wanted.value = false } } } }
    // A reason takes longer to read than "Copied".
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    LaunchedEffect(Unit) { NotSuggestedStore.notes.collect { (said, undo) -> launch { if (snack.offerUndo(ctx, said)) undo() } } }
    LaunchedEffect(Unit) { vm.hearTrouble() }
    LaunchedEffect(Unit) { vm.notice.collect { vm.notice.resetReplayCache(); snack.showSnackbar(it, duration = if (it.length > 60) androidx.compose.material3.SnackbarDuration.Long else androidx.compose.material3.SnackbarDuration.Short) } }
    LaunchedEffect(s.memSpaceGone) { if (s.memSpaceGone.isNotBlank()) { snack.showSnackbar(MemSpaces.goneLine(s.memSpaceGone), duration = androidx.compose.material3.SnackbarDuration.Long); app.prefs.update { it.copy(memSpaceGone = "") } } }
    // A receipt has no row of its own once its answer is there: the card stands in the answer.
    val results = remember(messages) { EventResults.of(messages) }; val written = remember(messages) { EventResults.last(messages) }
    // While the turn runs the card stands under its steps, where it stays with the answer.
    val running by remember(results, messages) { derivedStateOf { live?.takeUnless { it.onlyWorking && messages.any { m -> m.id in drawing } }?.steps?.map { it.id }.orEmpty().let { ids -> results.filter { g -> g.at == null && g.events.isNotEmpty() && calls(listOf(g)).any { it in ids } } } } }
    val thread = remember(messages, results, running) { val inside = results.flatMap { g -> g.rows.map { it.id }.drop(if (g.at == null && g !in running) 1 else 0) }.toSet(); if (inside.isEmpty()) messages else messages.filter { it.id !in inside } }
    val newestAnswerAt = if (thread.lastOrNull()?.role == "assistant") thread.lastIndex else -1
    val follow = rememberFollow(list, live != null, sent = waiting.lastOrNull()?.id ?: messages.lastOrNull { it.role == "user" }?.id, ask = live?.gate != null, chat = convId, newestAnswer = newestAnswerAt, keep = { vm.talked.also { vm.talked = false } })

    val steady = remember(convId) { Steady(covers = !listens(ctx)) }
    LaunchedEffect(live?.gate != null) { if (live?.gate != null) steady.free() }

    val place by vm.place.collectAsStateWithLifecycle()
    LaunchedEffect(place, messages) {
        val at = place?.takeIf { it.chat == convId }?.index(thread) ?: return@LaunchedEffect
        // After the jump to the end that a chat opens with.
        repeat(3) { androidx.compose.runtime.withFrameNanos { } }
        follow.back(); steady.free(); list.scrollToItem(at); vm.place.value = null
    }

    // A finished reply is announced once, not token by token: a live region would also be a stop with no words on the screen.
    val view = androidx.compose.ui.platform.LocalView.current
    var wasLive by remember(convId) { mutableStateOf(false) }
    var before by remember(convId) { mutableStateOf<Long?>(null) }
    val newest = messages.lastOrNull { it.role == "assistant" }
    LaunchedEffect(live != null, newest?.id) {
        if (live != null) { if (!wasLive) before = newest?.id; wasLive = true }
        // A message that waits for the server ends the work without an answer, and the last one is not news.
        else if (wasLive && newest != null && newest.id != before) {
            // A screen reader first says what the button it stands on is now, and would cut off what came before that.
            delay(SETTLED_MS); if (!HealthChats.shut(ctx, convId)) view.announceForAccessibility(spokenEnd(newest)); wasLive = false
        }
    }
    val photos = attach.count { it is Attachment.Image }
    /** What Make a picture would change, and how many pictures the model takes that changes it: 0 for none, -1 while nobody knows. */
    val change = if (mode == "Image") vm.changing(messages) else null
    val changed = change.takeIf { attach.none { it is Attachment.Image && it.turned } }
    var taken by remember { mutableIntStateOf(-1) }
    LaunchedEffect(mode == "Image", changed?.model, changed == null, photos > 0, lists) { taken = if (mode == "Image" && photos > 0) vm.picturesTaken(changed) else -1 }
    val attachFault = attachNote(mode, attach.size)
    val reading by vm.readingFile.collectAsStateWithLifecycle()
    val bill by vm.bills.reading.collectAsStateWithLifecycle()
    val formReading by vm.forms.reading.collectAsStateWithLifecycle()
    val shared by vm.paper
    val cannotSend = reading != null || bill != null || formReading != null || attachFault != null || (mode == "Image" && input.isBlank() && photos == attach.size) || (mode == "Audio" && input.length > AudioStore.MAX_CHARS) || (mode in SendQueue.needsGateway && away(SendQueue.job(mode)))
    val activeTempSnap = if (temporary) tempPrivacy ?: TempChatPrivacy.snapshot(tempSwitches, s) else null
    LaunchedEffect(temporary, s.searchBy) { if (temporary) vm.refreshTempPrivacy() }
    var showTempPrivacy by remember { mutableStateOf(false) }
    var pendingTempSend by remember { mutableStateOf<PendingTempSend?>(null) }
    var preparingTempSend by remember { mutableStateOf(false) }
    LaunchedEffect(temporary) { if (!temporary) { showTempPrivacy = false; pendingTempSend = null } }
    fun finishSend(curInput: String, curAttach: List<Attachment>, curMode: String, curCount: Int, curAbout: String, redaction: ChatVm.TempRedactionDraft? = null) {
        val took = vm.send(curInput, curAttach, curMode, count = curCount, about = curAbout, redaction = redaction)
        if (took) { input = ""; attach = emptyList(); mode = "Text"; imageCount = 1; kb?.hide(); typing = false
            // A text box that keeps the focus opens the keyboard again when a window over the chat, such as the browser, closes. With real keys it stays, to type on.
            // A screen reader that loses its place, as when the words it stood on become the saved answer, goes to what has the focus.
            if (!keys) { if (listens(ctx)) runCatching { button.requestFocus() } else focus.clearFocus() } }
    }
    fun submit() {
        // Research and Audio never call the chat model; every mode is one-shot.
        when (mode) {
            "Research" -> { vm.planResearch(input); input = ""; attach = emptyList(); mode = "Text"; imageCount = 1; kb?.hide(); typing = false; if (!keys) { if (listens(ctx)) runCatching { button.requestFocus() } else focus.clearFocus() } }
            "Audio" -> { vm.makeAudio(input); input = ""; attach = emptyList(); mode = "Text"; imageCount = 1; kb?.hide(); typing = false; if (!keys) { if (listens(ctx)) runCatching { button.requestFocus() } else focus.clearFocus() } }
            else -> {
                val curInput = input
                val curAttach = attach
                val curMode = mode
                val curCount = imageCount
                val curAbout = if (vm.quotes(mode)) vm.quote.value else ""
                if (!temporary) {
                    finishSend(curInput, curAttach, curMode, curCount, curAbout)
                    return
                }
                if (preparingTempSend) return
                if (curInput.isBlank() && curAttach.isEmpty()) return
                if (curMode == "Image" && (tempSwitches.localOnly || !tempSwitches.researchAndTools)) {
                    finishSend(curInput, curAttach, curMode, curCount, curAbout)
                    return
                }
                val rawQuoted = Quote.join(curAbout, curInput.trim())
                val hasOptedInDoc = curAttach.any { it is Attachment.Doc && tempSwitches.shouldRedactAttachment(it.id) }
                if (rawQuoted.isBlank() && !hasOptedInDoc) {
                    finishSend(curInput, curAttach, curMode, curCount, curAbout)
                    return
                }
                preparingTempSend = true
                scope.launch {
                    val draft = try { vm.prepareTempRedaction(rawQuoted, curAttach) } finally { preparingTempSend = false }
                    if (TempPrivacyUiLogic.needsRedactionReview(draft)) {
                        pendingTempSend = PendingTempSend(curInput, curAttach, curMode, curCount, curAbout, draft)
                    } else {
                        finishSend(curInput, curAttach, curMode, curCount, curAbout, draft)
                    }
                }
            }
        }
    }
    /** The card goes with the decision. A screen reader stands on Stop next, which is there for as long as the answer is. */
    fun decide(allow: Boolean, always: Boolean = false) { if (listens(ctx)) runCatching { button.requestFocus() }; vm.resolveGate(allow, always) }
    val about by vm.about.collectAsStateWithLifecycle()
    val lastAssistant = messages.lastOrNull { it.role == "assistant" }?.id
    LaunchedEffect(convId, lastAssistant, temporary) { if (!temporary && lastAssistant != null) vm.see(convId, lastAssistant) }
    val explainInfo = remember(convId) { ExplainChats.of(ctx, convId) }
    val chatLocked = chatHealth && AppLock.applies(ctx) && AppLock.shut(ctx)
    val explainPaper by produceState<FolderMail?>(null, explainInfo?.folderId, explainInfo?.paperId, chatLocked) {
        value = if (chatLocked || explainInfo == null || explainInfo.paperId <= 0L) null
        else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            FolderDesk.dao(ctx).mailsOf(listOf(explainInfo.paperId)).firstOrNull()
        }
    }
    var savedExplainIds by remember(convId) { mutableStateOf<Set<Long>>(emptySet()) }
    val openExplainReport: (() -> Unit)? = if (explainInfo != null && explainInfo.leads) {
        {
            val at = if (explainInfo.paperId > 0L) "paper:${explainInfo.paperId}" else ""
            Links.wanted.value = Place.Folder(explainInfo.folderId, at)
        }
    } else null
    if (!chatFolderLoaded && chatFolderId > 0L) {
        Box(Modifier.fillMaxSize().background(C.bg))
        return
    }
    if (chatLocked) {
        chatFolder?.let { f -> LockedFolderScreen(f, HealthWords.lockedChat(f.shown), onLibrary) }
    }
    // What is half typed in a window of the chat is there again after the unlock.
    AppLockUi.UnderLock(chatHealth) {
    val win = rememberWin(); val short = win.short; val big = win.bigFont
    Box(Modifier.fillMaxSize().background(C.bg)) {
    // A phone on its side, or a small one with large text, keeps a strip above the keyboard that is just high enough for the text box.
    val tight = Adaptive.tight(win.heightDp, win.fontScale); val squeezed = (short || tight) && WindowInsets.isImeVisible
    // Large text and the keyboard together leave one row above the text box, or nothing is left of the answer.
    val crowded = big && WindowInsets.isImeVisible
    // The card that asks who may answer finds no room then, so it comes when there is a question to send, and the keyboard goes for it.
    val room = !crowded || queue.isNotEmpty()
    LaunchedEffect(crowded && room && computer?.asks == true) { if (crowded && room && computer?.asks == true) kb?.hide() }
    Column(Modifier.fillMaxSize().then(if (squeezed) Modifier.statusBarsPadding() else Modifier).imePadding()) {
        val canSwitchTemp = TempChat.canSwitch(convId, live != null)
        val pillInBar = TempPrivacyUiLogic.pillInBar(temporary, big, win.widthDp)
        if (sheet != null) SheetBar(if (convId == null) "New question" else title, sheet.onClose, going = live != null && live?.gate == null)
        else if (!squeezed) ScreenBar(if (temporary) "Temporary" else title, fit = temporary, calm = true, leading = onLibrary?.let { go -> { IconBtn(Ic.Back, "Back to chats", onClick = go) } }) {
            if (canSwitchTemp) IconToggle(Ic.ChatTemp, "Temporary chat", temporary, vm::setTemporary)
            if (pillInBar) TempPrivacyPill { showTempPrivacy = true }
            PanelToggle()
            MoreMenu(listOfNotNull(
                MsgAction("Auto mode", note = if (s.autoMode) "On. Nothing asks first" else "Off. Tools ask first") { app.prefs.update { it.copy(autoMode = !it.autoMode) } },
                if (caps.tts) MsgAction("Read answers aloud", note = if (s.speakReplies) "On" else "Off") { app.prefs.update { it.copy(speakReplies = !it.speakReplies) } } else null,
                if (big) MsgAction("New chat", Ic.Plus) { vm.newChat() } else null,
                if (big) MsgAction("New temporary chat", Ic.Plus) { vm.newTemporaryChat() } else null,
            ), C.text, "More for this chat", visible = if (big) "Menu" else null)
            if (!big) {
                IconBtnLong(Ic.Plus, "New chat", "New temporary chat", vm::newTemporaryChat, vm::newChat)
            }
        }
        Column(steady.lines()) {
        if (activeTempSnap != null && !(squeezed && messages.isNotEmpty())) {
            TempStatusLine(activeTempSnap, showPrivacyPill = !pillInBar) { showTempPrivacy = true }
        }
        if (sheet == null && s.connectedLine && link == Link.Ok && !temporary && messages.none { it.role == "assistant" }) Notice(C.greenBg, C.green, { Text("Connected to ${ServerLogic.connectedLineName(s, lists)}.", style = T.small, color = C.text) }) { TextAction("What works", C.text) { readySheet = true } }
        if (sheet == null) { MemChatStrip(convId, temporary, s); MailCodeCard() }
        SignInAgain { vm.notice.tryEmit(it) }
        ScreenLane.TaskCard(convId)
        BrowserCard(convId, live?.steps.orEmpty())
        if (link == Link.Refused) {
            Notice(C.redBg, C.accent, { Text(linkNote.ifBlank { "Your server is not answering." }, style = T.small, color = C.text) }) { TextAction("Settings", onClick = onModels) }
        }
        // Never moved to another model without a word: chats keep the chosen one until somebody picks.
        // The question who answers comes first, and needs the room.
        if (link != Link.Refused && spareAsk == null) ServerLogic.chatGone(s, lists)?.let { why ->
            val sv = s.of(ModelJob.Chat); var choosing by remember { mutableStateOf(false) }
            // There are models to choose from, so the choice is one tap away.
            val here = Jobs.use(s, ModelJob.Chat, lists)?.model?.isEmpty() == true && lists[sv.id]?.unlisted == false
            Notice(C.amberBg, C.amber, { Text(why, style = T.small, color = C.text) }) { if (here) TextAction("Choose", C.amberText) { choosing = true } else TextAction("Settings", C.amberText, onClick = onModels) }
            if (choosing) JobPicker(app, ModelJob.Chat, sv, say = { if (it.isNotBlank()) vm.notice.tryEmit(it) }) { choosing = false }
        }
        }

        // The keyboard and large text leave no room for it.

        // An approval or the keyboard in a short window needs the height more than the options do.
        val roomy = !short || (live?.gate == null && !squeezed)
        val blank = messages.isEmpty() && live == null && waiting.isEmpty()
        val chatServer = s.of(ModelJob.Chat).id
        val starters = remember(caps, s, lists, temporary, chatServer, canSearch, canImage) {
            Starters.list(Starters.State(
                listLoaded = lists[chatServer] != null,
                fromBackup = s.fromBackup,
                temporary = temporary,
                webSearch = canSearch,
                reminders = caps.tools && toolOn(Reminders.NAME),
                calendar = caps.tools && toolOn("calendar_read") && CalendarAccess.has(ctx),
                images = canImage,
            ))
        }
        val folded by vm.folded.collectAsStateWithLifecycle()
        val newAt = if (sheet == null) null else newLineAt(convId, thread, sheet.seen)
        val solid = solidFoot(); val high = with(density) { foot.coerceAtLeast(0).toDp() }; val under = if (solid) 0.dp else high
        Box(Modifier.weight(1f).fillMaxWidth()) {
        ClearOf(under) { Box(Modifier.fillMaxSize().padding(bottom = high - under)) {
        if (blank && sheet != null) SheetStart(sheet.folder, folded, Modifier.fillMaxSize(), under) { sheet.onOpen(it) }
        else if (blank) {
            Column(Modifier.fillMaxSize().then(steady.thread()).verticalScroll(rememberScrollState()).padding(vertical = if (big) 4.dp else 12.dp).padding(bottom = under), verticalArrangement = if (big) Arrangement.Top else Arrangement.Center, horizontalAlignment = Alignment.Start) {
                var glance by remember { mutableStateOf(false) }
                val start by vm.skill.collectAsStateWithLifecycle()
                if (activeTempSnap != null && start == null) {
                    TempEmptyState(s, activeTempSnap, compact = big)
                    Spacer(Modifier.height(12.dp))
                } else {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                        // With the card on the page the suggestions need the room of the mark.
                        if (!glance && !big) { ArchMark(54.dp); Spacer(Modifier.height(18.dp)) }
                        start?.let { SkillStartNote(it) } ?: Display("What are we working on?", 40)
                        Spacer(Modifier.height(if (big) 12.dp else 20.dp))
                        // The card reads Nowledge Mem, which a temporary chat never does.
                        if (!temporary && start == null) WorkingMemoryCard(app.prefs, s) { glance = it }
                    }
                }
                // The offline line stacks above the chips instead of covering them.
                computer?.let { ComputerInChat(it, room) }
                if (spareAsk == null && !crowded && computer?.asks != true) Box(Modifier.floats(C.amberBg)) { QueueBanner(link, linkNote, queue, convId, awayName, home = atHome, by = helped, network = network, retry = retryState, says = linkNote.takeIf { computer != null }.orEmpty(), onRetry = retry) { vm.open(it) } }
                Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                    // Large text gives the room to the starters, and the Timetable still carries Your turn.
                    if (start == null && (!big || starters.isEmpty()) && onYourTurn != null && ActionRules.showChatNudge(
                            emptyChat = true,
                            temporary = temporary,
                            count = actions.count,
                            typing = typing || WindowInsets.isImeVisible,
                            draft = input,
                        )
                    ) {
                        YourTurnNudge(actions.count, actions.overdueCount, onClick = onYourTurn)
                        Spacer(Modifier.height(12.dp))
                    }
                    val shown = when { start != null -> emptyList(); big && temporary -> emptyList(); big -> starters.take(2); else -> starters }
                    if (shown.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        shown.forEach { sg -> Chip(sg.text, null, lines = Int.MAX_VALUE) { vm.send(sg.text, emptyList(), sg.mode) } }
                    }
                }
            }
        } else if (foot >= 0) {
            val firstExplainAssistant = if (explainInfo != null) thread.firstOrNull { it.role == "assistant" && it.kind != "error" }?.id else null
            val activeFolder = if (temporary) null else activeChatFolder(ctx, convId, about, messages)
            val gone = remember(messages) { UndoChain.gone(messages) }
            CompositionLocalProvider(LocalGone provides gone) { LazyColumn(Modifier.fillMaxSize().then(steady.thread()).nestedScroll(rememberFollowScroll(follow, list)), state = list, contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 16.dp + under), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                val under = CalendarAdd.placed(messages)
                if (sheet != null && folded != null && folded != convId) item("folded") { folded?.let { FoldedLine(it) { id -> sheet.onOpen(id) } } }
                val result: @Composable (EventGroup, List<ToolStep>, Modifier) -> Unit = { g, steps, mod ->
                    val news = activeFolder?.takeIf { g.rows.all { CalendarAdd.onlyAdded(it.made) } && !g.events.any { it.gone } }
                    EventResultCard(g, EventCardDoes(vm.events, auto = remember(g, steps) { val by = g.step.flatMap { CalendarAdd.written(it.made).map { w -> w.call } }; steps.any { it.id in by && it.decision == "auto" } },
                        undoes = remember(g, messages.size) { g.step.any { CalendarAdd.undoes(messages, it) } }, written = written, folder = news?.let { "Also add to ${it.shown}" }.orEmpty(), onFolder = { news?.let { f -> g.rows.forEach { vm.addCalendarReceiptToFolder(it, f.id) } } }, live = live != null && steps === live?.steps), mod)
                }
                items(thread, key = { it.id }) { m ->
                    Column {
                    if (m.id == newAt) NewLine()
                    when {
                        m.kind == "memory" -> MemoryChip(m) { vm.undoMemory(m) }
                        m.kind == MemoryOffer.KIND -> MemoryOfferCard(m) { vm.answerOffer(m, it) }
                        m.kind == CalendarAdd.OUT -> if (m.id !in under) DeletedLine(m.content)
                        m.kind == CalendarAdd.KIND -> results.firstOrNull { it.id == m.id }?.let { g -> if (g.events.isNotEmpty()) result(g, emptyList(), Modifier.padding(start = gutter())) }
                        m.kind == FolderTool.KIND -> Box(Modifier.padding(start = gutter())) { FolderCard(m.content, onUndo = { vm.undoNote(m) }, onPerson = { vm.choosePerson(m, it) }, here = sheet != null, page = if (sheet != null) vm.exchangeFolder else 0, onPlan = { vm.planTap(m, it) }) }
                        m.kind == BillNote.KIND -> BillCardRow(m, vm.bills, app.prefs, temporary)
                        m.kind == LetterNote.KIND -> CompositionLocalProvider(LocalPrivacy provides privacy) { LetterCardRow(m, vm.letters, vm.bills, temporary) }
                        m.kind == FormNote.KIND -> FormCardRow(
                            m = m,
                            desk = vm.forms,
                            temporary = temporary,
                            snack = snack,
                            onChooseModel = onModels,
                            onOpenCameraForRetake = { fieldId ->
                                camForm = true
                                camBill = false
                                formAddMsgId = null
                                formRetakeMsgId = m.id
                                formRetakeFieldId = fieldId
                                camera()
                            },
                            onOpenAddPage = { formAddSheetMsgId = m.id },
                        )
                        m.kind == JobNote.KIND -> JobCardRow(m)
                        m.kind == SignInNote.KIND -> SignInCardRow(m, ready = !busy) { vm.lookAgain(m) }
                        m.kind == ShopDraftNote.KIND -> ShopDraftCardRow(m, temporary)
                        m.kind == WatchDraftNote.KIND -> WatchDraftCardRow(m, temporary, snack)
                        m.kind == WatchUpdateNote.KIND -> WatchUpdateCardRow(m, snack)
                        m.kind == ShopListingNote.KIND -> ShopListingCardRow(m)
                        m.kind == DoctorTool.KIND -> DoctorChatCardRow(m)
                        m.kind == ShopIdeasNote.KIND -> ShopIdeasCardRow(m)
                        m.kind == "msgdraft" -> MessageDraftCardRow(m, temporary)
                        m.kind == DocCard.KIND -> DocumentRow(m, DocCard.of(m)?.doc.let { id -> papers == null || papers!!.any { it.id == id } }, vm.papers::open)
                        papers?.let { Reports.of(m, it) } != null -> papers?.let { Reports.of(m, it) }?.let { d -> ReportRow(d, vm.papers::open) }
                        m.kind == "ui" -> UiCardView(m, picks[m.id], enabled = !busy, files = vm::sharing) { vm.pickCard(m, it) }
                        m.kind == SelfHelp.KIND -> StateCardRow(m, onScreen = onSelfHelp)
                        m.kind == ResearchJob.KIND -> {
                            val rRun = remember(m.content) { ResearchJob.decode(m.content) }
                            val rUse = remember(s) { Jobs.research(s) }
                            val rHist = remember(s, rRun?.depth, rUse) {
                                rRun?.let { s.researchMinutes[ResearchDepth.historyKey(it.parsedDepth, rUse.server, rUse.model)].orEmpty() }.orEmpty()
                            }
                            val canPickResearch = remember(s, lists) { ServerLogic.shown(s, ModelJob.Research, lists) }
                            ResearchCard(
                                m = m,
                                onAnswer = { vm.answerResearch(m, it) },
                                onEdit = { vm.editResearch(m, it) },
                                onStart = {
                                    val asked = Manifest.permission.POST_NOTIFICATIONS in app.prefs.value.askedPerms
                                    if (NoticeAsk.systemQuestion(android.os.Build.VERSION.SDK_INT, Notif.canPost(ctx), asked)) {
                                        app.prefs.update { it.copy(askedPerms = it.askedPerms + Manifest.permission.POST_NOTIFICATIONS) }
                                        notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                    vm.startResearch(m)
                                },
                                needsNotices = NoticeAsk.systemQuestion(android.os.Build.VERSION.SDK_INT, Notif.canPost(ctx), Manifest.permission.POST_NOTIFICATIONS in s.askedPerms),
                                noticeLine = NoticeAsk.RESEARCH,
                                onAllowNotices = {
                                    app.prefs.update { it.copy(askedPerms = it.askedPerms + Manifest.permission.POST_NOTIFICATIONS) }
                                    notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
                                },
                                onCancel = { vm.cancelResearch(m) },
                                historyMinutes = rHist,
                                canPickResearchModel = canPickResearch,
                                onDepth = { vm.setResearchDepth(m, it) },
                                onStopLine = { vm.stopResearchLine(it) },
                                onOpenReport = { vm.papers.open(it) },
                                onRunDeeper = { r, d -> vm.runResearchDeeper(r.question, d, given = ResearchJob.givenAddresses(r), answers = r.answers) },
                                onChooseModel = onModels,
                                onSettings = onModels,
                            )
                        }
                        m.kind == "audio" -> AudioRow(m, m.id in making, m.conversationId.takeIf { !temporary }, vm::sharing) { vm.remakeAudio(m) }
                        m.role == "user" -> CompositionLocalProvider(LocalPrivacy provides privacy) { UserRow(m, vm) { viewImage = it } }
                        m.id == firstExplainAssistant && explainInfo != null && m.kind != "error" -> {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                AnswerMark()
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    ExplainReportCard(
                                        messageKey = "${convId.orEmpty()}:${m.id}",
                                        rawText = m.content,
                                        info = explainInfo,
                                        paper = explainPaper,
                                        region = HealthOrders.region(),
                                        streaming = false,
                                        savedToPaper = m.id in savedExplainIds,
                                        onCall = { dial(ctx, it) },
                                        onOpenReport = openExplainReport,
                                        onCopy = { text -> copyText(ctx, text) },
                                        onSaveToPaper = if (explainInfo.leads) ({
                                            val infoSnap = explainInfo
                                            val textSnap = m.content
                                            val msgId = m.id
                                            scope.launch {
                                                val newId = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                                    FolderDesk.work(ctx).saveExplanationPaper(infoSnap.folderId, infoSnap.paperId, infoSnap.paperName, textSnap)
                                                }
                                                if (newId != null) {
                                                    savedExplainIds = savedExplainIds + msgId
                                                    if (snack.offerUndo(ctx, HealthWords.EXPLAIN_SAVED_PAPER)) {
                                                        savedExplainIds = savedExplainIds - msgId
                                                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                                            FolderDesk.dao(ctx).dropMails(listOf(newId))
                                                        }
                                                    }
                                                }
                                            }
                                        }) else null,
                                    )
                                }
                            }
                        }
                        else -> {
                            val researchBusy = messages.any { msg ->
                                msg.kind == ResearchJob.KIND && ResearchJob.decode(msg.content)?.let { r ->
                                    val eff = ResearchJob.effective(r, System.currentTimeMillis())
                                    eff.active || eff.preparing
                                } == true
                            }
                            AssistantRow(m, snack, last = m.id == lastAssistant && !busy, first = m.id in firsts, vm = vm, app = app, onPage = onPage, speaking = speaking == m.id, canSpeak = caps.tts, canDraw = canImage, skills = skillsOn, onSkills = onSkills, unsearched = m.id in unsearched, onFound = { found = it }, onMail = { pickMails = true }.takeIf { hasMail },
                                another = if (second?.answer?.id == m.id && !busy && !Fault.onlyGoOn(messages, m)) another else emptyList(), onServer = { id -> s.server(id)?.takeIf { it.id != usual.server }?.let { s.label(it) }.orEmpty() }, next = next,
                                goOn = { vm.send(Fault.GO_ON, emptyList(), "Text"); Unit }.takeIf { Fault.canGoOn(messages, m) },
                                search = { chip: String -> if (!vm.send(Chips.SEARCH, emptyList(), "Search", about = chip)) vm.askAbout(chip) }.takeIf { canSearch },
                                retry = !Fault.onlyGoOn(messages, m) && Fault.asked(m)?.let(AnswerTag::server).let { it == null || s.server(it) != null },
                                onSource = { id -> val at = thread.indexOfFirst { it.id == id }; if (at >= 0) scope.launch { list.animateScrollToItem(at) } else vm.notice.tryEmit("That picture is no longer in this chat.") }, onModels = onModels, onConnections = onConnections,
                                suggestionAnswering = busy || waiting.isNotEmpty(),
                                suggestionApprovalWaiting = live?.gate != null || spareAsk != null,
                                suggestionResearchRunning = researchBusy,
                                suggestionComposerNotEmpty = input.isNotEmpty(),
                                suggestionComposerFocused = typing || focused, results = results.filter { it.at == m.id && it.events.isNotEmpty() }, result = { g, steps -> result(g, steps, Modifier) }) { viewImage = it }
                        }
                    }
                    under.filterValues { it == m.id }.keys.forEach { id -> messages.firstOrNull { it.id == id }?.let { Box(Modifier.padding(start = gutter())) { DeletedLine(it.content) } } }
                    if (m.id == convRow?.summaryUpTo) CompactionMarker()
                    }
                }
                items(waiting, key = { "q${it.id}" }) { QueuedRow(it, vm) }
                // A question that ended says so once, quietly. Typing goes on with it.
                convRow?.closedAt?.takeIf { sheet != null && it > 0 && live == null && waiting.isEmpty() }?.let { at -> item("closed") { ClosedLine(at) } }
                spareAsk?.let { a -> item("spare") { SpareCard(a) { yes -> vm.answerSpare(a, yes) } } }
                // Tiles being drawn say so themselves.
                live?.takeUnless { it.onlyWorking && messages.any { m -> m.id in drawing } }?.let { lt ->
                    item("live") {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            AnswerMark()
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                val liveWeather = remember(lt.steps) { weatherOf(lt.steps) }
                                if (liveWeather == null || !WeatherTool.alone(lt.steps)) StepsView(lt.steps, startOpen = true, live = true, chat = convId, temporary = temporary, behind = remember(lt.steps) { CardsAside.behind(lt.steps).map { lt.steps[it] } })
                                running.forEach { g -> key(g.id) { result(g, lt.steps, Modifier) } }
                                // No list comes and goes while the work is on.
                                val liveCards = remember(lt.steps, lt.text.isBlank()) { CardsAside.placed(lt.steps, "").filter { c -> lt.text.isNotBlank() || lt.steps.getOrNull(c.id.toInt())?.card?.lookup != true } }
                                val liveTold = remember(results) { calls(results.filter { it.at == null }) }
                                val liveQuiet = remember(lt.steps) { JobTold.quiet(lt.steps.map { it.name to it.status }, live = true) }
                                lt.steps.filterIndexed { i, it -> i !in liveQuiet && it.decision.isNotBlank() && it.status != "running" && it.status != "waiting" && (it.card?.kind != FactCard.REMINDER || liveCards.none { c -> c.id == "$i" }) && it.id !in liveTold && it.corrected.isEmpty() }.forEach { step -> Receipt(step, onUndo = if (step.undo.isNotBlank()) ({ vm.undoChange(null, step) }) else null) }
                                remember(lt.text, temporary) {
                                    CalendarText.shown(CardText.soFar(lt.text)).let { raw -> if (temporary) vm.tempRestoreResult(raw) else raw to false }
                                }.let { (it, liveRestored) ->
                                    if (it.isNotBlank()) {
                                        if (explainInfo != null && firstExplainAssistant == null) {
                                            ExplainReportCard(
                                                messageKey = "${convId.orEmpty()}:live",
                                                rawText = it,
                                                info = explainInfo,
                                                paper = explainPaper,
                                                region = HealthOrders.region(),
                                                streaming = true,
                                                onCall = { num -> dial(ctx, num) },
                                                onOpenReport = openExplainReport,
                                                onCopy = { text -> copyText(ctx, text) },
                                            )
                                        } else {
                                            Markdown(it, written = true, ended = lt.ended)
                                        }
                                        if (liveRestored) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Lamp(C.green, size = 7.dp)
                                                Text(TempPrivacyUiLogic.RESTORED_REPLY_LINE, style = T.small.copy(fontSize = 12.sp), color = C.text2)
                                            }
                                        }
                                    }
                                }
                                AnswerCards(lt.steps, liveCards, live = true, say = { vm.notice.tryEmit(it) }, onAsk = vm::askAbout)
                                val liveHasAnswer = lt.text.isNotBlank()
                                // A page being read shows in the steps; it joins the source line with the answer.
                                val liveReadUrls = remember(lt.steps, liveHasAnswer) { ReadPageCard.shownUrls(lt.steps, hasAnswer = liveHasAnswer, finished = false) }
                                PageButtons(lt.steps, lt.text, skip = liveReadUrls)
                                lt.docs.forEach { d -> DocumentCard(d.name, DocWords.line(d), busy = d.busy) { vm.papers.open(d) } }
                                WorkingLine(lt.line)
                                if (lt.quiet) QuietLine { vm.tryAgain() }
                                if (lt.note.isNotBlank()) Text(lt.note, style = T.small, color = C.text2, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                                lt.gate?.takeIf { it.work.isEmpty() }?.let { g -> GateCard(g, { decide(true) }, { decide(false) }, { decide(true, always = true) }) }
                            }
                        }
                    }
                }
            } }
        }
        } }
        // A waiting approval needs its words. The way down stands in the row of the switches: floating over the page, it hid words and buttons.
        val down by remember(follow, list) { derivedStateOf { !follow.on && list.canScrollForward } }; val jump = down && !blank && live?.gate == null && !crowded
        val aloudOn = s.speakReplies && caps.tts && roomy && !crowded && mode != "Image"; val again = retry.takeIf { crowded && computer?.asks != true && link == Link.Down && helped.isEmpty() }
        val row = jump || s.autoMode || aloudOn || again != null

        // A passing message stands above all of this: the switches that are on, the text box and Send are never covered.
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { foot = it.height }.boxGround(solid || row).semantics { isTraversalGroup = true; traversalIndex = 1f }) {
        // Auto mode is always seen while it is on, so nobody forgets that nothing asks first.
        if (row) {
            // The page ends above this row, so nothing of it stands under a switch or beside one.
            Rule(color = C.line)
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { LitSwitches(s.autoMode, { app.prefs.update { it.copy(autoMode = false) } }, aloudOn, { app.prefs.update { it.copy(speakReplies = false) } }, again) }
                if (jump) JumpDown(follow, list, Modifier.padding(end = 16.dp, bottom = 4.dp))
            }
        }
        if (!crowded && sheet == null) Box(Modifier.holdsTouch()) { NoticeOffer() }
        if (askMic && !crowded) Box(Modifier.floats(C.surface2)) { Notice(C.surface2, C.amber, { Text(NoticeAsk.MIC, style = T.small, color = C.text) }) {
            TextAction("Not now", C.text2) { askMic = false }
            TextAction("Allow", C.text) {
                askMic = false
                if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) vm.startDictation()
                else micPerm.launch(Manifest.permission.RECORD_AUDIO)
            }
        } }
        // The card says as much, and needs the room. A blank chat shows it above its chips.
        if (!blank) computer?.let { ComputerInChat(it, room) }
        if (!blank && spareAsk == null && !crowded && computer?.asks != true) Box(Modifier.floats(C.amberBg)) { QueueBanner(link, linkNote, queue, convId, awayName, home = atHome, by = helped, network = network, retry = retryState, says = linkNote.takeIf { computer != null }.orEmpty(), onRetry = retry) { vm.open(it) } }
        if (!crowded && s.of(ModelJob.Chat).let { it.login.isNotEmpty() && it.ready }) Box(Modifier.floats(C.surface)) { PlanLine() }
        // Composer
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = if (big) 8.dp else 16.dp, end = if (big) 8.dp else 16.dp, bottom = 12.dp)) {
            if (solid) Rule(color = C.line)
            OptionSlot(!temporary && shareLink != null) { shareLink?.let { link -> Box(Modifier.holdsTouch()) { SharedLinkRow(link, canCheck = caps.tools, onWatchPage = {
                sharedLink = ""; if (input.trim() == link) input = ""
                val parsed = WatchUiRules.parseSingleField(link) ?: return@SharedLinkRow
                val plan = WatchStart.plan(
                    WatchStart.Request(
                        title = parsed.title,
                        goal = parsed.goal,
                        url = parsed.url,
                        query = parsed.query,
                        isEntity = parsed.isEntity,
                        includeExternalNews = false,
                        origin = WatchStart.Origin.SHARE_CHIP,
                        temporaryChat = false,
                    )
                )
                if (plan is WatchStart.Plan.Ready) {
                    scope.launch {
                        val id = WatchDesk.create(ctx, parsed.title, parsed.goal, plan, chatId = null)
                        if (id != null) {
                            ContextEngine.scope.launch(Dispatchers.IO) { runCatching { WatchDesk.checkNow(ctx, id) } }
                            if (snack.offerUndo(ctx, "Watching ${parsed.title}")) {
                                WatchDesk.stop(ctx, id)
                                ActionsStore.bump()
                            }
                        } else {
                            snack.showSnackbar("You already have ${WatchLimits.MAX_ACTIVE_NON_PRICE} active watches.")
                        }
                    }
                }
            }, onWatchPrice = {
                sharedLink = ""; if (input.trim() == link) input = ""
                ShopDesk.beginFrom(ctx, link)
            }, onCheckListing = {
                sharedLink = ""; if (input.trim() == link) input = ""
                vm.send("Check this listing: $link", emptyList(), "Text")
            }) } } }
            Spacer(Modifier.height(4.dp))
            // A finger on its edge types too, and does not reach the thread under it.
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(C.surface).border(2.dp, C.edge, RoundedCornerShape(28.dp)).pointerInput(Unit) { detectTapGestures { typeHere.requestFocus() } }) {
            Column(Modifier.fillMaxWidth().room(14.dp, 6.dp)) {
            // Only a fact counts: the model takes no tools, and twice it failed to write a call in words.
            val lists by Catalog.lists.collectAsStateWithLifecycle()
            val noTools = remember(s, lists, busy) { Router.toolsOff(ctx, s, s.chatModel) }
            OptionSlot(noTools) { Text(NO_TOOLS, style = T.small, color = C.text2, modifier = Modifier.padding(vertical = 4.dp)) }
            val audioLong = mode == "Audio" && input.length > AudioStore.MAX_CHARS
            val needsServer = mode in SendQueue.needsGateway && away(SendQueue.job(mode))
            val pictures = attach.filterIsInstance<Attachment.Image>()
            // What happens to each of several pictures is said also where there is little room.
            val several = mode == "Image" && taken > 0 && photos + (if (change == null) 0 else 1) > 1
            OptionSlot(roomy && mode == "Image" && !several) { ImageStart(vm, messages, photos, taken.takeIf { it >= 0 }?.let { it > 0 }, caps.vision) }
            OptionSlot(several) { PictureRoles(change, pictures, taken, stacked = big, hint = roomy, onTurn = vm::turn) { at ->
                if (at == null) vm.dropChange() else pictures.getOrNull(at)?.let { a -> attach = attach.filter { it !== a } }
            } }
            OptionSlot(needsServer) { NeedsGateway(needs(SendQueue.job(mode))) }
            OptionSlot(attachFault != null) { attachFault?.let { Text(it, style = T.small, color = C.accentText, modifier = Modifier.padding(vertical = 4.dp)) } }
            OptionSlot(audioLong) { Text("Too long for one clip. Split it.", style = T.small, color = C.accentText, modifier = Modifier.padding(vertical = 4.dp)) }
            OptionSlot(about.isNotEmpty() && sheet == null) { FolderStrip(about) { vm.pickAbout("") } }
            OptionSlot(vm.quote.value.isNotEmpty() && vm.quotes(mode)) { QuoteStrip(vm.quote.value) { vm.quote.value = "" } }
            val picked = pickedLine(mode, changes = change != null || photos > 0 && taken > 0)
            OptionSlot(picked != null) { PickedLine(picked.orEmpty()) { mode = "Text" } }
            OptionSlot(reading != null) { reading?.let { ReadingLine(it, vm::stopReading) } }
            OptionSlot(bill != null) { bill?.let { ReadingLine(it, vm.bills::stop) } }
            OptionSlot(formReading != null) { formReading?.let { ReadingLine(it, vm.forms::stop) } }
            // What another app shared may be a paper or a form. One tap opens the right card, without a question in words.
            OptionSlot(shared && mode == "Text" && attach.isNotEmpty() && input.isBlank() && reading == null && bill == null && formReading == null && !busy) {
                FlowRow(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlineButton("Read it as a bill or letter") { focus.clearFocus(); val l = attach; attach = emptyList(); vm.paper.value = false; vm.bills.attached(l) }
                    OutlineButton(FormSay.MENU_ROW) { focus.clearFocus(); val l = attach; attach = emptyList(); vm.paper.value = false; vm.forms.attached(l) }
                }
            }
            OptionSlot(shared && attach.isNotEmpty() && !temporary) { KeepAttached(attach, { attach = attach - it.toSet() }) { vm.notice.tryEmit(it) } }
            val cards = remember(attach) { if (attach.none { it is Attachment.Doc && it.text.mail.isNotEmpty() }) emptyList() else attach.mailCards(vm.window()) }
            OptionSlot(cards.isNotEmpty()) { MailCards(cards.map { it.second }, Modifier.padding(vertical = 4.dp), onOpen = { c -> mailOpen = cards.first { it.second === c }.first }) { c -> cards.firstOrNull { it.second === c }?.let { (d, _) -> attach = attach - attach.together(d).toSet() } } }
            OptionSlot(attach.own().any { !several || it !is Attachment.Image }) { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                BoxWithConstraints {
                    // Never wider than the place for it, so the way to take a file off again is always in view.
                    val card = minOf(maxWidth, 320.dp * LocalDensity.current.fontScale)
                    Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        val own = attach.own().toSet()
                        attach.forEachIndexed { i, a -> if (a !in own || several && a is Attachment.Image) return@forEachIndexed
                            when (a) {
                                is Attachment.Image -> AttachThumb(a.uri)
                                is Attachment.Doc -> {
                                    val removeDoc = { vm.removeTempAttachment(a.id); attach = attach - a }
                                    if (temporary) {
                                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            DocCard(a.name, if (crowded || tight) "" else a.text.status, Modifier.widthIn(max = card), if (a.text.pasted) ({ pasted = a to Paste.text(a.text) }) else null, onRemove = removeDoc)
                                            AttachmentRedactChip(a.name, tempSwitches.shouldRedactAttachment(a.id)) { on -> vm.setTempAttachmentRedact(a.id, on) }
                                        }
                                    } else {
                                        DocCard(a.name, if (crowded || tight) "" else a.text.status, Modifier.widthIn(max = card), if (a.text.pasted) ({ pasted = a to Paste.text(a.text) }) else null, onRemove = removeDoc)
                                    }
                                    return@forEachIndexed
                                }
                            }
                            IconBtn(Ic.Close, "Remove ${a.name}", C.text2) { attach = attach.filterIndexed { j, _ -> j != i } }
                        }
                    }
                }
                if (temporary && attach.any { it is Attachment.Image }) {
                    Text(RedactionEngine.ATTACHMENT_IMAGE_NOTE, style = T.small.copy(fontSize = 12.sp), color = C.text2)
                }
            } }
            OptionSlot(roomy && mode == "Image") { ImageCount(imageCount) { imageCount = it } }
            }
            Row(Modifier.fillMaxWidth().padding(start = if (big) 2.dp else 4.dp, end = if (big) 2.dp else 4.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.Bottom) {
                IconBtn(Ic.Plus, "Add") { showAttach = true }
                Box(Modifier.weight(1f).heightIn(min = 48.dp).padding(vertical = if (big) 4.dp else 10.dp), contentAlignment = Alignment.CenterStart) {
                    // One short label everywhere. The card or the line above says why a message waits.
                    if (input.isEmpty()) FitLabel(when { recording -> if (big) "Listening" else "Listening, tap the mic to finish"; transcribing -> "Transcribing"; else -> "Message" }, T.body, C.text3, Modifier.padding(start = 3.dp))
                    // Text that was shared, dictated or picked is there to be gone on with, so the cursor stands after it.
                    var field by remember { mutableStateOf(TextFieldValue(input, TextRange(input.length))) }
                    BasicTextField(
                        if (field.text == input) field else TextFieldValue(input, TextRange(input.length)),
                        {
                            if (it.text != input) {
                                val pasted = if (input.isEmpty() && mode == "Text") ShopLinks.one(it.text) else ""
                                if (pasted.isNotEmpty()) { sharedLink = pasted; sharedTo = convId.orEmpty() } else sharedLink = ""
                            }
                            field = it
                            vm.typed(it.text)
                        },
                        textStyle = T.body.copy(color = C.text), cursorBrush = SolidColor(C.accent), maxLines = 6,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Default), modifier = Modifier.fillMaxWidth().focusRequester(typeHere).onFocusChanged { if (it.isFocused || (focused && life.currentState == androidx.lifecycle.Lifecycle.State.RESUMED)) typing = it.isFocused; focused = it.isFocused }.sendOnEnter { if (!busy && (input.isNotBlank() || attach.isNotEmpty()) && !cannotSend) submit() }.semantics { contentDescription = "Message" })
                }
                // One button for all it can do: a screen reader that pressed it still stands on it when it turns into the next.
                val idle = input.isBlank() && attach.isEmpty() && !busy
                val dictates = idle && caps.stt
                val can = if (idle) dictates else busy || !cannotSend
                Box(Modifier.size(48.dp).clip(CircleShape).background(if (dictates && !recording) Color.Transparent else if (can) C.accent else C.surface2).focusRing(CircleShape).focusRequester(button).focusProperties { if (listens(ctx)) canFocus = true }.clickable(enabled = can, role = Role.Button) {
                    if (busy) vm.cancel()
                    else if (!dictates) submit()
                    else if (recording) vm.stopDictation()
                    else if (caps.earToLoad) askEar = true
                    else if (away(ModelJob.Stt) && !PhoneEar.ready) blocked(ModelJob.Stt)
                    else startMic()
                }.semantics { contentDescription = when { busy -> "Stop"; dictates -> if (recording) "Stop dictation" else "Dictate"; mode == "Research" -> "Plan research"; else -> "Send" } }, contentAlignment = Alignment.Center) {
                    if (dictates && transcribing) CircularProgressIndicator(Modifier.size(22.dp), color = C.accent, strokeWidth = 2.dp)
                    else Image(androidx.compose.ui.graphics.vector.rememberVectorPainter(if (busy || dictates && recording) Ic.Stop else if (dictates) Ic.Mic else Ic.Send), null, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(if (dictates && !recording) C.text else C.onAccent), modifier = Modifier.size(if (dictates) 24.dp else 22.dp))
                }
                if (idle && onTalk != null && caps.live && !recording && !transcribing && (convId != null || temporary)) IconBtn(Ic.Wave, "Talk in this chat") { focus.clearFocus(); onTalk() }
            }
            }
        }
        }
        }
    }
    PassingMessage(snack, Modifier.align(Alignment.BottomCenter).statusBarsPadding().imePadding().padding(bottom = with(density) { foot.coerceAtLeast(0).toDp() }))
    }
    if (showAttach) AddSheet({ showAttach = false }, attach.own().size < MAX_ATTACH, caps.vision, { pickPhotos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        { camBill = false; camForm = false; formRetakeMsgId = null; formRetakeFieldId = null; formAddMsgId = null; camera() },
        { pickFile.launch(arrayOf("text/*", *docMime.keys.toTypedArray(), "application/msword", "image/*", "application/json", "application/xml", "application/octet-stream")) },
        { scanning = true }.takeIf { !busy && bill == null && formReading == null },
        menu, { vm.pickMode(it); ComposerFocus.wanted.value = true }, onConnections = { onConnections("") }, onMail = { pickMails = true }.takeIf { hasMail && mode == "Text" },
        onTalk = if (bigText() && !busy && input.isBlank() && attach.isEmpty() && onTalk != null && caps.live && (convId != null || temporary)) ({ focus.clearFocus(); onTalk() }) else null,
        onForm = { formSheet = true }.takeIf { !busy && bill == null && formReading == null })
    if (scanning) ScanSheet({ scanning = false }, { camBill = true; camForm = false; formRetakeMsgId = null; formRetakeFieldId = null; formAddMsgId = null; scanPaper(ScanPlan.requestForBill(PaperPages.MAX_PAGES)) }, { pickBill.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, { pickBillFile.launch(arrayOf("application/pdf", "image/*")) })
    if (formSheet) FormCaptureSheet(temporary, { formSheet = false }, { camForm = true; camBill = false; formRetakeMsgId = null; formRetakeFieldId = null; formAddMsgId = null; scanPaper(ScanPlan.requestForPaper(FormNote.MAX_PAGES)) }, { pickForm.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, { pickFormFile.launch(arrayOf("application/pdf", "image/*")) })
    formAddSheetMsgId?.let { targetId ->
        FormCaptureSheet(
            temporary = temporary,
            onClose = { formAddSheetMsgId = null },
            onCamera = {
                camForm = true
                camBill = false
                formRetakeMsgId = null
                formRetakeFieldId = null
                formAddMsgId = targetId
                scanPaper(ScanPlan.requestForPaper(FormNote.MAX_PAGES))
            },
            onPhotos = {
                formAddMsgId = targetId
                pickFormAdd.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            onPdf = {
                formAddMsgId = targetId
                pickFormAddFile.launch(arrayOf("application/pdf", "image/*"))
            },
            title = FormSay.ADD_PAGE,
        )
    }
    if (askEar) EarSheet(s, { askEar = false }, { askEar = false; onPage(ADD_SERVER) }) {
        askEar = false
        startMic()
    }
    mailOpen?.let { d -> BackHandler { mailOpen = null }; SentText(d.name, d.text) { mailOpen = null } }
    if (pickMails) ChatMailPick(vm) { pickMails = false }
    found?.let { r -> FoundMailPage(r, vm) { found = null } }
    pasted?.let { (d, words) -> PasteEditor(words, { pasted = d to it }) { vm.repaste(d, words); pasted = null } }
    asking?.let { (o, why) -> AskAnotherSheet(app, o, why, reads(), { asking = null }) { vm.askAnother(o, it) } }
    viewImage?.let { CompositionLocalProvider(LocalPrivacy provides privacy) { ImageViewer(it, canSave = !temporary, onChange = if (canImage && ImageChange.drew(messages, it.paths.first())) vm::change else null, tempShareDir = vm.sharing()) { viewImage = null } } }
    if (readySheet) ReadySheet(app) { readySheet = false }
    if (showTempPrivacy && activeTempSnap != null) {
        TempPrivacySheet(vm, app, activeTempSnap, onConnections = onConnections) { showTempPrivacy = false }
    }
    pendingTempSend?.let { p ->
        val names = remember(p.attach) { p.attach.filterIsInstance<Attachment.Doc>().associate { it.id to it.name } }
        TempRedactionSheet(
            pending = p,
            attachmentNames = names,
            onCancel = { pendingTempSend = null },
            onConfirm = { reviewed, turnOff ->
                if (turnOff) vm.setTempRedact(false)
                pendingTempSend = null
                finishSend(p.input, p.attach, p.mode, p.count, p.about, reviewed)
            },
        )
    }
    }
}

@Composable internal fun AttachThumb(uri: Uri, modifier: Modifier = Modifier.size(56.dp)) {
    val ctx = LocalContext.current
    var bmp by remember(uri) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(uri) { bmp = withContext(Dispatchers.IO) { runCatching { app.caboose.vision.Photo.decode(ctx, uri, 256) }.getOrNull() } }
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(C.surface2)) { bmp?.let { Image(it.asImageBitmap(), "Attached photo", Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } }
}
