package app.caboose.ui

import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import app.caboose.folders.*
import app.caboose.mail.*
import app.caboose.net.told
import app.caboose.scan.ScanPlan
import app.caboose.scan.rememberPaperScanner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal enum class AddChoice { Menu, Mail, Photo, Event, Place, Expense, Note, /** What to put on a day of a trip. */ Day, Stop }

/** What the list of the sheet offers, see [FolderAdd.rows]. A row of [ways] closes the sheet and goes on with a sheet or a page of its own. [notes] has another second line for a row. */
internal class FolderAddRows(val groups: List<List<FolderAdd>>, val ways: Map<FolderAdd, () -> Unit> = emptyMap(), val notes: Map<FolderAdd, String> = emptyMap())

/**
 * The phone's camera app for one picture, which [onShot] gets as a file. The permission is asked only when it is called, and
 * only when it was not given before.
 */
@Composable
internal fun rememberCamera(onShot: (File) -> Unit, onFault: (String) -> Unit): () -> Unit {
    val ctx = LocalContext.current
    var next by rememberSaveable { mutableStateOf("") }
    val take = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok && next.isNotEmpty()) onShot(File(next)) }
    fun camera() {
        val f = File(ctx.cacheDir, "camera").apply { mkdirs() }.resolve("page-${System.nanoTime()}.jpg")
        val u = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f); next = f.path
        try { take.launch(u) } catch (_: ActivityNotFoundException) { onFault(HealthWords.MED_NO_CAMERA) }
    }
    val allow = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) camera() else onFault(HealthWords.MED_CAMERA_BLOCKED)
    }
    return {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) camera()
        else allow.launch(Manifest.permission.CAMERA)
    }
}

/**
 * The one Add sheet of a folder: a list of all that can go in, and the forms behind it. With another [initialChoice] than the list it
 * opens at that form, such as from the expenses or a day of a trip. Typed forms work offline and with no model.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FolderAddSheet(
    folderId: Long,
    folderName: String,
    initialChoice: AddChoice = AddChoice.Menu,
    dayPrefill: LocalDate? = null,
    expenseDay: LocalDate? = null,
    timePrefill: String = "",
    titlePrefill: String = "",
    bookingForm: Boolean = false,
    bookingType: String = Leg.TRAIN,
    rows: FolderAddRows = FolderAddRows(emptyList()),
    onClose: () -> Unit,
    onAdded: (message: String, undoEntryId: Long?) -> Unit,
    /** A paper that could not be kept, when the sheet is closed already. */
    onLateFault: (String) -> Unit,
) {
    val ctx = LocalContext.current
    // Of the page, so that a paper still goes in when the sheet is closed before it is read.
    val scope = LocalLifecycleOwner.current.lifecycleScope
    // Told in the sheet, which lies over the line at the foot of the page.
    var fault by rememberSaveable { mutableStateOf("") }
    val onFault = { s: String -> fault = s }
    // [onClose] shuts the sheet that is open, which is a later one once this is gone.
    var gone by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { gone = true } }
    var step by rememberSaveable { mutableStateOf(initialChoice) }
    var busy by remember { mutableStateOf(false) }

    // Camera / photo / file launchers reused across PhotoOrFile and Expense receipt photo.
    var pages by rememberSaveable { mutableStateOf(listOf<String>()) }
    fun addPaper(how: String, from: List<Uri>, name: String = "", after: () -> Unit = {}) {
        if (from.isEmpty()) return
        scope.launch {
            busy = true; fault = ""
            try {
                val err = keepPaper(ctx, folderId, how, from, name)
                after()
                if (err == null) { if (!gone) onClose(); onAdded("Added paper", null) } else if (gone) onLateFault(err) else onFault(err)
            } finally { busy = false }
        }
    }
    val shootPlain = rememberCamera({ pages = pages + it.path }, onFault)
    val scanPaper = rememberPaperScanner(
        onDelivered = { res -> addPaper(FolderMail.CAMERA, ScanPlan.paperInputs(res.pdf, res.pages, FolderPapers.PER_MAIL)) },
        onFallback = shootPlain,
    )
    fun shoot() = scanPaper(ScanPlan.requestForPaper(FolderPapers.PER_MAIL))
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(FolderPapers.PER_MAIL)) { l ->
        addPaper(FolderMail.SHARED, l, if (l.size == 1) fileName(ctx, l[0]) else "")
    }
    val filePick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        u?.let { addPaper(FolderMail.SHARED, listOf(it), fileName(ctx, it)) }
    }

    if (pages.isNotEmpty() && !busy) {
        fun clear() { pages.forEach { File(it).delete() }; pages = emptyList() }
        PickSheet(if (pages.size == 1) "1 page" else "${pages.size} pages", ::clear) {
            PrimaryButton("Put it in", Modifier.fillMaxWidth()) { addPaper(FolderMail.CAMERA, pages.map { Uri.fromFile(File(it)) }, after = ::clear) }
            if (pages.size < FolderPapers.PER_MAIL) OutlineButton("Another page", Modifier.fillMaxWidth()) { shootPlain() }
            OutlineButton("Take the last one again", Modifier.fillMaxWidth()) { File(pages.last()).delete(); pages = pages.dropLast(1); shootPlain() }
        }
        return
    }

    // ModalBottomSheet composes in its own window, which drops the outer density used by the rest of the app.
    val density = LocalDensity.current; val configuration = LocalConfiguration.current
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        CompositionLocalProvider(LocalDensity provides density, LocalConfiguration provides configuration) { Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (fault.isNotEmpty()) Panel(border = C.amber, fill = C.amberBg) { Text(fault, style = T.body, color = C.text, modifier = Told.padding(14.dp)) }
                when (step) {
                    AddChoice.Menu -> {
                        Display("Add to $folderName", 28)
                        if (busy) TaskLine("Putting the paper in") else rows.groups.forEachIndexed { i, group ->
                            if (i > 0) Rule()
                            Column { group.forEach { r ->
                                AddRow(r, rows.notes[r] ?: r.note) {
                                    fault = ""
                                    val way = rows.ways[r]
                                    if (way != null) { onClose(); way() } else when (r) {
                                        FolderAdd.CAMERA -> shoot()
                                        FolderAdd.PHOTOS -> photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                        FolderAdd.FILE -> filePick.launch(arrayOf("*/*"))
                                        FolderAdd.MAIL -> step = AddChoice.Mail
                                        FolderAdd.EVENT -> step = AddChoice.Event
                                        FolderAdd.PLACE -> step = AddChoice.Place
                                        FolderAdd.EXPENSE -> step = AddChoice.Expense
                                        FolderAdd.NOTE -> step = AddChoice.Note
                                        else -> {}
                                    }
                                }
                            } }
                            if (FolderAdd.CAMERA in group) Text(PaperWords.addLine(ctx), style = T.small, color = C.text2)
                        }
                    }
                    AddChoice.Day -> {
                        Display("Add to ${FolderTrip.on(dayPrefill ?: LocalDate.now())}", 28)
                        SheetRow("A place to go", "Planned, with no notice. The time can be open.") { step = AddChoice.Stop }
                        SheetRow("A booking or an appointment", "It is fixed, so a notice comes before it.") { step = AddChoice.Event }
                    }
                    AddChoice.Stop -> StopAddForm(folderId, dayPrefill ?: LocalDate.now()) { msg, id -> onClose(); onAdded(msg, id) }
                    AddChoice.Photo -> {
                        Display("Add a photo or file", 28, caps = false)
                        Text(PaperWords.addLine(ctx), style = T.small, color = C.text2)
                        if (busy) TaskLine("Putting the paper in") else {
                            SheetRow("Camera", "One page after the other") { shoot() }
                            SheetRow("Photos", "Pages that you photographed before") { photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                            SheetRow("File", "A PDF, a picture or a pass, up to ${FolderPapers.MAX_MB} MB") { filePick.launch(arrayOf("*/*")) }
                        }
                    }
                    AddChoice.Mail -> MailAddForm(folderId, onDone = { msg -> onClose(); onAdded(msg, null) }, onFault = onFault)
                    AddChoice.Event -> EventAddForm(folderId, dayPrefill, timePrefill, titlePrefill, bookingForm, bookingType) { msg, id -> onClose(); onAdded(msg, id) }
                    AddChoice.Place -> PlaceAddForm(folderId) { msg, id -> onClose(); onAdded(msg, id) }
                    AddChoice.Expense -> ExpenseAddForm(
                        folderId = folderId,
                        dayPrefill = dayPrefill ?: expenseDay,
                        onReceiptPhoto = { scanPaper(ScanPlan.requestForReceipt(FolderPapers.PER_MAIL)) },
                        onPickPhoto = { photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                        onDone = { msg, id -> onClose(); onAdded(msg, id) },
                    )
                    AddChoice.Note -> NoteAddForm(folderId) { msg, id -> onClose(); onAdded(msg, id) }
                }
                Spacer(Modifier.height(4.dp))
            }
            if (step != AddChoice.Menu && step != AddChoice.Day && !busy) {
                val menu = initialChoice == AddChoice.Menu || initialChoice == AddChoice.Day
                OutlineButton(if (menu) "Back" else "Cancel", Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    fault = ""; if (menu) step = initialChoice else onClose()
                }
            } else {
                Spacer(Modifier.height(8.dp))
            }
        } }
    }
}

private fun icon(r: FolderAdd): ImageVector = when (r) {
    FolderAdd.MAIL -> Ic.Mail; FolderAdd.CAMERA -> Ic.Camera; FolderAdd.PHOTOS -> Ic.Image; FolderAdd.FILE -> Ic.Attach; FolderAdd.FILES -> Ic.Doc
    FolderAdd.STATEMENT, FolderAdd.RECEIPT -> Ic.Bill; FolderAdd.MEDICINE -> Ic.Pill; FolderAdd.DOCTOR -> Ic.Clinic; FolderAdd.PERSON -> Ic.Person
    FolderAdd.WATCH -> Ic.Tag; FolderAdd.IDEA -> Ic.Gift; FolderAdd.EVENT -> Ic.Calendar; FolderAdd.PLACE -> Ic.Place; FolderAdd.EXPENSE -> Ic.Coin; FolderAdd.NOTE -> Ic.Edit
}

@Composable
private fun AddRow(r: FolderAdd, note: String, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().focusRing().clickable(onClickLabel = "choose", role = Role.Button, onClick = onClick).heightIn(min = 52.dp).padding(vertical = 6.dp).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Image(rememberVectorPainter(icon(r)), null, colorFilter = ColorFilter.tint(C.text), modifier = Modifier.size(iconSize(24)))
        Column(Modifier.weight(1f)) { Text(r.label, style = T.bold, color = C.text); Text(note, style = T.small, color = C.text2) }
    }

/** Saves what a form has once, also when **Save** is tapped again before it is done. The sheet closes after it. */
private class SaveOnce(private val scope: CoroutineScope) {
    var on by mutableStateOf(false); private set
    operator fun invoke(work: suspend () -> Unit) { if (!on) { on = true; scope.launch { work() } } }
}
@Composable
private fun rememberSaveOnce(): SaveOnce { val scope = rememberCoroutineScope(); return remember { SaveOnce(scope) } }

@Composable
private fun MailAddForm(folderId: Long, onDone: (String) -> Unit, onFault: (String) -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<Pair<String, Full>>?>(null) }
    val fmt = remember { DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH) }
    fun runSearch() {
        val q = query.trim(); if (q.isEmpty() || searching) return
        scope.launch {
            searching = true
            try {
                val got = withContext(Dispatchers.IO) {
                    val boxes = MailHub.linkedAll(ctx)
                    val pick = MailRoute.readable(boxes, "", "Search mail") { it.read }
                    val fan = Fan.out(pick.use) { l -> l.open().list("all", ImapSearch.build(text = q), 15).map { l.id to it } }
                    fan.got.flatMap { it.second }.sortedByDescending { it.second.header.dateMs }.take(20)
                }
                results = got
            } catch (e: CancellationException) { throw e } catch (e: Exception) { onFault(e.told("The mailbox could not be searched.")) } finally { searching = false }
        }
    }
    Display("Add a mail", 28)
    Field(query, "Sender, subject or booking number", label = "Search mail") { query = it }
    if (searching) TaskLine("Searching your mail") else PrimaryButton("Search", Modifier.fillMaxWidth(), enabled = query.isNotBlank(), onClick = ::runSearch)
    if (adding) TaskLine("Adding mail to folder")
    results?.let { list ->
        if (list.isEmpty()) Text("No mail matched \"${query.trim()}\".", style = T.body, color = C.text2)
        else Panel { Column {
            list.forEachIndexed { i, (account, full) ->
                if (i > 0) Rule()
                val h = full.header
                val day = Instant.ofEpochMilli(h.dateMs).atZone(ZoneId.systemDefault()).format(fmt)
                val who = MailText.header(h.fromName).ifBlank { h.from }
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(MailText.header(h.subject).ifBlank { "No subject" }, style = T.bold, color = C.text)
                        Text("$who, $day", style = T.small, color = C.text2)
                    }
                    OutlineButton("Add", enabled = !adding) {
                        scope.launch {
                            adding = true
                            try {
                                val res = withContext(Dispatchers.IO) { FolderDesk.work(ctx).addMail(folderId, account, full) }
                                FolderDesk.word(ctx, folderId) {}
                                val msg = when (res.status) {
                                    FolderWork.PutStatus.ALREADY -> "Mail is already in this folder"
                                    FolderWork.PutStatus.ADDED -> if (res.threadMails.isEmpty()) "Added 1 mail" else "Added 1 mail and ${res.threadMails.size} earlier in the thread"
                                    FolderWork.PutStatus.MOVED_FROM_WAITS -> "Moved mail into folder"
                                }
                                onDone(msg)
                            } catch (e: CancellationException) { throw e } catch (e: Exception) { onFault(e.told("The mail could not be added.")) } finally { adding = false }
                        }
                    }
                }
            }
        } }
    }
}

@Composable
private fun EventAddForm(folderId: Long, dayPrefill: LocalDate?, timePrefill: String, titlePrefill: String, booking: Boolean, bookingType: String, onDone: (String, Long) -> Unit) {
    val ctx = LocalContext.current; val save = rememberSaveOnce()
    var title by rememberSaveable { mutableStateOf(titlePrefill) }
    var dateStr by rememberSaveable { mutableStateOf((dayPrefill ?: LocalDate.now()).toString()) }
    var timeStr by rememberSaveable { mutableStateOf(timePrefill) }
    var address by rememberSaveable { mutableStateOf("") }
    val pickedDate = FolderCheck.date(dateStr) ?: LocalDate.now()
    Display(if (booking) "Add the booking" else "Add an event", 28)
    Stencil("Title"); Field(title, if (booking) titlePrefill.ifBlank { "Train" } else "Dinner, talk, museum", label = "Title") { title = it.replace("\n", " ") }
    Stencil("Day"); ButtonPair {
        OutlineButton(FolderState.on(pickedDate), spoken = "Day, ${FolderState.on(pickedDate)}") {
            DatePickerDialog(ctx, { _, y, m, d -> dateStr = LocalDate.of(y, m + 1, d).toString() }, pickedDate.year, pickedDate.monthValue - 1, pickedDate.dayOfMonth).show()
        }
        OutlineButton(if (timeStr.isEmpty()) "Add time" else timeStr, spoken = "Time") {
            val cur = FolderCheck.time(timeStr) ?: LocalTime.of(12, 0)
            TimePickerDialog(ctx, { _, h, m -> timeStr = "%02d:%02d".format(h, m) }, cur.hour, cur.minute, true).show()
        }
    }
    if (timeStr.isNotEmpty()) TextAction("No time", C.text2) { timeStr = "" }
    Stencil("Place or address (optional)"); Field(address, "Rua da Rosa 99, Lisbon", label = "Place or address") { address = it.replace("\n", " ") }
    PrimaryButton("Save", Modifier.fillMaxWidth(), enabled = title.isNotBlank() && !save.on) {
        save {
            val v = if (timeStr.isNotEmpty()) "${dateStr}T$timeStr" else dateStr
            val leg = Leg(type = if (booking) bookingType else Leg.OTHER, name = title.trim(), from = Spot(address = address.trim()))
            val added = withContext(Dispatchers.IO) {
                FolderDesk.work(ctx).addTyped(folderId, FolderEntry(folderId = folderId, kind = Leg.KIND, words = title.trim(), value = v, quote = "", source = FolderEntry.ADDED, sourceId = 0L, at = System.currentTimeMillis(), plan = leg.text))
            }
            onDone(if (booking) "Added booking" else "Added event", added.id)
        }
    }
}

/** A place to go to on a day of the trip. It rings for nothing, so its time is only "about". */
@Composable
private fun StopAddForm(folderId: Long, day: LocalDate, onDone: (String, Long) -> Unit) {
    val ctx = LocalContext.current; val save = rememberSaveOnce()
    Display("A place to go", 28)
    Text("Planned for ${FolderTrip.on(day)}, with no notice.", style = T.body, color = C.text)
    StopForm(null, day, null, saving = save.on) { name, address, _, about ->
        save {
            val added = withContext(Dispatchers.IO) { FolderDesk.work(ctx).addTyped(folderId, TripStops.entry(folderId, name.trim(), address.trim(), day, about, System.currentTimeMillis())) }
            onDone("Planned for ${FolderTrip.on(day)}", added.id)
        }
    }
}

/** What the person says of a planned stop: a new one, or [stop] with what it has. [days] are those it can move to; without them the day is not asked. */
@Composable
internal fun StopForm(stop: PlannedStop?, day: LocalDate, days: ClosedRange<LocalDate>?, saving: Boolean = false, onSave: (name: String, address: String, day: LocalDate, about: String) -> Unit) {
    val ctx = LocalContext.current
    var name by rememberSaveable { mutableStateOf(stop?.name.orEmpty()) }
    var address by rememberSaveable { mutableStateOf(stop?.address.orEmpty()) }
    var on by rememberSaveable { mutableStateOf("$day") }
    var about by rememberSaveable { mutableStateOf(stop?.mark?.about.orEmpty()) }
    val picked = LocalDate.parse(on)
    Stencil("Name"); Field(name, "Lighthouse, market, viewpoint", label = "Name") { name = it.replace("\n", " ") }
    Stencil("Address (optional)"); Field(address, "Street, number, town", singleLine = false, label = "Address") { address = it.replace("\n", " ") }
    if (days != null) {
        Stencil("Day"); OutlineButton(FolderTrip.on(picked), Modifier.fillMaxWidth(), spoken = "Day, ${FolderTrip.on(picked)}") {
            fun ms(d: LocalDate) = d.atTime(LocalTime.NOON).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            DatePickerDialog(ctx, { _, y, m, d -> on = LocalDate.of(y, m + 1, d).toString() }, picked.year, picked.monthValue - 1, picked.dayOfMonth).apply { datePicker.minDate = ms(days.start); datePicker.maxDate = ms(days.endInclusive) }.show()
        }
    }
    AboutTime(about) { about = it }
    PrimaryButton("Save", Modifier.fillMaxWidth(), enabled = name.isNotBlank() && !saving) { onSave(name, address, picked, about) }
}

/** The time of a planned stop, which can stay open. */
@Composable
internal fun AboutTime(about: String, onPick: (String) -> Unit) {
    val ctx = LocalContext.current
    Stencil("About what time (optional)")
    OutlineButton(if (about.isEmpty()) "Set a time" else "About $about", Modifier.fillMaxWidth(), spoken = if (about.isEmpty()) "Set a time" else "About $about, change the time") {
        val cur = FolderCheck.time(about) ?: LocalTime.of(12, 0)
        TimePickerDialog(ctx, { _, h, m -> onPick(TripStops.clock(h * 60 + m)) }, cur.hour, cur.minute, true).show()
    }
    if (about.isNotEmpty()) TextAction("No time", C.text2) { onPick("") }
}

@Composable
private fun PlaceAddForm(folderId: Long, onDone: (String, Long) -> Unit) {
    val ctx = LocalContext.current; val save = rememberSaveOnce()
    var name by rememberSaveable { mutableStateOf("") }
    var address by rememberSaveable { mutableStateOf("") }
    Display("Add a place", 28)
    Stencil("Name"); Field(name, "Venue, hotel or office", label = "Name") { name = it.replace("\n", " ") }
    Stencil("Address"); Field(address, "Street, number, city", singleLine = false, label = "Address") { address = it.replace("\n", " ") }
    PrimaryButton("Save", Modifier.fillMaxWidth(), enabled = address.isNotBlank() && !save.on) {
        save {
            val added = withContext(Dispatchers.IO) {
                FolderDesk.work(ctx).addTyped(folderId, FolderEntry(folderId = folderId, kind = "number", label = "address", words = name.trim().ifBlank { "Address" }, value = address.trim(), quote = "", source = FolderEntry.ADDED, sourceId = 0L, at = System.currentTimeMillis()))
            }
            onDone("Added place", added.id)
        }
    }
}

@Composable
private fun ExpenseAddForm(
    folderId: Long,
    dayPrefill: LocalDate?,
    onReceiptPhoto: () -> Unit,
    onPickPhoto: () -> Unit,
    onDone: (String, Long) -> Unit,
) {
    val ctx = LocalContext.current; val save = rememberSaveOnce()
    var merchant by rememberSaveable { mutableStateOf("") }
    var amount by rememberSaveable { mutableStateOf("") }
    var currency by rememberSaveable { mutableStateOf("EUR") }
    var dateStr by rememberSaveable { mutableStateOf((dayPrefill ?: LocalDate.now()).toString()) }
    var paidWith by rememberSaveable { mutableStateOf("") }
    val pickedDate = FolderCheck.date(dateStr) ?: LocalDate.now()
    val parsedAmt = FolderCheck.amount("$amount $currency")
    Display("Add an expense", 28)
    ButtonPair {
        OutlineButton("Take receipt photo", Modifier.heightIn(min = 48.dp), onClick = onReceiptPhoto)
        OutlineButton("Pick photo", Modifier.heightIn(min = 48.dp), onClick = onPickPhoto)
    }
    Rule()
    Stencil("Merchant"); Field(merchant, "Taxi, cafe or hotel", label = "Merchant") { merchant = it.replace("\n", " ") }
    Stencil("Amount"); Field(amount, "18.50", label = "Amount") { amount = it.replace("\n", " ") }
    Stencil("Currency"); Segmented(listOf("EUR", "USD", "CHF", "GBP"), currency) { currency = it }
    Stencil("Day"); OutlineButton(FolderState.on(pickedDate), spoken = "Day, ${FolderState.on(pickedDate)}") {
        DatePickerDialog(ctx, { _, y, m, d -> dateStr = LocalDate.of(y, m + 1, d).toString() }, pickedDate.year, pickedDate.monthValue - 1, pickedDate.dayOfMonth).show()
    }
    Stencil("Paid with (optional)"); Field(paidWith, "Card ending 4417", label = "Paid with") { paidWith = it.replace("\n", " ") }
    PrimaryButton("Save", Modifier.fillMaxWidth(), enabled = parsedAmt != null && merchant.isNotBlank() && !save.on) {
        save {
            val cleanAmt = "${parsedAmt!!.toPlainString()} $currency"
            val info = FolderExpenses.encodeInfo(ExpenseInfo(day = dateStr, merchant = merchant.trim(), paidWith = paidWith.trim()))
            val added = withContext(Dispatchers.IO) {
                FolderDesk.work(ctx).addTyped(folderId, FolderEntry(folderId = folderId, kind = "money", label = "paid", words = merchant.trim(), value = cleanAmt, quote = "", source = FolderEntry.ADDED, sourceId = 0L, at = System.currentTimeMillis(), plan = info))
            }
            onDone("Added expense", added.id)
        }
    }
}

@Composable
private fun NoteAddForm(folderId: Long, onDone: (String, Long) -> Unit) {
    val ctx = LocalContext.current; val save = rememberSaveOnce()
    var words by rememberSaveable { mutableStateOf("") }
    Display("Add a note", 28)
    Stencil("Note"); Field(words, "What happened or what to remember", singleLine = false, label = "Note") { words = it.replace("\n", " ") }
    PrimaryButton("Save", Modifier.fillMaxWidth(), enabled = words.isNotBlank() && !save.on) {
        save {
            val added = withContext(Dispatchers.IO) {
                FolderDesk.work(ctx).addTyped(folderId, FolderEntry(folderId = folderId, kind = "event", words = words.trim(), quote = "", source = FolderEntry.ADDED, sourceId = 0L, at = System.currentTimeMillis()))
            }
            onDone("Added note", added.id)
        }
    }
}
