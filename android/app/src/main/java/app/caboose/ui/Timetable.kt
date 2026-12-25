package app.caboose.ui

import app.caboose.share.ShareFiles
import app.caboose.folders.FolderPapers
import app.caboose.folders.HealthWords

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.Image
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.pm.PackageManager
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.actions.ActionBoard
import app.caboose.messages.MessagesActivity
import app.caboose.actions.ActionKind
import app.caboose.actions.ActionRow
import app.caboose.shop.GiftDesk
import app.caboose.shop.GiftStop
import app.caboose.shop.GiftTarget
import app.caboose.shop.ShopDesk
import app.caboose.shop.ShopWatch
import app.caboose.shop.ShopOrderActions
import app.caboose.actions.ActionTarget
import app.caboose.actions.ActionsStore
import app.caboose.agent.Gates
import app.caboose.agent.RunDraft
import app.caboose.data.PersonLanguage
import app.caboose.agent.shorten
import app.caboose.agent.ToolNames
import app.caboose.calendar.CalendarAccess
import app.caboose.calendar.CalendarRead
import app.caboose.calendar.CalendarText
import app.caboose.data.*
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderSpot
import app.caboose.shop.OrderMailDraft
import app.caboose.net.*
import app.caboose.remind.Reminders
import app.caboose.work.Scheduler
import app.caboose.surfaces.Plan
import app.caboose.surfaces.Repeat
import app.caboose.surfaces.RunTools
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.*

private val BoardBg = Color(0xFF0C0C0A)
private val BoardLine = Color(0xFF272723)

private val DayFmt = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
private val StampFmt = DateTimeFormatter.ofPattern("EEE d MMM HH:mm", Locale.ENGLISH)

private fun timeLabel(a: Automation) = when {
    a.kind == Repeat.ONCE -> DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH).format(Instant.ofEpochMilli(a.onceAt).atZone(ZoneId.systemDefault())) + "\n%02d:%02d".format(a.hour, a.minute)
    Repeat.dayOf(a.kind) != null -> Repeat.dayShort(a.kind) + "\n%02d:%02d".format(a.hour, a.minute)
    else -> "%02d:%02d".format(a.hour, a.minute)
}
private fun kindLabel(a: Automation) = Repeat.label(a.kind)

@Composable
private fun RunStatus(status: String, lamp: Color, modifier: Modifier = Modifier) =
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Lamp(lamp); Text(status, style = T.mono.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = if (status == "NEXT") DarkC.amber else DarkC.text, softWrap = false)
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimetableScreen(
    app: AppVm,
    win: Win,
    onSettings: () -> Unit,
    onOpenChat: (String) -> Unit,
    onOpenAt: (String, Long) -> Unit = { id, _ -> onOpenChat(id) },
    onOpenFolder: (Long, String) -> Unit = { _, _ -> },
    onOpenMail: (String) -> Unit = {},
    onGoOnRun: (Long, String?) -> Unit = { _, chat -> if (chat != null) onOpenChat(chat) },
    /** Opens a chat to write in it at once. */
    onReply: (String) -> Unit = onOpenChat,
) {
    val ctx = LocalContext.current
    val dao = remember { AppDb.get(ctx).dao() }
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val list by dao.automations().collectAsStateWithLifecycle(emptyList())
    val reminders by remember { AppDb.get(ctx).reminders().all() }.collectAsStateWithLifecycle(emptyList())
    val board by remember { ActionsStore.flow(ctx) }.collectAsStateWithLifecycle(ActionBoard(emptyList(), 0, 0))
    val openGates by Gates.openFlow.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    val struck = remember { mutableStateMapOf<String, StruckAction>() }
    val undoJobs = remember { mutableMapOf<String, kotlinx.coroutines.Job>() }
    val auto by app.settings.collectAsStateWithLifecycle()
    var sheet by rememberSaveable { mutableStateOf(false) }
    // Ids and not rows, so a rotation keeps the choice and a paused run shows as paused.
    var detailId by rememberSaveable { mutableStateOf<Long?>(null) }
    var editingId by rememberSaveable { mutableStateOf<Long?>(null) }
    var exact by remember { mutableStateOf(Scheduler.canExact(ctx)) }
    var replying by remember { mutableStateOf<Triple<Long, Long, Boolean>?>(null) }
    var mailBanner by remember { mutableStateOf<String?>(null) }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                val now = Scheduler.canExact(ctx)
                if (now != exact) { exact = now; scope.launch { Scheduler.reschedule(ctx) } }
            }
        }
        owner.lifecycle.addObserver(o); onDispose { owner.lifecycle.removeObserver(o) }
    }
    // A run has nobody to ask, so the calendar question comes while the user is here.
    fun ensureCalendar(tools: Set<String>?) { if (tools != null && CalendarRead.NAME in tools && !CalendarRead.exists(ctx)) CalendarAccess.show(ctx) }
    val now = ZonedDateTime.now()
    val nexts = list.map { Scheduler.nextRun(it, now) }
    val nextIdx = Plan.nextIndex(nexts)
    // The status column goes under the name when the text is big.
    val stacked = win.bigFont || win.split
    val picked = list.firstOrNull { it.id == detailId }
    // Beside the board something is always shown: the run that fires next until one is picked.
    val shown = picked ?: list.getOrNull(nextIdx) ?: list.firstOrNull()
    val runsOf = if (win.split) shown?.id else picked?.id
    val runs by remember(runsOf) { runsOf?.let { AppDb.get(ctx).runs().of(it) } ?: kotlinx.coroutines.flow.flowOf(emptyList()) }.collectAsStateWithLifecycle(emptyList())
    fun pause(a: Automation) = scope.launch { val n = a.copy(enabled = !a.enabled); dao.update(n); Scheduler.schedule(ctx, n) }
    fun delete(a: Automation) { scope.launch { dao.deleteAutomation(a.id); RunTools.get(ctx).set(a.id, "", null); Scheduler.cancel(ctx, a.id) }; detailId = null }
    // A phone has no width for a column of large times, so they stand over the names.
    val over = win.bigFont && !win.split
    val timeW = if (over) 0.dp else 62.dp * win.fontScale.coerceAtLeast(1f)

    fun markDone(row: ActionRow) {
        scope.launch {
            val undo = ActionsStore.done(ctx, row) ?: return@launch
            struck[row.id] = StruckAction(row, undo)
            view.announceForAccessibility("${row.title}, done. Undo is in the bar")
            undoJobs[row.id]?.cancel()
            undoJobs[row.id] = scope.launch {
                val took = try { snack.offerUndo(ctx, "${row.title} marked done.") } finally { struck.remove(row.id) }
                if (took) undo()
            }
        }
    }

    fun undoRow(row: ActionRow) {
        val s = struck.remove(row.id) ?: return
        undoJobs.remove(row.id)?.cancel()
        snack.currentSnackbarData?.dismiss()
        scope.launch { s.undo() }
    }

    fun keepStill(row: ActionRow) {
        val t = row.input.target as? ActionTarget.WatchStill ?: return
        scope.launch {
            val dao = ShopDesk.dao(ctx)
            val before = dao.allWatchesOnce().filter { it.id == t.groupId || it.groupId == t.groupId }.map { it.id to it.stillAt }
            val now = System.currentTimeMillis()
            dao.setStillGroup(t.groupId, now)
            ActionsStore.bump()
            view.announceForAccessibility("Keeping the watch")
            if (snack.offerUndo(ctx, "Still watching")) dao.allWatchesOnce().forEach { w -> before.firstOrNull { it.first == w.id }?.let { dao.setStillAt(w.id, it.second) } }
        }
    }

    fun stopStill(row: ActionRow) {
        val t = row.input.target as? ActionTarget.WatchStill ?: return
        scope.launch {
            val dao = ShopDesk.dao(ctx)
            val before = dao.allWatchesOnce().filter { it.id == t.groupId || it.groupId == t.groupId }.map { it.id to it.state }
            dao.setGroupState(t.groupId, ShopWatch.STOPPED)
            dao.goneAll(t.groupId)
            ActionsStore.bump()
            view.announceForAccessibility("Stopped watching")
            if (snack.offerUndo(ctx, "Watch stopped")) dao.allWatchesOnce().forEach { w -> before.firstOrNull { it.first == w.id }?.let { dao.setWatchState(w.id, it.second) } }
        }
    }

    fun markGift(row: ActionRow, said: String) {
        scope.launch {
            val undo = ActionsStore.skipGift(ctx, row) ?: return@launch
            view.announceForAccessibility("$said. Undo is in the bar")
            if (snack.offerUndo(ctx, said)) undo()
        }
    }

    fun stopGift(row: ActionRow) {
        val t = row.input.target as? ActionTarget.Gift ?: return
        val said = GiftStop.of(t.occasion, t.title).said
        scope.launch {
            val undo = ActionsStore.stopGift(ctx, row) ?: return@launch
            view.announceForAccessibility("$said. Undo is in the bar")
            if (snack.offerUndo(ctx, said)) undo()
        }
    }

    fun openGift(row: ActionRow) {
        val t = row.input.target as? ActionTarget.Gift ?: return
        GiftDesk.startIdea.value = GiftTarget(t.occasion, t.title, t.day, t.eventKey, t.person)
    }

    fun markHaveIt(row: ActionRow) {
        if (row.kind == ActionKind.GIFT) { markGift(row, "No gift this year"); return }
        if (row.kind == ActionKind.SUBSCRIPTION_CANCEL) {
            scope.launch {
                val undo = ActionsStore.keepCancel(ctx, row) ?: return@launch
                view.announceForAccessibility("Kept it")
                if (snack.offerUndo(ctx, "Kept it")) { undo(); ActionsStore.bump() }
            }
            return
        }
        scope.launch {
            val undo = ActionsStore.markOrderReceived(ctx, row) ?: return@launch
            view.announceForAccessibility("${row.title}, marked received. Undo is in the bar")
            if (snack.offerUndo(ctx, "Marked received")) undo()
        }
    }

    fun markLater(row: ActionRow) {
        scope.launch {
            val undo = ActionsStore.later(ctx, row) ?: return@launch
            view.announceForAccessibility("${row.title}, moved to tomorrow")
            if (snack.offerUndo(ctx, "${row.title} moved to tomorrow.")) undo()
        }
    }

    fun openUrl(url: String) {
        val opened = runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }.isSuccess
        if (!opened) scope.launch { snack.showSnackbar("Could not open that page.") }
    }
    fun returnIt(row: ActionRow) {
        val t = row.input.target as? ActionTarget.ReturnDay ?: return
        if (t.returnUrl.isNotBlank()) openUrl(t.returnUrl) else ShopDesk.returnOrder.value = t.orderId
    }
    fun writeOrderMail(row: ActionRow) {
        val target = row.input.target
        val orderId = when (target) {
            is ActionTarget.OrderLate -> target.orderId
            is ActionTarget.OrderMissing -> target.orderId
            else -> return
        }
        scope.launch {
            val fdao = FolderDesk.dao(ctx); val shopDao = ShopDesk.dao(ctx)
            val folder = fdao.one(orderId) ?: return@launch
            val page = shopDao.page(orderId) ?: return@launch
            val isoDate: (Long) -> String = { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate().toString() }
            val kind = if (target is ActionTarget.OrderLate) OrderMailDraft.LATE else OrderMailDraft.MISSING
            val mails = fdao.mailsOnce(orderId)
            val draft = ShopOrderActions.draft(folder.name, page, folder.createdAt, mails, FolderPapers.counted(mails, fdao.entriesOnce(orderId)), kind, isoDate)
            val opened = ShopOrderActions.openDraft(ctx, draft)
            if (opened) {
                if (draft.note.isNotBlank()) mailBanner = draft.note
                val undo = ShopDesk.markAsked(ctx, orderId)
                if (undo != null) {
                    ActionsStore.bump()
                    view.announceForAccessibility("Marked as asked")
                    if (snack.offerUndo(ctx, "Marked as asked")) { undo(); ActionsStore.bump() }
                } else snack.showSnackbar("Opened in your mail app")
            } else {
                ShopOrderActions.copyDraft(ctx, draft)
                snack.showSnackbar("${ShareFiles.NO_APP} The mail is copied.")
            }
        }
    }
    fun openAsks(row: ActionRow) {
        val t = row.input.target as? ActionTarget.CarrierAsks ?: return
        if (t.trackingUrl.isNotBlank()) openUrl(t.trackingUrl) else onOpenFolder(t.orderId, "")
    }
    fun openSource(row: ActionRow) {
        when (val t = row.input.target) {
            is ActionTarget.ChatGate -> if (t.chatId != null) onOpenChat(t.chatId)
            is ActionTarget.RunStop -> if (t.asks) scope.launch { (ActionsStore.runToAnswer(AppDb.get(ctx), t.automationId) ?: t.chatId)?.let(onReply) } else {
                scope.launch { ActionsStore.clearRunOpen(AppDb.get(ctx), t.automationId) }
                onGoOnRun(t.automationId, t.chatId)
            }
            is ActionTarget.FolderStep -> onOpenFolder(t.folderId, FolderSpot.NEXT)
            is ActionTarget.FolderReply -> onOpenFolder(t.folderId, FolderSpot.entry(t.entryId))
            is ActionTarget.Medicine -> onOpenFolder(t.folderId, FolderSpot.NEXT)
            is ActionTarget.FolderDecide -> onOpenFolder(t.folderId, FolderSpot.entry(t.entryId))
            is ActionTarget.FolderSilence -> onOpenFolder(t.folderId, FolderSpot.READ)
            is ActionTarget.LetterStep -> {
                scope.launch {
                    val m = AppDb.get(ctx).dao().message(t.messageId)
                    val chat = m?.conversationId
                    if (chat != null && AppDb.get(ctx).dao().conversation(chat) != null) onOpenAt(chat, t.messageId)
                    else if (t.folderId > 0L) onOpenFolder(t.folderId, "")
                }
            }
            is ActionTarget.BillPay -> {
                scope.launch {
                    val m = AppDb.get(ctx).dao().message(t.messageId)
                    if (m != null) onOpenAt(m.conversationId, t.messageId)
                }
            }
            is ActionTarget.Plain -> {}
            is ActionTarget.Mail -> onOpenMail(t.accountId)
            is ActionTarget.ReplyDraft -> if (t.chatId != null) onOpenChat(t.chatId) else ctx.startActivity(Intent(ctx, MessagesActivity::class.java))
            is ActionTarget.ParcelToday -> if (t.trackingUrl.isNotBlank()) openUrl(t.trackingUrl) else onOpenFolder(t.orderId, "")
            is ActionTarget.ReturnDay -> onOpenFolder(t.orderId, "")
            is ActionTarget.Deal -> ShopDesk.dealOpen.value = t.dealId
            is ActionTarget.OrderLate -> onOpenFolder(t.orderId, "")
            is ActionTarget.OrderMissing -> onOpenFolder(t.orderId, "")
            is ActionTarget.CarrierAsks -> if (t.trackingUrl.isNotBlank()) openUrl(t.trackingUrl) else onOpenFolder(t.orderId, "")
            is ActionTarget.WatchStill -> ShopDesk.watchOpen.value = t.watchId
            is ActionTarget.SubscriptionCancel -> onOpenFolder(t.folderId, "cancel:${t.entryId}")
            is ActionTarget.Gift -> openGift(row)
            ActionTarget.None -> {}
        }
    }

    val futureReminders = reminders.filter { Instant.ofEpochMilli(it.at).atZone(ZoneId.systemDefault()).toLocalDate() > LocalDate.now() }

    Box(Modifier.fillMaxSize()) {
    ListDetail(win, win.split && shown != null, "Timetable", "Run", detail = { shown?.let { a -> key(a.id) { RunPane(a, runs, onOpenChat, { Scheduler.runNow(ctx, a) }, { editingId = a.id }, { pause(a) }, { delete(a) }) } } }) {
    Column(Modifier.fillMaxSize().background(C.bg)) {
        ScreenBar("Timetable") { IconBtn(Ic.Plus, "New run") { sheet = true } }
        mailBanner?.let { note -> TurnBanner(note) { mailBanner = null } }
        if (replying?.third == true) ReplyWaits()
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            YourTurnSection(
                board = board,
                gates = openGates,
                struck = struck,
                win = win,
                onPrimary = { row ->
                    when (row.kind) {
                        ActionKind.FOLDER_REPLY -> (row.input.target as? ActionTarget.FolderReply)?.let { t -> scope.launch { val health = FolderDesk.dao(ctx).one(t.folderId)?.kind == Folder.HEALTH; AppLockUi.unlocked(ctx, health) { replying = Triple(t.folderId, t.entryId, health) } } }
                        ActionKind.ORDER_MISSING -> writeOrderMail(row)
                        ActionKind.CARRIER_ASKS -> openAsks(row)
                        ActionKind.PARCEL_TODAY -> markHaveIt(row)
                        ActionKind.WATCH_STILL -> keepStill(row)
                        ActionKind.FOLDER_STEP, ActionKind.LETTER_STEP, ActionKind.REMINDER, ActionKind.RETURN_DAY -> markDone(row)
                        ActionKind.GIFT -> openGift(row)
                        ActionKind.ORDER_LATE -> writeOrderMail(row)
                        ActionKind.BILL, ActionKind.FOLDER_DECIDE, ActionKind.MAIL_REMINDER, ActionKind.FOLDER_SILENCE, ActionKind.RUN, ActionKind.DEAL, ActionKind.SUBSCRIPTION_CANCEL -> openSource(row)
                        ActionKind.APPROVAL -> {}
                        ActionKind.REPLY_DRAFT -> openSource(row)
                    }
                },
                onHaveIt = ::markHaveIt,
                onUndo = ::undoRow,
                onMenu = { row, choice ->
                    when (choice) {
                        "Done" -> markDone(row)
                        "Later" -> markLater(row)
                        "Open the run" -> detailId = (row.input.target as? ActionTarget.RunStop)?.automationId
                        "Dismiss" -> { ActionsStore.dismissDraft(ctx, row); openSource(row) }
                        "Return it" -> returnIt(row)
                        "Track" -> openAsks(row)
                        "Stop watching" -> stopStill(row)
                        "No gift this year" -> markGift(row, "No gift this year")
                        else -> if (row.kind == ActionKind.GIFT) stopGift(row) else openSource(row)
                    }
                },
                onOpen = ::openSource,
                onGate = { gateId, allow, always, picksOpen, chatId ->
                    if (picksOpen && chatId != null) onOpenChat(chatId)
                    else if (!Gates.resolve(gateId, allow, always, app.prefs)) {
                        scope.launch { snack.showSnackbar("Already answered") }
                    }
                },
            )
            Section("Runs")
            if (list.isEmpty() && futureReminders.isEmpty()) {
                Empty("Nothing scheduled", "Describe a run in plain words, like “every weekday at 07:30 brief me on my day”. Caboose drafts it and shows it here first. For a plain reminder, ask in a chat.")
            } else if (list.isNotEmpty()) {
                Column(Modifier.fillMaxWidth().clip(CardShape).background(BoardBg).border(2.dp, if (C.dark) DarkC.line else Color(0xFF141412), CardShape).padding(2.dp)) {
                // A row below says these three by itself.
                Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp).clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!over) Text("TIME", style = T.mono.copy(fontSize = 12.sp, letterSpacing = 1.4.sp), color = DarkC.text3, modifier = Modifier.width(timeW))
                    Text("RUN", style = T.mono.copy(fontSize = 12.sp, letterSpacing = 1.4.sp), color = DarkC.text3, modifier = Modifier.weight(1f))
                    if (!stacked) Text("STATUS", style = T.mono.copy(fontSize = 12.sp, letterSpacing = 1.4.sp), color = DarkC.text3, modifier = Modifier.width(80.dp))
                }
                Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(2.dp).background(DarkC.line))
                list.forEachIndexed { i, a ->
                    val status = Plan.status(a.enabled, a.lastStatus == "fault", a.kind == Repeat.ONCE && a.lastRun > 0, i == nextIdx)
                    val lamp = when (status) { "FAILED" -> DarkC.accent; "NEXT" -> DarkC.amber; "ON" -> DarkC.green; else -> DarkC.text3 }
                    val meta = kindLabel(a) + when {
                        nexts[i] != null -> " · next ${DayFmt.format(nexts[i])}"
                        a.lastRun > 0 -> " · ran ${java.text.SimpleDateFormat("d MMM HH:mm", Locale.ENGLISH).format(Date(a.lastRun))}"
                        else -> ""
                    }
                    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).then(if (win.split && a.id == shown?.id) Modifier.background(BoardLine).semantics { selected = true } else Modifier).clickable { detailId = a.id }.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (!over) Text(timeLabel(a), style = T.mono.copy(fontSize = if (a.kind == Repeat.ONCE || Repeat.dayOf(a.kind) != null) 14.sp else 19.sp, fontWeight = FontWeight.SemiBold), color = DarkC.amber, softWrap = false, modifier = Modifier.width(timeW))
                        Column(Modifier.weight(1f)) {
                            if (over) Text(timeLabel(a).replace("\n", " "), style = T.mono.copy(fontSize = 19.sp, fontWeight = FontWeight.SemiBold, lineHeight = 24.sp), color = DarkC.amber)
                            Text(a.name, style = T.bold, color = DarkC.text, maxLines = upTo(1), overflow = TextOverflow.Ellipsis)
                            Text(meta, style = T.mono.copy(fontSize = 12.sp), color = DarkC.text3)
                            if (stacked) RunStatus(status, lamp)
                        }
                        if (!stacked) RunStatus(status, lamp, Modifier.width(80.dp))
                    }
                    if (status == "FAILED") {
                        if (a.lastResult.isNotBlank()) Text(CalendarText.shown(a.lastResult).lineSequence().first().take(100), style = T.mono.copy(fontSize = 12.sp), color = DarkC.text3, maxLines = upTo(1), overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 14.dp).padding(start = timeW + 10.dp))
                        Row(Modifier.padding(start = timeW + 14.dp, bottom = 6.dp)) {
                            TextAction("Retry", DarkC.amber, "Retry ${a.name}") { Scheduler.runNow(ctx, a) }
                            TextAction("Edit", DarkC.text, "Edit ${a.name}") { editingId = a.id }
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(BoardLine))
                }
            }
            }
            ReminderList(futureReminders, anyReminders = reminders.isNotEmpty())
            PrimaryButton("Describe a new run", Modifier.fillMaxWidth()) { sheet = true }
            if (list.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                    Lamp(if (exact) C.green else C.amber)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(if (exact) "Runs and reminders are on time. With battery saver on they can be a few minutes late."
                        else "Runs and reminders can be a few minutes late. For the exact minute, Android wants you to allow Alarms and reminders.", style = T.small.copy(fontSize = 13.sp), color = C.text2)
                        if (!exact && android.os.Build.VERSION.SDK_INT >= 31) TextAction("Allow exact times", C.amberText) {
                            runCatching { ctx.startActivity(Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${ctx.packageName}"))) }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                    Lamp(C.text3)
                    Text("Runs wait for a connection. " + if (auto.autoMode) "Auto mode is on, so a run acts without asking." else "A phone action in a scheduled run asks first in a notification, unless you always allow it. Without an answer it is not done.", style = T.small.copy(fontSize = 13.sp), color = C.text2)
                }
            }
        }
        // Keep the Undo bar outside the scrolling list so it never covers a row's Done button.
        if (snack.currentSnackbarData != null) {
            PassingMessage(snack, Modifier.fillMaxWidth().background(C.bg).padding(horizontal = 16.dp, vertical = 8.dp))
        }
    }
    }
    }
    replying?.let { (fid, eid, health) -> AppLockUi.UnderLock(health) { ReplySheet(fid, eid, { replying = null }) { said -> replying = null; scope.launch { snack.showSnackbar(said) } } } }
    if (sheet) RunSheet(app, null, onClose = { sheet = false }) { a, t -> scope.launch { val id = dao.insert(a); RunTools.get(ctx).set(id, a.prompt, t); Scheduler.schedule(ctx, a.copy(id = id)) }; sheet = false; ensureCalendar(t) }
    list.firstOrNull { it.id == editingId }?.let { e ->
        RunSheet(app, e, onClose = { editingId = null }) { a, t -> scope.launch { RunTools.get(ctx).set(a.id, a.prompt, t); dao.update(a); Scheduler.schedule(ctx, a) }; editingId = null; ensureCalendar(t) }
    }
    if (!win.split) picked?.let { a ->
        val next = Scheduler.nextRun(a)
        AlertDialog(onDismissRequest = { detailId = null }, containerColor = C.surface,
            title = { Row(verticalAlignment = Alignment.Top) { Text(a.name, style = T.bold, color = C.text, modifier = Modifier.weight(1f).padding(top = 12.dp)); IconBtn(Ic.Close, "Close") { detailId = null } } },
            text = { Column(Modifier.heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.55f).dp).verticalScroll(rememberScrollState())) { RunFacts(a, listOfNotNull(next?.let { StampFmt.format(it) }), runs) { detailId = null; onOpenChat(it) } } },
            confirmButton = { RunActions(a, Modifier.fillMaxWidth(), onRun = { Scheduler.runNow(ctx, a); detailId = null }, onEdit = { editingId = a.id; detailId = null }, onPause = { pause(a); detailId = null }, onDelete = { delete(a) }) })
    }
}

private val Repeats = listOf("Daily", "Weekdays", "Weekly", "Once")
private val Days = DayOfWeek.values().toList()

/** A reply for a health folder is open and the lock hides it. */
@Composable
internal fun ReplyWaits() {
    val ctx = LocalContext.current
    if (AppLockUi.hides(true)) Notice(C.amberBg, C.amber, { Text(HealthWords.REPLY_WAITS, style = T.small, color = C.text) }) { TextAction(HealthWords.UNLOCK, C.amberText) { AppLockUi.unlocked(ctx, true) {} } }
}

/** One sheet for a new run (draft first) and for editing a saved one. Nothing is saved until the button is pressed. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RunSheet(app: AppVm, initial: Automation?, onClose: () -> Unit, onSave: (Automation, Set<String>?) -> Unit) {
    val ctx = LocalContext.current
    // The sheet is a window of its own, with its own focus.
    var leaveField by remember { mutableStateOf({}) }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    var words by rememberSaveable { mutableStateOf("") }
    var drafting by remember { mutableStateOf(false) }
    var dry by rememberSaveable { mutableStateOf("") }
    var dryBusy by remember { mutableStateOf(false) }
    var err by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf(initial?.name ?: "") }
    var prompt by rememberSaveable { mutableStateOf(initial?.prompt ?: "") }
    val k0 = Repeat.normalize(initial?.kind ?: Repeat.DAILY)
    var repeat by rememberSaveable { mutableStateOf(if (Repeat.isWeekly(k0)) "Weekly" else k0.replaceFirstChar { it.uppercase() }) }
    var day by rememberSaveable { mutableStateOf(Repeat.dayOf(k0) ?: LocalDate.now().dayOfWeek) }
    var hour by rememberSaveable { mutableIntStateOf(initial?.hour ?: 7) }
    var minute by rememberSaveable { mutableIntStateOf(initial?.minute ?: 30) }
    var date by rememberSaveable { mutableStateOf(if (initial != null && initial.kind == Repeat.ONCE) Instant.ofEpochMilli(initial.onceAt).atZone(ZoneId.systemDefault()).toLocalDate() else LocalDate.now().plusDays(1)) }
    val choices = runToolChoices()
    // Null for a saved run from before a list was kept: it stays that way until the user picks.
    var tools by rememberSaveable { mutableStateOf(if (initial == null) HashSet<String>() else RunTools.get(ctx).of(initial.id, initial.prompt)?.let { HashSet(it) }) }
    var drafted by rememberSaveable { mutableStateOf(initial != null) }
    // Android gives a run no position, so the draft has to name the place.
    var placeless by rememberSaveable { mutableStateOf(false) }
    val kind = if (repeat == "Weekly") Repeat.weekly(day) else repeat.lowercase()
    val onceAt = if (kind == Repeat.ONCE) date.atTime(hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() else 0L
    val next = Plan.nextRun(kind, hour, minute, onceAt, true, ZonedDateTime.now())
    val trigger = if (kind == Repeat.ONCE) "Once ${DayFmt.format(date)} %02d:%02d".format(hour, minute) else Repeat.label(kind) + " %02d:%02d".format(hour, minute)

    /** The form as it is when the model was no help: the words of the user, and the rest for them to fill in. */
    fun byHand(why: String) { err = why; drafted = true; name = shorten(words, 30); prompt = words }

    fun draft() {
        // The keyboard would hide the draft and the button that accepts it.
        leaveField()
        drafting = true; err = ""
        scope.launch {
            try {
                val avail = choices.joinToString(", ") { it.name }
                val sys = RunDraft.system(avail, LocalDate.now(), PersonLanguage.name(app.prefs.value))
                val d = RunDraft.of(sys, words, choices.map { it.name }.toSet()) { msgs ->
                    StringBuilder().also { sb -> Rh(app.prefs.value).chat(app.prefs.value.chatModel, msgs, null, "draft") { sb.collect(it) } }.toString()
                }
                if (d == null) byHand(RunDraft.LOST) else {
                    name = d.name; prompt = d.prompt; hour = d.hour; minute = d.minute
                    repeat = if (d.kind == "weekly") "Weekly" else d.kind.replaceFirstChar { it.uppercase() }
                    d.day?.let { day = it }; d.date?.let { date = it }
                    tools = HashSet(d.tools); placeless = d.placeless; drafted = true
                }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { byHand(e.told("The model did not answer.") + " You can fill it in yourself.") }
            drafting = false
        }
    }

    /** Describes the run in words. No tool is called, so nothing a run could change is touched. */
    fun dryRun() {
        leaveField()
        dryBusy = true; dry = ""
        scope.launch {
            try {
                val sys = RunDraft.describe(choices.filter { tools == null || it.name in tools.orEmpty() }.joinToString(", ") { it.name }.ifEmpty { "none" }, PersonLanguage.name(app.prefs.value))
                val msgs = JsonArray(listOf(buildJsonObject { put("role", "system"); put("content", sys) }, buildJsonObject { put("role", "user"); put("content", prompt) }))
                val sb = StringBuilder()
                Rh(app.prefs.value).chat(app.prefs.value.chatModel, msgs, null, "draft") { sb.collect(it) }
                dry = sb.toString().trim().ifBlank { "Nothing to describe." }
            } catch (e: Exception) { dry = e.told("The model did not answer. Try again.") }
            dryBusy = false
        }
    }

    fun commit() {
        onSave((initial ?: Automation(name = "", prompt = "", kind = kind, hour = hour, minute = minute)).copy(name = name.trim(), prompt = prompt.trim(), kind = kind, hour = hour, minute = minute, onceAt = onceAt,
            enabled = if (initial == null || (kind == Repeat.ONCE && initial.lastRun > 0 && !initial.enabled)) true else initial.enabled), tools)
    }
    fun save() = commit()

    val view = LocalView.current
    LaunchedEffect(dry) { if (dry.isNotEmpty()) { scroll.animateScrollTo(scroll.maxValue); delay(SETTLED_MS); view.announceForAccessibility(dry) } }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        val focus = androidx.compose.ui.platform.LocalFocusManager.current
        LaunchedEffect(focus) { leaveField = { focus.clearFocus() } }
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(scroll).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Display(if (initial == null) "New run" else "Edit run", 30)
            if (initial == null) {
                Text("Say when and what, in your own words.", style = T.small, color = C.text2)
                Field(words, "Every weekday at 07:30, brief me on my day", singleLine = false, label = "What to do, and when") { words = it }
                if (!drafted) PrimaryButton(if (drafting) "Drafting" else "Draft it", Modifier.fillMaxWidth(), enabled = words.isNotBlank() && !drafting) { draft() }
            }
            if (drafted) {
                if (err.isNotBlank()) Text(err, style = T.small, color = C.accentText, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                Panel(border = C.amber) {
                    Row(Modifier.fillMaxWidth().background(C.amberBg).padding(horizontal = 14.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) { Lamp(C.amber); Stencil(if (initial == null) "Draft · nothing runs until you add it" else "Editing · saved when you press Save", C.text) }
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Stencil("Name"); Field(name, "Name", singleLine = false) { name = it.replace("\n", " ") }
                        Stencil("What to do"); Field(prompt, "What to do", singleLine = false) { prompt = it; placeless = false }
                        if (placeless) Text("A run cannot see where you are. Write the name of the town into it.", style = T.small, color = C.amberText)
                        Stencil("Repeats"); Segmented(Repeats, repeat) { repeat = it }
                        if (repeat == "Weekly") Segmented(Days.map { it.getDisplayName(java.time.format.TextStyle.SHORT, Locale.ENGLISH) }, day.getDisplayName(java.time.format.TextStyle.SHORT, Locale.ENGLISH)) { s -> day = Days.first { it.getDisplayName(java.time.format.TextStyle.SHORT, Locale.ENGLISH) == s } }
                        ButtonPair {
                            "%02d:%02d".format(hour, minute).let { OutlineButton(it, spoken = "Time, $it") { TimePickerDialog(ctx, { _, h, m -> hour = h; minute = m }, hour, minute, true).show() } }
                            if (repeat == "Once") android.text.format.DateFormat.getMediumDateFormat(ctx).format(java.util.Date(date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli())).let { OutlineButton(it, spoken = "Date, $it") { DatePickerDialog(ctx, { _, y, m, d -> date = LocalDate.of(y, m + 1, d) }, date.year, date.monthValue - 1, date.dayOfMonth).show() } }
                        }
                        Rule()
                        HeadedRow("When", trigger)
                        RunAccess(tools, choices)
                        RunToolPicker(tools, choices) { tools = HashSet(it) }
                        HeadedRow("Next run", next?.let { StampFmt.format(it) } ?: "Never. That time has passed.", if (next == null) C.accentText else C.text)
                    }
                }
                if (dry.isNotBlank()) Panel {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Stencil("What one run would do · nothing was done")
                        Text(dry, style = T.small, color = C.text)
                    }
                }
            }
        }
            // Always in view, whatever the length of the draft.
            if (drafted) ButtonPair(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), even = false) {
                OutlineButton(if (dryBusy) "Asking" else "Preview", enabled = prompt.isNotBlank() && !dryBusy) { dryRun() }
                PrimaryButton(if (initial == null) "Add to timetable" else "Save", enabled = name.isNotBlank() && prompt.isNotBlank() && next != null) { save() }
            }
        }
    }
}

/** An address, key or id: the keyboard must not correct it. Some keyboards put a space after each dot otherwise. */
private fun exactKeys(hint: String, secret: Boolean) = androidx.compose.foundation.text.KeyboardOptions(
    autoCorrectEnabled = false,
    capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.None,
    keyboardType = when {
        secret -> androidx.compose.ui.text.input.KeyboardType.Password
        hint.startsWith("https://") -> androidx.compose.ui.text.input.KeyboardType.Uri
        '@' in hint -> androidx.compose.ui.text.input.KeyboardType.Email
        else -> androidx.compose.ui.text.input.KeyboardType.Ascii
    })

@Composable
fun Field(value: String, hint: String, modifier: Modifier = Modifier, singleLine: Boolean = true, secret: Boolean = false, mono: Boolean = false, label: String = hint, onChange: (String) -> Unit) {
    val wrap = bigText()
    val oneLine = singleLine && !wrap
    val wraps = singleLine && wrap
    Box(modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp)).background(C.surface).border(2.dp, C.edge, androidx.compose.foundation.shape.RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 12.dp).heightIn(min = 24.dp), contentAlignment = if (oneLine) Alignment.CenterStart else Alignment.TopStart) {
        // A hint of several lines is higher than the empty field, and would be a stop that says the name of the field again.
        if (value.isEmpty()) Text(hint, modifier = if (label == hint) Modifier.clearAndSetSemantics {} else Modifier, style = if (mono) T.mono.copy(fontSize = 14.sp) else T.body, color = C.text3,
            maxLines = if (oneLine) 1 else if (wraps) 4 else Int.MAX_VALUE, overflow = if (oneLine) TextOverflow.Ellipsis else TextOverflow.Clip)
        // Android starts the page anew for another text size. The cursor is saved without the words, which can be a key.
        val size = LocalConfiguration.current.fontScale; val window = LocalWindowInfo.current; val life = LocalLifecycleOwner.current.lifecycle
        var from by rememberSaveable { mutableIntStateOf(0) }
        var to by rememberSaveable { mutableIntStateOf(0) }
        var held by remember { mutableStateOf(TextFieldValue(value, TextRange(from, to))) }
        var last by remember(value) { mutableStateOf(value) }
        // The text size at which the person types in it, 0 while they do not.
        var typing by rememberSaveable { mutableFloatStateOf(0f) }
        // Compose saves how far a field is scrolled, and fails when one of a line comes back with several.
        key(oneLine) {
            val focus = remember { FocusRequester() }
            val again = remember { typing != 0f && typing != size }
            // A window that comes to the front gives the focus to its first button.
            LaunchedEffect(Unit) { if (again) { snapshotFlow { window.isWindowFocused }.first { it }; focus.requestFocus() } }
            BasicTextField(held.copy(text = value), { next ->
                held = next; from = next.selection.start; to = next.selection.end
                val changed = next.text != last
                last = next.text
                if (changed) onChange(if (singleLine) next.text.replace("\n", "") else next.text)
            }, singleLine = oneLine,
                maxLines = if (wraps) 4 else if (singleLine) 1 else Int.MAX_VALUE,
                textStyle = (if (mono) T.mono.copy(fontSize = 14.sp) else T.body).copy(color = C.text), cursorBrush = SolidColor(C.accent),
                visualTransformation = if (secret) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                keyboardOptions = if (secret || mono && (singleLine || '@' in hint || hint.startsWith("https://"))) exactKeys(hint, secret) else androidx.compose.foundation.text.KeyboardOptions.Default,
                modifier = Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged {
                    // Android takes the focus away before it saves the page, which is not the person leaving the field.
                    if (it.isFocused) typing = size else if (life.currentState.isAtLeast(Lifecycle.State.RESUMED)) typing = 0f
                }.semantics { contentDescription = label })
        }
    }
}
