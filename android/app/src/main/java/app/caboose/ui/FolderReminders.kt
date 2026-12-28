package app.caboose.ui

import android.Manifest
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.caboose.data.Prefs
import app.caboose.folders.*
import app.caboose.folders.Folder
import app.caboose.mail.*
import app.caboose.net.told
import app.caboose.remind.Reminders
import app.caboose.work.Notif
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A decision that takes something away, with the words for it and a way back. With no way back nothing was kept, and nothing is said. */
internal typealias Away = (String, suspend (FolderWork) -> (suspend (FolderWork) -> Unit)?) -> Unit

/** The part of the page that a reminder leads to. It is scrolled to once, when the parts above it have their size, also when a mail then puts another booking in its place. */
class PageSpot(val at: String, private val scroll: ScrollState) {
    internal var y by mutableFloatStateOf(-1f); internal var head = 0f
    internal var cardEntries: Set<Long> = emptySet()
    private fun placed() = Modifier.onGloballyPositioned { y = it.positionInRoot().y + scroll.value }
    val top = Modifier.onGloballyPositioned { head = it.positionInRoot().y }
    fun mark(name: String): Modifier {
        val entryId = name.removePrefix("e").toLongOrNull()?.takeIf { name.startsWith("e") }
        if (entryId != null && entryId in cardEntries) return Modifier
        return if (name != at && !(at == FolderSpot.READ && name == FolderSpot.QUIET)) Modifier else placed()
    }
    /** The next card has a mark of its own and answers a notice that names any booking folded into it. */
    fun markCard(ids: Collection<Long>): Modifier {
        cardEntries = ids.toSet()
        val names = ids.map { FolderSpot.entry(it) }
        return if (at in names) placed() else Modifier
    }
    /** How many rows of [l] are shown, so that the one it is about is among them. */
    fun room(l: List<FolderEntry>, first: Int = ROWS_SHOWN) = maxOf(first, l.indexOfFirst { FolderSpot.entry(it.id) == at } + 1)
}

@Composable
fun rememberSpot(id: Long, at: String, scroll: ScrollState, read: Boolean, entries: List<FolderEntry>? = null): PageSpot {
    val target = remember(at, entries) { resolveNoticeAt(at, entries) }
    val spot = remember(id, target) { PageSpot(target, scroll) }; var gone by rememberSaveable(id, at) { mutableStateOf(at.isBlank()) }; val gap = with(LocalDensity.current) { 16.dp.toPx() }
    // Once all of the page is [read] and laid out, so that nothing above the place moves it on.
    val there = read && spot.y >= 0
    if (!gone) LaunchedEffect(there) { if (there) { composed(); scroll.scrollTo((spot.y - spot.head - gap).toInt().coerceAtLeast(0)); gone = true } }
    return spot
}

/** The reminders of the folder as the page has them now. What it shows is said with that, and needs no notice any more. */
@Composable
fun folderReminders(f: Folder?, state: FolderState): FolderRemind? {
    val ctx = LocalContext.current; var seen by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { seen++; onPauseOrDispose { } }
    if (f == null || f.state != Folder.KEPT || f.createdAt < 0) return null
    LaunchedEffect(f.id, state, seen) { if (seen > 0) FolderWatch.seen(ctx, f.id) }
    val cards by produceState<Set<String>?>(null, f.id, state, seen) { value = app.caboose.letters.LetterKeep.told(ctx, f.id) }
    val region = app.caboose.folders.HealthOrders.region(); val trips = if (f.kind == Folder.HEALTH) rememberAway(state) else emptyList()
    if (f.kind != Folder.BILLS) return cards?.let { c -> remember(f.told, f.seenAt, state, seen, c, region, trips) { FolderRemind(state, FolderTold.of(f), f.seenAt, ZonedDateTime.now(), c, region, trips = trips) } }
    // Your bills can hold many hundred of them, so this is not worked out on the thread that draws.
    return produceState<FolderRemind?>(null, f.id, f.told, f.seenAt, state, seen, cards, region) {
        value = cards?.let { c -> withContext(Dispatchers.Default) { FolderRemind(state, FolderTold.of(f), f.seenAt, ZonedDateTime.now(), c, region) } }
    }.value
}

internal fun laterSpoken(ends: java.time.LocalDate?) = "Later, remind me ${if (app.caboose.actions.MorningNotice.toEvening(ends)) "this evening" else "tomorrow"}"
internal fun later(id: Long, n: Nudge, ends: java.time.LocalDate?, away: Away) = away(if (app.caboose.actions.MorningNotice.toEvening(ends)) "Moved to this evening" else "Moved to tomorrow") { w -> val c = FolderCare(w); var was = FolderTold(); c.tell(id) { was = it; it }; c.later(id, listOf(n.about)); { FolderCare(it).tell(id) { t -> t.copy(moved = was.moved) } } }

private fun notNeeded(id: Long, away: Away) = away(FolderRemind.NOT_NEEDED) { w -> FolderCare(w).notNeeded(id)?.let { was -> { FolderCare(it).neededAgain(id, was) } } }

/** What the person can do about their step: say that it is done, or be reminded again tomorrow. */
@Composable
internal fun TurnButtons(id: Long, n: NextStep, r: FolderRemind?, away: Away) {
    if (!n.yours || n.entry?.sure != true) return
    val turn = r?.open(Nudge.Kind.Turn)
    ButtonPair {
        if (turn != null) OutlineButton("Later", spoken = laterSpoken(r.ends(turn))) { later(id, turn, r.ends(turn), away) }
        OutlineButton("Done", spoken = "Done: ${n.words}") { away("Done") { w -> FolderCare(w).done(id)?.let { e -> { it.untell(id, listOf(e)) } } } }
    }
}

/** The silence with the mail that ends it, and the question for the notices of Android. */
@Composable
internal fun ReminderParts(f: Folder, mails: List<FolderMail>, entries: List<FolderEntry>, r: FolderRemind?, spot: PageSpot, away: Away, onRead: () -> Unit) {
    val ctx = LocalContext.current
    r ?: return
    val quiet = r.open(Nudge.Kind.Silence)
    if (quiet != null) {
        val to = remember(mails, entries) { answered(ctx, mails, entries) }
        val ready = FolderTold.of(f).draft?.about == quiet.about
        Panel(spot.mark(FolderSpot.QUIET)) { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(r.ask, style = T.bold.copy(fontSize = T.body.fontSize * 1.1f), color = C.text)
            Text(r.newsLine(f.shown), style = T.body, color = C.text2)
            if (to != null) Text(if (ready) "A mail that asks for news is ready." else "Your server can write a mail that asks for news.", style = T.small, color = C.text2)
            val end = @Composable { OutlineButton(FolderRemind.NOT_NEEDED, spoken = "Not needed, stop asking for this") { notNeeded(f.id, away) } }
            if (to == null) ButtonPair { OutlineButton("Later", spoken = "Later, remind me tomorrow") { later(f.id, quiet, null, away) }; end() }
            else {
                ButtonPair { end(); PrimaryButton(FolderRemind.mailButton(ready)) { onRead() } }
                TextAction("Later", C.text, "Later, remind me tomorrow") { later(f.id, quiet, null, away) }
            }
        } }
    }
}

private fun answered(ctx: Context, mails: List<FolderMail>, entries: List<FolderEntry>) = FolderFollow.answered(mails, entries)?.takeIf { MailHub.accounts(ctx).get(it.account)?.ready() == true }

/** The mail that asks for news, over the page. It is opened there and not in the part, which a health folder does not draw while its lock is shut. */
@Composable
internal fun FollowPart(f: Folder, mails: List<FolderMail>, entries: List<FolderEntry>, r: FolderRemind?, onClose: () -> Unit, onDone: (String) -> Unit) {
    val ctx = LocalContext.current; val quiet = r?.open(Nudge.Kind.Silence) ?: return
    val to = remember(mails, entries) { answered(ctx, mails, entries) } ?: return
    // A sheet that was opened for one silence does not go on with the next.
    val first = rememberSaveable { quiet.about }
    if (first != quiet.about) LaunchedEffect(Unit) { onClose() } else FollowSheet(f, to, quiet, r.ask, onClose, onDone)
}

/** What the page says of the notices of a folder. One call, because FolderPage is as long as a method can be. */
@Composable
internal fun NoticeParts(f: Folder, r: FolderRemind?) { AskForNotices(r); ReminderSwitch(f, r) }

/** Asked when there is the first thing to remind of, and once. It sits below the folder's content, so the content comes first. */
@Composable
fun AskForNotices(r: FolderRemind?) { if (r != null && (r.next != null || r.due.isNotEmpty() || r.coming.isNotEmpty())) AskForNotices("May Caboose show you a notice when something in this folder is due?") }

@Composable
internal fun AskForNotices(words: String) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); // Counts as asked until read on IO, so that the question does not flash up and the main thread reads no disk.
    var asked by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { asked = withContext(Dispatchers.IO) { FolderWatch.asked(ctx) } }
    fun over() {
        FolderWatch.nowAsked(ctx)
        // Android asks once: a folder or a run later only says that notices are hidden.
        Prefs.get(ctx).update { it.copy(askedPerms = it.askedPerms + Manifest.permission.POST_NOTIFICATIONS) }
        asked = true
        scope.launch { FolderWatch.refresh(ctx) }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { over() }
    if (asked || Notif.canPost(ctx)) return
    Panel { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(words, style = T.body, color = C.text)
        ButtonPair { OutlineButton("No thanks") { over() }; PrimaryButton("Allow notices") { ask.launch(Manifest.permission.POST_NOTIFICATIONS) } }
    } }
}

private val on = DateTimeFormatter.ofPattern("EEEE d MMMM 'at' HH:mm", Locale.ENGLISH)

/** The one switch of a folder. [says]: what it says by itself, where that is one thing. */
@Composable
fun ReminderSwitch(f: Folder, r: FolderRemind?, says: String = "") {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val off = remember(f.told) { FolderTold.of(f).off }
    var shows by remember { mutableStateOf(Reminders.canShow(ctx)) }
    LifecycleResumeEffect(f.told) { shows = Reminders.canShow(ctx); onPauseOrDispose { } }
    Panel { Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val next = r?.next?.takeIf { shows }?.let { "The next one can come on ${it.format(on)}. " }.orEmpty()
        // A booking and an appointment have the two notices of Ahead, which do not count as the one of the day.
        val two = if (r?.coming.isNullOrEmpty()) "" else "What is booked has two of its own: the evening before, and when it is time to go. "
        SwitchRow("Reminders", !off, if (off) "Caboose says nothing about this folder by itself." else if (says.isNotEmpty()) says else next + two + (if (r?.booked == true) "At most one a day for the rest, and one more when a booking changes on its last day." else if (two.isNotEmpty()) "At most one a day for the rest." else "At most one a day, and none at night.") + (if (two.isNotEmpty() || r?.booked == true) " None rings at night, except when it is time to go to something that you were not told of." else ""), strong = true) { v -> scope.launch { FolderCare(FolderDesk.work(ctx)).tell(f.id) { it.copy(off = !v) } } }
        if (!off && !shows) Text("Notices are off. Reminders only show here.", style = T.small, color = C.text2)
    } }
}

private const val SEND = "email_send"
private const val DRAFT = "email_draft"

private fun allowed(ctx: Context, tool: String) = Prefs.get(ctx).value.let { it.toolOn[tool] != false && it.toolPerm[tool] != "off" }

/**
 * The follow-up as the server wrote it, to change and to send. It goes the way of every mail: the same tools, and the same question with the
 * whole mail in it before anything leaves the phone.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FollowSheet(f: Folder, answers: FolderMail, about: Nudge, title: String, onClose: () -> Unit, onDone: (String) -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val core = remember { MailHub.accounts(ctx).get(answers.account) }
    val canSend = core?.store?.value?.send == true && allowed(ctx, SEND); val canSave = core?.store?.value?.read == true && allowed(ctx, DRAFT)
    var tries by remember { mutableIntStateOf(0) }; var draft by remember { mutableStateOf<FolderDraft?>(null) }; var line by remember { mutableStateOf("") }
    val sent = rememberSaveable(f.id, about.about, saver = MailSent.Saver) { MailSent() }; var fault by sent::fault
    var to by rememberSaveable { mutableStateOf("") }; var subject by rememberSaveable { mutableStateOf("") }; var body by rememberSaveable { mutableStateOf("") }
    /** The tool and its call, while the question is open. */
    var asks by remember { mutableStateOf<Pair<String, JsonObject>?>(null) }
    fun care() = FolderCare(FolderDesk.work(ctx))
    fun why(e: Exception) = if (e is MailException || e is MailToolException) e.message.orEmpty() else e.told("That did not work.")
    LaunchedEffect(tries) {
        // The words that may have gone out stay as they were.
        if (sent.over) return@LaunchedEffect
        line = "Your server is writing the mail"; fault = ""
        try { app.caboose.agent.Catalog.load(Prefs.get(ctx).value); draft = care().draft(f.id)?.also { d -> if (body.isEmpty()) { to = MailBuilder.shown(d.to); subject = d.subject; body = d.body } }; if (draft == null) onClose() } catch (e: CancellationException) { throw e } catch (e: Exception) { fault = why(e) }
        line = ""
    }
    fun now() = draft!!.copy(to = to.trim(), subject = subject.trim(), body = body.trim())
    fun doing(what: String, run: suspend () -> Unit) { line = what; fault = ""; scope.launch { try { withContext(Dispatchers.IO) { run() } } catch (e: CancellationException) { throw e } catch (e: Exception) { sent.failed(e, why(e)) }; line = "" } }
    fun go(tool: String, call: JsonObject) { asks = null; doing(if (tool == SEND) "Sending" else "Saving") {
        if (tool == SEND) {
            val id = Json.parseToJsonElement(sent.send(ctx, call)).jsonObject["message_id"]!!.jsonPrimitive.content; val d = now()
            FolderDesk.word(ctx, f.id) { FolderCare(it).sent(f.id, d, id) }
        } else { MailHub.ops(ctx).draft(call); care().tell(f.id) { it.move(about.about, java.time.LocalDate.now().plusDays(7)) } }
        withContext(Dispatchers.Main) { onDone(if (tool == SEND) "Sent" else "Saved in your drafts") }
    } }
    fun ask(tool: String) = doing("Looking up the mail that it answers") {
        MailBuilder.recipients(to)
        val call = care().call(f.id, now()).let { if (tool == DRAFT) JsonObject(it + ("mode" to JsonPrimitive("drafts"))) else it }
        val pinned = MailHub.pin(ctx, tool, call)
        // The sheet itself is the ask for the mail the person read. Other uses of the mail tool keep their own gate.
        if (tool == SEND) withContext(Dispatchers.Main) { go(SEND, pinned) }
        else {
            val prefsNow = Prefs.get(ctx).value
            val automatic = !MailHub.mustAsk(ctx, DRAFT, pinned) && (prefsNow.toolPerm[DRAFT] == "auto" || prefsNow.autoMode)
            if (automatic) withContext(Dispatchers.Main) { go(DRAFT, pinned) }
            else withContext(Dispatchers.Main) { asks = DRAFT to pinned }
        }
    }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
            val q = asks
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Display(title, 28)
                if (line.isNotEmpty()) TaskLine(line)
                if (fault.isNotEmpty()) Text(fault, style = T.body, color = C.text, modifier = Told)
                if (q != null) Panel(border = C.amber) { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    MailHub.summary(ctx, if (q.first == SEND) "email.send" else "email.draft", q.second).lines().forEachIndexed { i, l -> Text(l, style = if (i == 0) T.bold else T.body, color = C.text, modifier = if (i == 0) Told else Modifier) }
                    if (q.first == DRAFT) Text("\n" + body.trim(), style = T.body, color = C.text)
                } }
                else if (draft != null || sent.over) {
                    Stencil("From"); Text(core?.address.orEmpty().ifBlank { "Your mail account" }, style = T.body, color = C.text)
                    Stencil("To"); Field(to, "Address", singleLine = false, label = "To") { to = it.replace("\n", "") }
                    Stencil("Subject"); Field(subject, "Subject", singleLine = false) { subject = it.replace("\n", " ") }
                    Stencil("Mail"); Field(body, "Mail", singleLine = false) { body = it }
                    Text("Your server wrote this from what the folder holds. It answers the mail of ${FolderWords.day(answers.at)}." + if (canSend) "" else if (canSave) " Sending is switched off for this mailbox, so Caboose saves it as a draft and you send it from your mail app." else "", style = T.small, color = C.text2)
                }
                Spacer(Modifier.height(2.dp))
            }
            if (q != null) ApprovalButtons(Modifier.padding(top = 12.dp), null, if (q.first == SEND) "Send it" else "Save it", onNo = { asks = null }, onAlways = {}) { go(q.first, q.second) }
            else if (sent.over) Spacer(Modifier.height(16.dp))
            else if (draft == null) { if (fault.isNotEmpty()) PrimaryButton("Try again", Modifier.padding(horizontal = 16.dp, vertical = 12.dp).fillMaxWidth()) { tries++ } else Spacer(Modifier.height(16.dp)) }
            else Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val whole = line.isEmpty() && to.isNotBlank() && body.isNotBlank()
                if (canSend) {
                    PrimaryButton("Send it", Modifier.fillMaxWidth(), enabled = whole) { ask(SEND) }
                    TextAction("Always for this tool", C.text) {
                        Prefs.get(ctx).update { it.copy(toolPerm = it.toolPerm + (SEND to "auto")) }
                        ask(SEND)
                    }
                    if (canSave) OutlineButton("Save as draft", Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = whole) { ask(DRAFT) }
                } else if (canSave) PrimaryButton("Save as draft", Modifier.fillMaxWidth(), enabled = whole) { ask(DRAFT) }
            }
        }
    }
}
