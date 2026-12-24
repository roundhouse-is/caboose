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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import app.caboose.folders.*
import app.caboose.mail.*
import app.caboose.net.told
import app.caboose.scan.ScanPlan
import app.caboose.scan.rememberPaperScanner
import kotlinx.coroutines.CancellationException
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

internal enum class AddChoice { Bill, Menu, Mail, Photo, Event, Place, Expense, Note }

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
 * Unified Add sheet for a folder: mail (when a mailbox is configured), photo/file,
 * event/appointment, place, expense (typed or receipt photo), and note.
 * Typed forms work completely offline with no model.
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
    hasMailbox: Boolean? = null,
    isBills: Boolean = false,
    onCheckStatement: (() -> Unit)? = null,
    onFindMail: (() -> Unit)? = null,
    onClose: () -> Unit,
    onAdded: (message: String, undoEntryId: Long?) -> Unit,
    onFault: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val hasMail = remember(hasMailbox) { hasMailbox ?: MailHub.linkedAll(ctx).any { it.trouble == null } }
    var step by rememberSaveable { mutableStateOf(initialChoice) }
    var busy by remember { mutableStateOf(false) }

    // Camera / photo / file launchers reused across PhotoOrFile and Expense receipt photo.
    var pages by rememberSaveable { mutableStateOf(listOf<String>()) }
    fun addPaper(how: String, from: List<Uri>, name: String = "", after: () -> Unit = {}) {
        if (from.isEmpty()) return
        scope.launch {
            busy = true
            try {
                val err = keepPaper(ctx, folderId, how, from, name)
                after()
                if (err != null) onFault(err) else { onClose(); onAdded("Added paper", null) }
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

    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (step) {
                    AddChoice.Bill -> {
                        Display("Add a bill", 28)
                        if (busy) TaskLine("Putting the paper in") else Panel {
                            GoRow("Scan a paper bill", "With the camera, page after page") { shoot() }; Rule()
                            GoRow("Photo", "One you took before") { photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }; Rule()
                            GoRow("File", "A PDF or a picture") { filePick.launch(arrayOf("*/*")) }
                            if (hasMail && onFindMail != null) { Rule(); GoRow("A mail", "One that Caboose missed") { onClose(); onFindMail() } }
                        }
                        Text(PaperWords.addLine(ctx), style = T.small, color = C.text2)
                    }
                    AddChoice.Menu -> {
                        Display("Add to $folderName", 28)
                        if (hasMail) SheetRow("A mail", "Search your mailbox and add a thread") { step = AddChoice.Mail }
                        if (isBills && onCheckStatement != null) SheetRow("A bank statement", "Read once to mark bills paid; not kept") { onClose(); onCheckStatement() }
                        SheetRow("A photo or file", "Camera, photos, PDF, ticket or receipt") { step = AddChoice.Photo }
                        SheetRow("An event or appointment", "Add a meeting, dinner or time to a day") { step = AddChoice.Event }
                        SheetRow("A place", "Save a venue, address or landmark") { step = AddChoice.Place }
                        SheetRow("An expense", "Type an amount or take a receipt photo") { step = AddChoice.Expense }
                        SheetRow("A note", "Write down what happened or what to remember") { step = AddChoice.Note }
                    }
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
            if (step != AddChoice.Menu && step != AddChoice.Bill && !busy) {
                OutlineButton(if (initialChoice == AddChoice.Menu) "Back" else "Cancel", Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    if (initialChoice == AddChoice.Menu) step = AddChoice.Menu else onClose()
                }
            } else {
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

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
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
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
    PrimaryButton("Save", Modifier.fillMaxWidth(), enabled = title.isNotBlank()) {
        scope.launch {
            val v = if (timeStr.isNotEmpty()) "${dateStr}T$timeStr" else dateStr
            val leg = Leg(type = if (booking) bookingType else Leg.OTHER, name = title.trim(), from = Spot(address = address.trim()))
            val added = withContext(Dispatchers.IO) {
                FolderDesk.work(ctx).addTyped(folderId, FolderEntry(folderId = folderId, kind = Leg.KIND, words = title.trim(), value = v, quote = "", source = FolderEntry.ADDED, sourceId = 0L, at = System.currentTimeMillis(), plan = leg.text))
            }
            onDone(if (booking) "Added booking" else "Added event", added.id)
        }
    }
}

@Composable
private fun PlaceAddForm(folderId: Long, onDone: (String, Long) -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var name by rememberSaveable { mutableStateOf("") }
    var address by rememberSaveable { mutableStateOf("") }
    Display("Add a place", 28)
    Stencil("Name"); Field(name, "Venue, hotel or office", label = "Name") { name = it.replace("\n", " ") }
    Stencil("Address"); Field(address, "Street, number, city", singleLine = false, label = "Address") { address = it.replace("\n", " ") }
    PrimaryButton("Save", Modifier.fillMaxWidth(), enabled = address.isNotBlank()) {
        scope.launch {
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
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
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
    PrimaryButton("Save", Modifier.fillMaxWidth(), enabled = parsedAmt != null && merchant.isNotBlank()) {
        scope.launch {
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
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var words by rememberSaveable { mutableStateOf("") }
    Display("Add a note", 28)
    Stencil("Note"); Field(words, "What happened or what to remember", singleLine = false, label = "Note") { words = it.replace("\n", " ") }
    PrimaryButton("Save", Modifier.fillMaxWidth(), enabled = words.isNotBlank()) {
        scope.launch {
            val added = withContext(Dispatchers.IO) {
                FolderDesk.work(ctx).addTyped(folderId, FolderEntry(folderId = folderId, kind = "event", words = words.trim(), quote = "", source = FolderEntry.ADDED, sourceId = 0L, at = System.currentTimeMillis()))
            }
            onDone("Added note", added.id)
        }
    }
}
