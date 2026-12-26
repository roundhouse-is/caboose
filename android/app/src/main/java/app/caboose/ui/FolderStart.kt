package app.caboose.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.data.AppLock
import app.caboose.data.ModelJob
import app.caboose.data.Prefs
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderSpan
import app.caboose.folders.FolderStart
import app.caboose.folders.FolderThing
import app.caboose.folders.HealthWords
import app.caboose.folders.People
import app.caboose.folders.PeopleWork
import app.caboose.folders.TripKind
import app.caboose.mail.MailHub
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import app.caboose.calendar.CalendarAccess
import app.caboose.calendar.CalendarHub
import app.caboose.folders.TripSetup
import kotlinx.coroutines.launch
import java.time.LocalDate

/** The examples under the first step. */
private val examples = listOf("My laptop repair", "Lisbon trip in May", "Flat deposit")

/** Opens the guided start of a folder, with [bring] to go into it once it is made. */
fun newFolder(bring: FolderThing? = null) { val s = FolderDesk.start.value; if (s == null) FolderDesk.start.value = FolderStart(bring = bring) else if (bring != null && s.line.isEmpty()) FolderDesk.start.value = s.copy(bring = bring) }

/** The three steps of a new folder while [FolderDesk.start] holds one. In the app it is [NewFolderPage], so a way out to Settings or a mailbox lies over it. */
@Composable
fun NewFolderHost(previewBoxes: List<app.caboose.mail.Linked>? = null) {
    val s by FolderDesk.start.collectAsStateWithLifecycle()
    s?.let { NewFolder(it, previewBoxes) }
}

/** The page [ChatNav.NEW_FOLDER]. While it goes, after the start was closed or made, it keeps what it showed and takes no more taps. */
@Composable
fun NewFolderPage() = Box(Modifier.fillMaxSize().background(C.bg)) {
    val s by FolderDesk.start.collectAsStateWithLifecycle()
    var last by remember { mutableStateOf(s) }
    if (s != null) last = s
    last?.let { NewFolder(it) }
    if (s == null) Box(Modifier.fillMaxSize().pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } } })
}

@Composable
private fun NewFolder(s: FolderStart, previewBoxes: List<app.caboose.mail.Linked>? = null) {
    val ctx = LocalContext.current
    fun set(f: (FolderStart) -> FolderStart) { FolderDesk.start.value = FolderDesk.start.value?.let(f) }
    fun close() { if (s.line.isEmpty()) FolderDesk.start.value = null }
    // Read again each time, so that a mailbox connected meanwhile is there on the way back.
    val boxes = previewBoxes ?: remember(s.step) { MailHub.linkedAll(ctx) }
    val dao = remember { FolderDesk.dao(ctx) }
    val shelf by remember { dao.shelf() }.collectAsStateWithLifecycle(emptyList())
    val health = shelf.filter { it.state == Folder.KEPT && it.kind == Folder.HEALTH }.let { l -> l.firstOrNull { it.name == HealthWords.TITLE } ?: l.firstOrNull() }
    val settings by Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    val server = remember(settings) { settings.of(ModelJob.Chat).name.ifBlank { "your server" } }
    var hasScreenLock by remember { mutableStateOf(AppLock.hasScreenLock(ctx)) }
    LifecycleResumeEffect(Unit) { hasScreenLock = AppLock.hasScreenLock(ctx); onPauseOrDispose { } }
    val today = remember { LocalDate.now() }
    val months = s.months ?: FolderSpan.closest(FolderSpan.of(s.about, today), today)
    val busy = s.line.isNotEmpty()
    // Read again as the line changes: the place in it, as the geocoder knows it.
    var tripPlace by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(s.about) { tripPlace = if (s.about.isBlank()) null else TripKind.place(s.about, "") { FolderDesk.places(ctx, it) } }
    // A trip has no How far back: step 3 is Where to?, and only when the line names no place.
    val steps = if (s.trip) TripSetup.steps(tripPlace) else 3
    val scope = rememberCoroutineScope()
    // The window of a trip comes from its days once the search knows them; until then it is the usual one.
    val tripSince = remember(s.about) { FolderSpan.of(s.about, today).toString() }
    fun gather(empty: Boolean = false) {
        val since = if (empty || months == 0) "" else (if (s.months == null) FolderSpan.of(s.about, today) else today.minusMonths(months.toLong())).toString()
        FolderDesk.gather(ctx, if (empty) s.copy(about = "") else s, since)
    }
    // Nothing leaves while the folder is made. Otherwise back is that of the navigation, with its preview.
    BackHandler(busy) { }
    Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding().imePadding()) {
        ScreenBar("New folder", calm = true, leading = { IconBtn(Ic.Close, "Close", onClick = ::close) })
        val footer: @Composable (Modifier) -> Unit = { modifier ->
            val any = boxes.any { it.id in s.boxes && it.trouble == null }
            val only = boxes.singleOrNull()?.takeIf { it.trouble == null && !any }
            if (s.step == 2 && s.bills && bigText()) Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    only != null -> PrimaryButton("Look in ${only.named(boxes)}", Modifier.fillMaxWidth(), enabled = !busy) { set { it.copy(boxes = it.boxes + only.id, step = 3) } }
                    any -> PrimaryButton("Next", Modifier.fillMaxWidth(), enabled = !busy) { set { it.copy(step = 3) } }
                    else -> PrimaryButton("Start without mail", Modifier.fillMaxWidth(), enabled = !busy) { FolderDesk.startBills(ctx, emptySet(), "", s.photos) }
                }
                OutlineButton("Back", Modifier.fillMaxWidth(), enabled = !busy) { set { it.copy(step = 1, bills = false, boxes = emptySet()) } }
            } else ButtonPair(modifier, even = !(s.step == 2 && s.bills)) {
                when {
                    s.step == 1 && s.healthSomeone -> {
                        OutlineButton(HealthWords.START_BACK, enabled = !busy) { set { it.copy(healthSomeone = false, healthPatient = "") } }
                        if (s.healthPatient.isNotBlank()) {
                            PrimaryButton(HealthWords.START_BUTTON, enabled = !busy) {
                                FolderDesk.startHealth(ctx, patient = s.healthPatient)
                            }
                        }
                    }
                    s.step == 1 && s.healthCard && s.healthStep == 2 -> {
                        OutlineButton(HealthWords.START_BACK, enabled = !busy) { set { it.copy(healthStep = 1) } }
                        PrimaryButton(HealthWords.START_BUTTON, enabled = !busy) {
                            val chosen = boxes.filter { it.id in s.boxes && it.trouble == null }.map { it.id }.toSet()
                            FolderDesk.startHealth(ctx, boxes = chosen)
                        }
                    }
                    s.step == 1 && s.healthCard -> {
                        val usableBoxes = boxes.filter { it.trouble == null }
                        OutlineButton(HealthWords.START_BACK, enabled = !busy) { set { it.copy(healthCard = false, healthStep = 1) } }
                        if (usableBoxes.isNotEmpty()) {
                            PrimaryButton(HealthWords.NEXT, enabled = !busy) {
                                set { it.copy(healthStep = 2, boxes = usableBoxes.map { b -> b.id }.toSet()) }
                            }
                        } else {
                            PrimaryButton(HealthWords.START_BUTTON, enabled = !busy) { FolderDesk.startHealth(ctx) }
                        }
                    }
                    s.step == 1 -> {
                        OutlineButton("Start empty", enabled = !busy) { gather(empty = true) }
                        if (s.about.isNotBlank()) {
                            PrimaryButton("Next") { set { it.copy(step = 2) } }
                        }
                    }
                    s.step == 2 && s.bills -> {
                        OutlineButton("Back", enabled = !busy) { set { it.copy(step = 1, bills = false, boxes = emptySet()) } }
                        when {
                            only != null -> PrimaryButton("Look in ${only.named(boxes)}", enabled = !busy) { set { it.copy(boxes = it.boxes + only.id, step = 3) } }
                            any -> PrimaryButton("Next", enabled = !busy) { set { it.copy(step = 3) } }
                            else -> PrimaryButton("Start without mail", enabled = !busy) { FolderDesk.startBills(ctx, emptySet(), "", s.photos) }
                        }
                    }
                    s.step == 2 && s.trip -> {
                        // A trip goes on to Where to? when its line names no place, and gathers from here when it does.
                        OutlineButton("Back", enabled = !busy) { set { it.copy(step = 1) } }
                        val on = if (only != null) s.copy(boxes = s.boxes + only.id) else s
                        val label = if (only != null) "Look in ${only.named(boxes)}" else if (steps == 3) "Next" else app.caboose.folders.TripSetup.go(any)
                        PrimaryButton(label, enabled = !busy) { if (steps == 3) set { on.copy(step = 3) } else FolderDesk.gather(ctx, on, tripSince) }
                    }
                    s.step == 2 -> {
                        OutlineButton("Back") { set { it.copy(step = 1) } }
                        when {
                            only != null -> PrimaryButton("Look in ${only.named(boxes)}") { set { it.copy(boxes = it.boxes + only.id, step = 3) } }
                            any -> PrimaryButton("Next") { set { it.copy(step = 3) } }
                            else -> PrimaryButton(if (boxes.isEmpty()) "Start" else "Start empty", enabled = !busy) { gather() }
                        }
                    }
                    s.bills -> {
                        OutlineButton("Back", enabled = !busy) { set { it.copy(step = 2) } }
                        val since = if (months == 0) "" else today.minusMonths(months.toLong()).toString()
                        PrimaryButton("Start Your bills", enabled = !busy) { FolderDesk.startBills(ctx, s.boxes, since, s.photos) }
                    }
                    s.trip -> {
                        OutlineButton("Back", enabled = !busy) { set { it.copy(step = 2) } }
                        // Only once a place is typed; Not sure yet is the way on without one.
                        if (s.place.isNotBlank()) PrimaryButton(app.caboose.folders.TripSetup.go(any), enabled = !busy) { FolderDesk.gather(ctx, s, tripSince) }
                    }
                    else -> { OutlineButton("Back", enabled = !busy) { set { it.copy(step = 2) } }; PrimaryButton("Gather", enabled = !busy) { gather() } }
                }
            }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(top = if (s.step == 2 && s.bills && bigText()) 8.dp else 12.dp), verticalArrangement = Arrangement.spacedBy(if (s.step == 2 && s.bills && bigText()) 10.dp else 14.dp)) {
            if (s.step == 1 && s.healthSomeone) {
                Display(HealthWords.WHOSE_HEALTH, 28)
                Field(s.healthPatient, HealthWords.WHOSE_HEALTH_HINT, label = HealthWords.WHOSE_HEALTH) { v -> set { it.copy(healthPatient = v.replace("\n", " ")) } }
                Panel { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(HealthWords.startLine(server), style = T.body, color = C.text)
                    AppLock.startLine(hasScreenLock, settings.lockOn)?.let { line ->
                        Text(line, style = T.body, color = C.text)
                        OutlineButton(HealthWords.OPEN_SETTINGS, Modifier.fillMaxWidth()) {
                            if (!hasScreenLock) runCatching { ctx.startActivity(Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS)) }
                            else Links.wanted.value = Place.Settings(HealthWords.LOCK_SECTION)
                        }
                    }
                } }
            } else if (s.step == 1 && s.healthCard && s.healthStep == 2) {
                Display(HealthWords.LOOK_IN_MAIL_TITLE, 28)
                Text(HealthWords.LOOK_IN_MAIL_NOTE, style = T.body, color = C.text2)
                Panel {
                    MailboxRows(boxes, s.boxes, onChange = { id, on -> set { it.copy(boxes = if (on) it.boxes + id else it.boxes - id) } })
                }
                if (boxes.any { it.trouble != null }) OutlineButton("Sign in again") { Links.wanted.value = Place.Mail(boxes.first { it.trouble != null }.id) }
            } else if (s.step == 1 && s.healthCard) {
                Panel { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(HealthWords.TITLE, style = T.bold.copy(fontSize = 20.sp), color = C.text)
                    Text(HealthWords.START_TEXT, style = T.body, color = C.text)
                    Text(HealthWords.startLine(server), style = T.body, color = C.text)
                    AppLock.startLine(hasScreenLock, settings.lockOn)?.let { line ->
                        Text(line, style = T.body, color = C.text)
                        OutlineButton(HealthWords.OPEN_SETTINGS, Modifier.fillMaxWidth()) {
                            if (!hasScreenLock) runCatching { ctx.startActivity(Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS)) }
                            else Links.wanted.value = Place.Settings(HealthWords.LOCK_SECTION)
                        }
                    }
                } }
            }
            if (s.step != 1 || (!s.healthCard && !s.healthSomeone)) Stencil("Step ${s.step} of $steps", color = C.text2)
            if (s.step != 1 || (!s.healthCard && !s.healthSomeone)) when (s.step) {
                1 -> {
                    Display("What is it about?", 28)
                    Text("One line is enough. Caboose names the folder and looks for what belongs to it.", style = T.body, color = C.text2)
                    s.bring?.let { Text("It starts with \u201c${it.name}\u201d in it.", style = T.body, color = C.text) }
                    // The line wraps rather than run off the field at the largest text; a new line is taken out, as before.
                    Field(s.about, "Like: my laptop repair", singleLine = false, label = "What it is about") { v -> set { it.copy(about = v.replace("\n", " "), months = null) } }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        examples.forEach { e -> OutlineButton(e, spoken = "Take the example $e") { set { it.copy(about = e, months = null) } } }
                    }
                    Section("Or keep track of", Modifier.padding(top = 10.dp))
                    // A line with a place puts the trip first, since that is what it most likely is.
                    val tripTitle = tripPlace?.let { "A trip to $it" } ?: "A trip"
                    val tripRow = @Composable {
                        StartRow(tripTitle, detail = "Days, stops and bookings in one place", spoken = "$tripTitle. Days, stops and bookings in one place") {
                            set { it.copy(trip = true, about = it.about.ifBlank { "Trip" }, months = null, step = 2) }
                        }
                    }
                    if (tripPlace != null) tripRow()
                    StartRow(if (health != null) HealthWords.OPEN_START else HealthWords.START, detail = HealthWords.START_DETAIL,
                        spoken = (if (health != null) HealthWords.OPEN_START else HealthWords.START_SPOKEN) + ". " + HealthWords.START_DETAIL) {
                        if (health != null) { FolderDesk.start.value = null; Links.wanted.value = Place.Folder(health.id) }
                        else set { it.copy(healthCard = true) }
                    }
                    if (health != null) {
                        StartRow(HealthWords.SOMEONE_ELSE, detail = HealthWords.SOMEONE_ELSE_DETAIL,
                            spoken = HealthWords.SOMEONE_ELSE_SPOKEN + ". " + HealthWords.SOMEONE_ELSE_DETAIL) {
                            set { it.copy(healthSomeone = true, healthCard = false, healthStep = 1, healthPatient = "") }
                        }
                    }
                    val bills = shelf.firstOrNull { it.state == Folder.KEPT && it.kind == Folder.BILLS }
                    StartRow(if (bills != null) "Open Your bills" else "Your bills", detail = "Bills and what is left to pay",
                        spoken = (if (bills != null) "Open Your bills" else "Your bills") + ". Bills and what is left to pay") {
                        if (bills != null) { FolderDesk.start.value = null; Links.wanted.value = Place.Folder(bills.id) }
                        else if (boxes.any { it.trouble == null }) set { it.copy(bills = true, step = 2, boxes = emptySet(), months = 12) }
                        else if (!busy) FolderDesk.startBills(ctx)
                    }
                    val people = shelf.filter { it.isPeople }.minByOrNull { it.state == Folder.CLOSED }
                    StartRow(if (people != null) "Open ${People.NAME}" else People.NAME, detail = "Birthdays, children's names, what to ask next time",
                        spoken = (if (people != null) "Open ${People.NAME}" else People.NAME) + ". Birthdays, children's names, what to ask next time") {
                        scope.launch { val id = people?.id ?: kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { PeopleWork(FolderDesk.work(ctx)).folder() }; FolderDesk.start.value = null; Links.wanted.value = Place.Folder(id) }
                    }
                    val shopping by remember { app.caboose.shop.ShopDesk.dao(ctx).shoppingFlow() }.collectAsStateWithLifecycle(null)
                    val startScope = rememberCoroutineScope()
                    StartRow(if (shopping != null) "Open Your shopping" else "Your shopping",
                        detail = "Orders, deliveries and prices you watch",
                        spoken = (if (shopping != null) "Open Your shopping" else "Your shopping") + ". Orders, deliveries and prices you watch") {
                        val open = shopping
                        if (open != null) {
                            FolderDesk.start.value = null
                            Links.wanted.value = Place.Folder(open.id)
                        } else startScope.launch {
                            val id = app.caboose.shop.ShopDesk.start(ctx)
                            FolderDesk.start.value = null
                            Links.wanted.value = Place.Folder(id)
                        }
                    }
                    if (tripPlace == null) tripRow()
                }
                2 -> {
                    Display("Where to look?", if (s.bills && bigText()) 36 else 28)
                    if (boxes.isNotEmpty() && !s.bills) Text("Caboose searches these mailboxes for the matter and keeps what fits.", style = T.body, color = C.text2)
                    if (boxes.isEmpty()) {
                        Text("Caboose can look in your mail once a mailbox is connected.", style = T.body, color = C.text)
                        OutlineButton("Connect mail") { Links.wanted.value = Place.Mail() }
                    } else {
                        // Read before a mailbox can be turned on.
                        if (s.bills) Text(BILLS_MAIL, style = T.small, color = C.text2)
                        Panel { MailboxRows(boxes, s.boxes, onChange = { id, on -> set { it.copy(boxes = if (on) it.boxes + id else it.boxes - id) } }) }
                        if (boxes.any { it.trouble != null }) OutlineButton("Sign in again") { Links.wanted.value = Place.Mail(boxes.first { it.trouble != null }.id) }
                    }
                    // Your calendar, off until turned on; the system asks for it on that tap. Shown only when a calendar can be read.
                    if (s.trip && CalendarHub.hasReadable(ctx)) Panel { SwitchRow(app.caboose.folders.TripSetup.CALENDAR, app.caboose.folders.TripSetup.CALENDAR_NOTE, s.calendar) { on ->
                        if (!on) set { it.copy(calendar = false) }
                        else scope.launch { if (CalendarAccess.ensure(ctx, attended = true) || CalendarHub.all(ctx).isNotEmpty() || CalendarHub.protonLinks(ctx).isNotEmpty()) set { it.copy(calendar = true) } }
                    } }
                    if (!s.bills) Panel { SwitchRow("Photos and files", "Add your own once the folder is made.", s.photos) { on -> set { it.copy(photos = on) } } }
                }
                3 -> if (s.trip) {
                    Display("Where to?", 28)
                    Text("The line names no place. Caboose looks for bookings there.", style = T.body, color = C.text2)
                    Field(s.place, "Where are you going?", label = "Where are you going?") { v -> set { it.copy(place = v.replace("\n", " ")) } }
                    // Not sure yet gathers with no place: the bookings in the mail give it.
                    OutlineButton("Not sure yet", Modifier.fillMaxWidth(), enabled = !busy) { FolderDesk.gather(ctx, s.copy(place = ""), tripSince) }
                } else {
                    Display("How far back?", 28)
                    Text(if (s.months == null && FolderSpan.of(s.about, today) != today.minusMonths(FolderSpan.USUAL.toLong())) "Chosen from what you wrote. Change it if you like." else "A year finds most repairs, claims and trips. Change it if you like.", style = T.body, color = C.text2)
                    Panel { FolderSpan.choices.forEachIndexed { i, m -> if (i > 0) Rule(); PickRow(FolderSpan.words(m), m == months) { set { it.copy(months = m) } } } }
                }
            }
            if (busy) TaskLine(s.line)
            if (s.fault.isNotEmpty()) Text(s.fault, style = T.body, color = C.amberText, modifier = Told)
            Spacer(Modifier.height(4.dp))
            if (bigText()) footer(Modifier.padding(top = 8.dp, bottom = 16.dp))
        }
        if (!bigText()) footer(Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
    }
}

/** A whole-row choice of what the folder is for, not a chip beside the examples. */
@Composable
private fun StartRow(title: String, detail: String = "", icon: ImageVector? = null, spoken: String = title, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(shape).border(2.dp, C.edge, shape).focusRing(shape)
        .clickable(role = Role.Button, onClick = onClick).semantics(mergeDescendants = true) { contentDescription = spoken }
        .padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (icon != null) Image(rememberVectorPainter(icon), null, colorFilter = ColorFilter.tint(C.text), modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = T.bold, color = C.text)
            if (detail.isNotBlank()) Text(detail, style = T.small, color = C.text2)
        }
        Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text3), modifier = Modifier.size(18.dp))
    }
}

/** A row with a switch, the whole row the target. */
@Composable
private fun SwitchRow(title: String, note: String, on: Boolean, enabled: Boolean = true, onTurn: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(on, enabled = enabled, role = Role.Switch, onValueChange = onTurn).padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) { Text(title, style = T.bold, color = C.text); Text(note, style = T.small, color = if (enabled) C.text2 else C.amberText) }
        SwitchMark(on)
    }

/** One of several, with a round mark. */
@Composable
private fun PickRow(title: String, on: Boolean, onPick: () -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).selectable(on, role = Role.RadioButton, onClick = onPick).padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(22.dp).clip(CircleShape).border(2.dp, if (on) C.text else C.edge, CircleShape), contentAlignment = Alignment.Center) { if (on) Box(Modifier.size(12.dp).clip(CircleShape).background(C.text)) }
        Text(title, style = T.body, color = C.text)
    }
