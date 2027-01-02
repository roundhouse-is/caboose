package app.caboose.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.caboose.actions.ActionBoard
import app.caboose.actions.ActionGroup
import app.caboose.actions.ActionKind
import app.caboose.actions.ActionRow
import app.caboose.actions.ActionRules
import app.caboose.actions.ActionTarget
import app.caboose.actions.DayDesk
import app.caboose.actions.DayList
import app.caboose.agent.Gates
import app.caboose.agent.OpenGate
import app.caboose.calendar.MomentCard
import app.caboose.folders.Ahead
import app.caboose.folders.FolderCare
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderSpot
import app.caboose.folders.FolderState
import app.caboose.folders.HealthWords
import app.caboose.folders.Leave
import app.caboose.folders.MissingTime
import app.caboose.folders.TicketKept
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZonedDateTime

data class StruckAction(
    val row: ActionRow,
    val undo: suspend () -> Unit,
)

/** The one list by day: what is booked and what there is to do, see [DayList]. [limit]: only the first ones, for Chats, and [onAll] shows the rest. */
@Composable
fun DaySection(
    whole: DayList.Board,
    now: ZonedDateTime,
    gates: List<OpenGate>,
    win: Win,
    booking: BookingActs,
    steps: StepActs,
    limit: Int? = null,
    onAll: () -> Unit = {},
) {
    val byId = gates.associateBy { it.id }; val ctx = LocalContext.current
    val list = if (AppLockUi.hides((limit?.let { DayList.near(whole, it) } ?: whole.items).any(DayList::covered))) DayList.shut(whole) else whole
    var all by rememberSaveable { mutableStateOf(false) }
    @Composable fun step(row: ActionRow) {
        if (row.kind == ActionKind.APPROVAL) {
            val target = row.input.target as? ActionTarget.ChatGate
            val open = target?.let { byId[it.gateId] }
            ApprovalActionRow(
                row = row,
                open = open,
                onAllow = { steps.gate(target?.gateId.orEmpty(), true, false, open?.gate?.open == true, target?.chatId) },
                onDeny = { steps.gate(target?.gateId.orEmpty(), false, false, false, target?.chatId) },
                onAlways = { steps.gate(target?.gateId.orEmpty(), true, true, false, target?.chatId) },
                onOpenChat = { steps.open(row) },
            )
        } else {
            val isStruck = row.id in steps.struck
            ActionItemRow(
                row = row,
                struck = isStruck,
                big = win.bigFont,
                onPrimary = { if (isStruck) steps.undo(row) else steps.primary(row) },
                onHaveIt = { steps.haveIt(row) },
                onMenu = { choice -> steps.menu(row, choice) },
                onOpen = { steps.open(row) },
            )
        }
    }
    val parcels by remember { app.caboose.parcel.ParcelDesk.flow(ctx) }.collectAsStateWithLifecycle()
    @Composable fun items(l: List<DayList.Item>, dated: Boolean = false, named: Boolean = false) = l.forEach { i ->
        key(i.key) {
            val parcel = (i.row?.input?.target as? ActionTarget.Pickup)?.takeIf { i.key == list.hero && i.row.id !in steps.struck }?.let { t -> parcels?.firstOrNull { it.id == t.parcelId } }
            if (i.shut.isNotEmpty()) ShutRow(i, win.bigFont)
            else if (parcel != null) app.caboose.parcel.ParcelCard(parcel, app.caboose.parcel.ParcelActs({ steps.open(i.row) }, { steps.primary(i.row) }, { steps.menu(i.row, "Picked up") }))
            else if (i.row != null) { step(i.row); Rule() } else BookingItem(i, list, now, booking, dated, named)
        }
    }

    if (limit != null) {
        val near = DayList.near(list, limit); if (near.isEmpty()) return
        Column(Modifier.fillMaxWidth().padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Stencil(DayList.head(list, near), C.text2, Modifier.semantics { heading() })
            items(near, named = true)
            if (list.items.size > near.size) TextAction("See all", C.text) { onAll() }
        }
        return
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (list.quiet) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp).semantics(mergeDescendants = true) {},
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Box(Modifier.padding(top = 6.dp)) { Lamp(C.green) }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Nothing for you now.", style = T.bold, color = C.text)
                    if (list.sections.isEmpty()) Text("Bookings, days from your folders, letters and reminders, and what waits for your OK or your answer, come here.", style = T.small, color = C.text2)
                }
            }
        }
        items(list.of(DayList.Part.WRONG))
        list.of(DayList.Part.NOW, DayList.Part.TODAY).let { if (it.isNotEmpty()) { GroupHeading(ActionGroup.TODAY); items(it) } }
        EarlierToday(list.of(DayList.Part.EARLIER).flatMap { i -> (listOf(i.one!!) + i.then).map { o -> if (o.hidden) o.card.copy(title = DayList.title(o)) else o.card } }, booking.onClose)
        list.of(DayList.Part.OK).let { if (it.isNotEmpty()) { GroupHeading(ActionGroup.OK); items(it) } }
        list.of(DayList.Part.OVERDUE).let { if (it.isNotEmpty()) { GroupHeading(ActionGroup.OVERDUE); items(it) } }
        list.of(DayList.Part.TOMORROW).let { if (it.isNotEmpty()) { GroupHeading(ActionGroup.TOMORROW); items(it) } }
        list.of(DayList.Part.LATER).let { l -> if (l.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClickLabel = if (all) "Show less" else "Show all") { all = !all }
                    .semantics(mergeDescendants = true) { stateDescription = if (all) "Open" else "Closed" }.padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Stencil("Later", C.text2)
                    Text(DayList.later(l, now), style = T.body, color = C.text)
                }
                Text(if (all) "Show less" else "Show all", style = T.small.copy(fontWeight = FontWeight.SemiBold), color = C.text)
            }
            Rule()
            if (all) {
                items(l.filter { it.row == null || it.row.group == ActionGroup.LATER }, dated = true)
                listOf(ActionGroup.NO_DAY, ActionGroup.LOOK).forEach { g -> l.filter { it.row?.group == g }.let { if (it.isNotEmpty()) { GroupHeading(g); items(it) } } }
            }
        } }
    }
}

/** What a booking in the list can do. */
class BookingActs(val onOpen: (MomentCard.Card) -> Unit, val onClose: (MomentCard.Card) -> Unit, val onAsk: (MomentCard.Card) -> Unit, /** Shows the ticket with this id. */ val onTicket: (MomentCard.Card, String) -> Unit = { _, _ -> }, /** Writes the missing time. */ val onTime: (MomentCard.Card, java.time.LocalTime) -> Unit = { _, _ -> })

private val bookingDay = java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.ENGLISH)

/** A booking of the list: the next one as the short card, what was cancelled as well, and every other one as a line. [named]: no heading says that it is of tomorrow. */
@Composable
internal fun BookingItem(i: DayList.Item, list: DayList.Board, now: ZonedDateTime, acts: BookingActs, dated: Boolean = false, named: Boolean = false) {
    val o = i.one ?: return; val c = o.card; val at = now.toInstant()
    val close: (() -> Unit)? = if (c.closable(at, now.toLocalDate())) ({ acts.onClose(c) }) else null
    if ((c.cancelled || i.key == list.hero) && !o.hidden) {
        val leave = o.plan?.let { Leave.leave(it, now.zone) }.orEmpty()
        val ctx = LocalContext.current
        val ticket by produceState<String?>(null, c.entryId, c.mails, c.day) { value = if (c.cancelled) null else TicketKept.of(ctx, c, now) }
        val none = remember(now.zone) { FolderState(emptyList(), emptyList(), now.zone) }
        NextMomentCard(c.copy(title = DayList.title(o)), none, emptyList(), TripActs(open = true, show = {}, fix = {}, file = {}, close = {}, ask = { acts.onAsk(c) }, time = { _, _, t -> acts.onTime(c, t) }), onClose = close, brief = Brief(at, now.toLocalDate(), leave, ticket?.let { t -> { acts.onTicket(c, t) } }) { acts.onOpen(c) })
        i.then.forEach { t -> BookingLine(t, now, dated, named, null) { acts.onOpen(t.card) } }
        return
    }
    BookingLine(o, now, dated, named, close) { acts.onOpen(c) }
    i.then.forEach { t -> BookingLine(t, now, dated, named, null) { acts.onOpen(t.card) } }
}

@Composable
private fun BookingLine(o: Ahead.One, now: ZonedDateTime, dated: Boolean, named: Boolean, onClose: (() -> Unit)?, onOpen: () -> Unit) {
    val c = o.card; val title = DayList.title(o)
    val head = listOf(if (named && c.day == now.toLocalDate().plusDays(1)) "Tomorrow" else "", if (dated) "" else c.clock, title).filter { it.isNotEmpty() }.joinToString(" ")
    val sub = listOf(
        if (dated) listOf(bookingDay.format(c.day), c.clock).filter { it.isNotEmpty() }.joinToString(", ") else "",
        o.plan?.takeIf { !o.hidden }?.let { Leave.leave(it, now.zone) }.orEmpty(), if (o.hidden) "" else c.placeLine, Ahead.onPhone(c, now.zone),
    ).filter { it.isNotEmpty() && it !in title }.joinToString(" · ")
    val big = bigText()
    @Composable fun words(m: Modifier) = Column(m, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(head, style = T.bold, color = C.text)
        if (sub.isNotEmpty()) Text(sub, style = T.small, color = C.text2)
    }
    val row = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = "Open the folder", onClick = onOpen).semantics(mergeDescendants = true) {}.padding(vertical = 8.dp)
    val done: @Composable () -> Unit = { if (onClose != null) OutlineButton(c.closing, if (big) Modifier.fillMaxWidth() else Modifier, spoken = "${c.closing}: $title", onClick = onClose) }
    if (big) Column(row, verticalArrangement = Arrangement.spacedBy(8.dp)) { words(Modifier); done() }
    else Row(row, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) { words(Modifier.weight(1f)); done() }
    Rule()
}

/** What the person says of a booking in the list, with a way back in [snack]. */
@Composable
internal fun rememberBookingActs(snack: SnackbarHostState, onOpenFolder: (Long, String) -> Unit): BookingActs {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val open by rememberUpdatedState(onOpenFolder)
    return remember(snack) { BookingActs(
        onOpen = { c -> open(c.folderId, FolderSpot.entry(c.entryId)) },
        onTicket = { c, id -> Links.wanted.value = Place.Folder(c.folderId, FolderSpot.ticket(id)) },
        onClose = { c -> scope.launch {
            val care = FolderCare(FolderDesk.work(ctx)); val at = java.time.LocalTime.now().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
            val e = withContext(Dispatchers.IO) { care.close(c.folderId, c) } ?: return@launch
            if (snack.offerUndo(ctx, "${c.closing} at $at")) withContext(Dispatchers.IO) { care.reopen(c.folderId, e) }
        } },
        onTime = { c, t -> scope.launch {
            val w = FolderDesk.work(ctx); val old = withContext(Dispatchers.IO) { w.writeTime(c.folderId, c.entryId, t) }.ifEmpty { return@launch }
            if (snack.offerUndo(ctx, MissingTime.saved(c.legType, t))) withContext(Dispatchers.IO) { w.undo(c.folderId, entries = old) }
        } },
        onAsk = { c -> FolderDesk.question.value = c.folderId to c.question },
    ) }
}

/** The list as it goes on with the time and holds still while it is looked at. Coming back to the screen puts it in its order. */
@Composable
internal fun rememberDay(known: DayDesk.Known, struck: Map<String, StruckAction> = emptyMap()): Pair<DayList.Board, ZonedDateTime> {
    val now = rememberNow().atZone(java.time.ZoneId.systemDefault()); val owner = LocalLifecycleOwner.current
    var visit by remember { mutableIntStateOf(0) }
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_START) visit++ }
        owner.lifecycle.addObserver(o); onDispose { owner.lifecycle.removeObserver(o) }
    }
    val was = remember(visit, now.toLocalDate()) { arrayOfNulls<DayList.Board>(1) }
    val steps = remember(known.board, struck.toMap()) { mergeBoard(known.board, struck) }
    val list = remember(known, steps, now, visit) { DayList.hold(was[0], known.at(now, steps)) }
    SideEffect { if (known.read) was[0] = list }
    return list to now
}

private fun mergeBoard(board: ActionBoard, struck: Map<String, StruckAction>): ActionBoard {
    if (struck.isEmpty()) return board
    val liveIds = board.rows.map { it.id }.toSet()
    val extra = struck.values.map { it.row }.filter { it.id !in liveIds }
    if (extra.isEmpty()) return board
    val all = (board.rows + extra).groupBy { it.group }
    val sections = ActionGroup.entries.mapNotNull { g ->
        val l = all[g].orEmpty()
        if (l.isEmpty()) null else app.caboose.actions.ActionSection(g, l)
    }
    return ActionBoard(sections, board.count, board.overdueCount)
}

@Composable
private fun GroupHeading(group: ActionGroup) {
    Row(
        Modifier.padding(top = 8.dp, bottom = 2.dp).semantics { heading() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when (group) {
            ActionGroup.OK -> {
                Lamp(C.amber)
                Stencil(group.title, C.amberText)
            }
            ActionGroup.OVERDUE -> {
                Lamp(C.accent)
                Stencil(group.title, C.accentText)
            }
            else -> Stencil(group.title, C.text3)
        }
    }
}

@Composable
private fun ApprovalActionRow(
    row: ActionRow,
    open: OpenGate?,
    onAllow: () -> Unit,
    onDeny: () -> Unit,
    onAlways: () -> Unit,
    onOpenChat: () -> Unit,
) {
    if (AppLockUi.hides(row.input.health.isNotEmpty())) {
        // The chat asks for the lock, and there the question can be read and answered.
        Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            Text(HealthWords.lockedTitle(row.input.health), style = T.bold, color = C.text)
            TextAction("Open the chat", C.text) { onOpenChat() }
        }
        return
    }
    val g = open?.gate
    val req = remember(open, row) {
        GateReq(
            step = g?.step ?: app.caboose.agent.ToolStep(id = row.id, name = row.input.gateTool.ifBlank { "tool" }, args = "", status = "waiting", risk = row.input.gateRisk),
            summary = g?.summary ?: row.input.gateSummary.ifBlank { row.title },
            decide = g?.decide ?: CompletableDeferred(),
            tool = g?.tool ?: row.input.gateTool,
            yes = g?.yes ?: row.input.gateYes,
            card = g?.card,
            saves = g?.saves ?: emptyList(),
            own = g?.own.orEmpty(),
            secret = g?.secret,
            call = g?.call,
        )
    }
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GateCard(req, onAllow = onAllow, onDeny = onDeny, onAlways = onAlways, stealFocus = false)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("From ${row.fromText}", style = T.small, color = C.text2, modifier = Modifier.weight(1f))
            Box {
                IconBtn(Ic.More, "More for ${row.title}", C.text2) { menu = true }
                DropdownMenu(menu, { menu = false }, containerColor = C.surface) {
                    DropdownMenuItem({ Text("Open the chat", style = T.body, color = C.text) }, { menu = false; onOpenChat() })
                }
            }
        }
    }
}

/** What stands for the steps [i] of a locked folder, on Chats and in the Timetable. The unlock brings them back in its place, with their buttons. */
@Composable
private fun ShutRow(i: DayList.Item, big: Boolean) {
    val folder = i.shut
    val ctx = LocalContext.current; val stacked = big || bigText(); val unlock = { AppLockUi.unlocked(ctx, true) {} }
    val row = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = HealthWords.UNLOCK, onClick = unlock).semantics(mergeDescendants = true) {}.padding(vertical = 8.dp)
    @Composable fun words(m: Modifier) = Row(m, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = if (stacked) Alignment.Top else Alignment.CenterVertically) {
        Box(Modifier.padding(top = if (stacked) 6.dp else 0.dp).size(9.dp).border(2.dp, C.edge, CircleShape))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(i.words, style = T.bold, color = C.text)
            Text(folder, style = T.small, color = C.text2)
        }
    }
    @Composable fun button(m: Modifier) = OutlineButton(HealthWords.UNLOCK, m, spoken = "${HealthWords.UNLOCK} $folder", onClick = unlock)
    if (stacked) Column(row, verticalArrangement = Arrangement.spacedBy(8.dp)) { words(Modifier.fillMaxWidth()); button(Modifier.fillMaxWidth()) }
    else Row(row, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) { words(Modifier.weight(1f)); button(Modifier) }
    Rule()
}

@Composable
private fun ActionItemRow(
    row: ActionRow,
    struck: Boolean,
    big: Boolean,
    onPrimary: () -> Unit,
    onHaveIt: () -> Unit,
    onMenu: (String) -> Unit,
    onOpen: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val btnLabel = if (struck) "Undo" else row.button
    val secondLabel = if (struck) null else ActionRules.secondButton(row.kind)
    val spoken = ActionRules.rowSpoken(row)
    val a11yActions = buildList {
        if (!struck) {
            add(CustomAccessibilityAction(row.button) { onPrimary(); true })
            if (secondLabel != null) add(CustomAccessibilityAction(secondLabel) { onHaveIt(); true })
            row.menu.forEach { m -> add(CustomAccessibilityAction(m) { onMenu(m); true }) }
        } else {
            add(CustomAccessibilityAction("Undo") { onPrimary(); true })
        }
    }

    @Composable
    fun rowLamp() {
        when {
            row.kind == ActionKind.RUN -> Lamp(C.amber)
            row.overdue || row.kind == ActionKind.WATCH_BLOCKED || row.kind == ActionKind.WATCH_FAILED -> Lamp(C.accent)
            row.kind == ActionKind.WATCH_ACTION -> Lamp(C.amber)
            else -> Box(Modifier.size(9.dp).border(2.dp, C.edge, CircleShape))
        }
    }

    @Composable
    fun rowTitle(modifier: Modifier = Modifier) {
        Text(
            row.title,
            modifier,
            style = T.bold.copy(textDecoration = if (struck) TextDecoration.LineThrough else TextDecoration.None),
            color = if (struck) C.text3 else C.text,
        )
    }

    @Composable
    fun rowMeta(modifier: Modifier = Modifier) {
        val whenShown = ActionRules.displayWhen(row, grouped = true)
        val second = row.note.ifBlank { row.fromText }
        val meta = buildAnnotatedString {
            if (whenShown.isNotEmpty()) {
                withStyle(
                    SpanStyle(
                        color = if (row.overdue && !struck) C.accentText else C.text2,
                        fontWeight = if (row.overdue && !struck) FontWeight.Bold else FontWeight.Normal,
                    ),
                ) { append(whenShown) }
                if (second.isNotEmpty()) withStyle(SpanStyle(color = C.text2)) { append(" · ") }
            }
            if (second.isNotEmpty()) {
                withStyle(SpanStyle(color = C.text2)) { append(second) }
            }
        }
        if (meta.isNotEmpty()) Text(meta, modifier, style = T.small)
    }

    @Composable
    fun rowWords(modifier: Modifier = Modifier) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            rowTitle()
            rowMeta()
        }
    }

    @Composable
    fun moreMenu() {
        if (row.menu.isEmpty() || struck) return
        Box {
            IconBtn(Ic.More, "More for ${row.title}", C.text2) { menu = true }
            DropdownMenu(menu, { menu = false }, containerColor = C.surface) {
                row.menu.forEach { choice ->
                    DropdownMenuItem(
                        { Text(choice, style = T.body, color = C.text) },
                        { menu = false; onMenu(choice) },
                    )
                }
            }
        }
    }

    val rowSem = Modifier
        .fillMaxWidth()
        .heightIn(min = 48.dp)
        .clickable(role = Role.Button, onClickLabel = "Open", onClick = onOpen)
        .semantics(mergeDescendants = true) {
            contentDescription = spoken
            customActions = a11yActions
        }
        .padding(vertical = 8.dp)

    val stacked = big || bigText() || Adaptive.bigFont(LocalDensity.current.fontScale)
    @Composable fun mainButton(modifier: Modifier = Modifier) {
        if (row.kind == ActionKind.GIFT) PrimaryButton(btnLabel, modifier, spoken = "$btnLabel: ${row.title}", onClick = onPrimary)
        else OutlineButton(btnLabel, modifier, spoken = "$btnLabel: ${row.title}", onClick = onPrimary)
    }
    if (stacked) {
        Column(rowSem, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                Box(Modifier.padding(top = 6.dp).clearAndSetSemantics {}) { rowLamp() }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Top) {
                        rowTitle(Modifier.weight(1f))
                        moreMenu()
                    }
                    rowMeta()
                }
            }
            mainButton(Modifier.fillMaxWidth())
            if (secondLabel != null) OutlineButton(secondLabel, Modifier.fillMaxWidth(), spoken = "$secondLabel: ${row.title}", onClick = onHaveIt)
        }
    } else if (secondLabel != null) {
        Column(rowSem, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.clearAndSetSemantics {}) { rowLamp() }
                rowWords(Modifier.weight(1f))
                moreMenu()
            }
            ButtonPair {
                OutlineButton(secondLabel, spoken = "$secondLabel: ${row.title}", onClick = onHaveIt)
                mainButton()
            }
        }
    } else {
        Row(rowSem, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.clearAndSetSemantics {}) { rowLamp() }
            rowWords(Modifier.weight(1f))
            OutlineButton(btnLabel, spoken = "$btnLabel: ${row.title}", onClick = onPrimary)
            moreMenu()
        }
    }
}

/** A note in Caboose while the mail app opens, such as a shop that takes no replies. */
@Composable
fun TurnBanner(text: String, close: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(14.dp)).background(C.amberBg).border(2.dp, C.amber, RoundedCornerShape(14.dp))
            .padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.padding(top = 5.dp)) { Lamp(C.amber) }
        Text(text, style = T.small, color = C.text, modifier = Modifier.weight(1f).padding(top = 4.dp))
        IconBtn(Ic.Close, "Dismiss", C.text, close)
    }
}

@Composable
fun YourTurnNudge(count: Int, overdue: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val line = ActionRules.widgetLine(count, overdue)
    if (line.isEmpty()) return
    val spoken = ActionRules.nudgeSpoken(count, overdue)
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .focusRing(shape)
            .clickable(role = Role.Button, onClickLabel = "Open Your turn", onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = spoken },
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            Modifier
                .padding(vertical = 4.dp)
                .heightIn(min = 40.dp)
                .clip(shape)
                .background(C.surface)
                .border(2.dp, C.edge, shape)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.clearAndSetSemantics {}) { Lamp(if (overdue > 0) C.accent else C.amber) }
            Text(line, style = T.small.copy(fontWeight = FontWeight.SemiBold), color = C.text)
        }
    }
}
