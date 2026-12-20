package app.caboose.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.caboose.data.Message
import app.caboose.data.Prefs
import app.caboose.folders.*
import app.caboose.mail.MailHub
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val bookDay = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

private fun ownerName(ctx: Context): String = runCatching {
    if (!app.caboose.contacts.ContactsAccess.has(ctx)) return@runCatching ""
    ctx.contentResolver.query(
        ContactsContract.Profile.CONTENT_URI,
        arrayOf(ContactsContract.Profile.DISPLAY_NAME), null, null, null,
    )?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getString(0).orEmpty().trim() else "" } ?: ""
}.getOrDefault("")

private fun canDialBook(ctx: Context, phone: String): Boolean =
    phone.isNotBlank() && Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", phone, null)).resolveActivity(ctx.packageManager) != null

private fun openUrl(ctx: Context, url: String) {
    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BookSheet(
    info: DoctorFind.CandidateInfo,
    region: String,
    referralReason: String,
    referralCode: String,
    hasMailbox: Boolean = false,
    previewSenderAddress: String? = null,
    initialDraftOpen: Boolean = false,
    initialStep: String = "ways",
    initialAddReason: Boolean = false,
    initialTime: String = "",
    onClose: () -> Unit,
    onBooked: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val insurance = info.insurance.trim().ifBlank { if (region.equals("DE", true)) "public" else if (region.equals("GB", true) || region.equals("UK", true)) "nhs" else "" }
    val kindKey = HealthWords.referralKindKey(info.kind)
    val custom = if (kindKey == "other") info.kind.trim() else ""
    var addReason by rememberSaveable(info.name) { mutableStateOf(initialAddReason) }
    var step by rememberSaveable { mutableStateOf(initialStep) }
    var dayStr by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    var timeStr by rememberSaveable { mutableStateOf(initialTime) }
    var drafting by rememberSaveable { mutableStateOf(initialDraftOpen && hasMailbox) }
    var busy by remember { mutableStateOf(false) }
    var statusLine by remember { mutableStateOf("") }
    var faultLine by remember { mutableStateOf("") }
    var copied by remember { mutableStateOf(false) }
    var owner by remember(info.name) { mutableStateOf("") }
    LaunchedEffect(info.name) { owner = withContext(Dispatchers.IO) { ownerName(ctx) } }
    var editedName by rememberSaveable(info.name) { mutableStateOf<String?>(null) }
    val name = editedName ?: owner
    var editingName by rememberSaveable(info.name) { mutableStateOf(false) }
    var nameInput by rememberSaveable(info.name) { mutableStateOf("") }
    val needsName = name.trim().isEmpty()
    val words = remember(region, insurance, kindKey, custom, referralReason, addReason, name) {
        HealthBooking.words(region, insurance, kindKey, custom, name, referralReason, addReason)
    }
    val draft = remember(words, referralCode) { HealthBooking.mailDraft(DoctorFind.mail(info), words) }
    val subjectLine = remember(words) { HealthBooking.mailSubjectLine(words) }
    val draftHasPlaceholder = remember(draft.body) { HealthBooking.hasPlaceholder(draft.body) }
    val phone = DoctorFind.phone(info)
    val mail = DoctorFind.mail(info)
    val hours = DoctorFind.hours(info)
    val openNow = DoctorFind.openNow(info)
    val onlineUrl = DoctorFind.bookingUrl(info, "online")
    val formUrl = DoctorFind.bookingUrl(info, "form")
    val dialable = remember(phone) { canDialBook(ctx, phone) }
    val has116 = HealthBooking.can116117(region, insurance, referralCode)
    val sender = remember(hasMailbox, ctx) {
        if (!hasMailbox || previewSenderAddress != null) null else runCatching { MailHub.linkedAll(ctx).firstOrNull { it.trouble == null } }.getOrNull()
    }
    val senderAddress = previewSenderAddress ?: sender?.address.orEmpty()
    val canSend = previewSenderAddress != null || sender?.store?.value?.send == true
    val canDraft = previewSenderAddress == null && sender?.store?.value?.read == true
    val title = HealthWords.bookTitle(info.name.trim().ifBlank { info.practice.trim() })

    fun sendMail(saveOnly: Boolean) {
        if (busy || previewSenderAddress != null) return
        busy = true; faultLine = ""
        scope.launch {
            try {
                val payload = kotlinx.serialization.json.buildJsonObject {
                    put("to", kotlinx.serialization.json.JsonPrimitive(draft.to))
                    put("subject", kotlinx.serialization.json.JsonPrimitive(draft.subject))
                    put("body", kotlinx.serialization.json.JsonPrimitive(draft.body))
                    if (saveOnly) put("mode", kotlinx.serialization.json.JsonPrimitive("drafts"))
                }
                val tool = if (saveOnly) "email_draft" else "email_send"
                val pinned = withContext(Dispatchers.IO) { app.caboose.mail.MailHub.pin(ctx, tool, payload) }
                withContext(Dispatchers.IO) {
                    if (saveOnly) app.caboose.mail.MailHub.ops(ctx).draft(pinned)
                    else app.caboose.mail.MailHub.ops(ctx).send(pinned)
                }
                statusLine = if (saveOnly) HealthWords.DRAFT_SAVED else HealthWords.MAIL_SENT
                drafting = false
            } catch (ex: Exception) {
                faultLine = ex.message.orEmpty().ifBlank { "That did not work." }
            } finally {
                busy = false
            }
        }
    }

    fun openNameEditor() { nameInput = name; editingName = true }

    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        CompositionLocalProvider(LocalDensity provides density, LocalConfiguration provides configuration) {
            val big = bigText() || Adaptive.bigFont(density.fontScale)
            val bottom: @Composable () -> Unit = {
                when (step) {
                    "when" -> {
                        val picked = FolderCheck.date(dayStr) ?: LocalDate.now()
                        if (big) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                PrimaryButton(HealthWords.SAVE_APPOINTMENT, Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                                    onBooked(HealthBooking.appointmentValue(picked, timeStr))
                                }
                                OutlineButton(HealthWords.START_BACK, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { step = "ways" }
                            }
                        } else ButtonPair {
                            OutlineButton(HealthWords.START_BACK, Modifier.heightIn(min = 52.dp)) { step = "ways" }
                            PrimaryButton(HealthWords.SAVE_APPOINTMENT, Modifier.heightIn(min = 52.dp)) {
                                onBooked(HealthBooking.appointmentValue(picked, timeStr))
                            }
                        }
                    }
                    else -> if (big) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            PrimaryButton(HealthWords.I_BOOKED, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { step = "when" }
                            OutlineButton(HealthWords.CANCEL, Modifier.fillMaxWidth().heightIn(min = 52.dp), onClick = onClose)
                        }
                    } else ButtonPair {
                        OutlineButton(HealthWords.CANCEL, Modifier.heightIn(min = 52.dp), onClick = onClose)
                        PrimaryButton(HealthWords.I_BOOKED, Modifier.heightIn(min = 52.dp)) { step = "when" }
                    }
                }
            }
            Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(if (step == "when") HealthWords.WHEN_APPOINTMENT else title, style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text, modifier = Modifier.semantics { heading() })
                    if (editingName) {
                        Panel { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Stencil(HealthWords.YOUR_NAME)
                            Field(nameInput, HealthWords.YOUR_NAME_HINT, label = HealthWords.YOUR_NAME) { nameInput = it.replace("\n", " ") }
                            Text(HealthWords.NAME_NOTE, style = T.small, color = C.text2)
                            if (big) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                PrimaryButton(HealthWords.SAVE, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = nameInput.isNotBlank()) { editedName = nameInput.trim(); editingName = false }
                                OutlineButton(HealthWords.CANCEL, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { editingName = false }
                            } else ButtonPair {
                                OutlineButton(HealthWords.CANCEL, Modifier.heightIn(min = 48.dp)) { editingName = false }
                                PrimaryButton(HealthWords.SAVE, Modifier.heightIn(min = 48.dp), enabled = nameInput.isNotBlank()) { editedName = nameInput.trim(); editingName = false }
                            }
                        } }
                    }
                    if (step == "when") {
                        val picked = FolderCheck.date(dayStr) ?: LocalDate.now()
                        Stencil(HealthWords.DAY)
                        OutlineButton(picked.format(bookDay), Modifier.heightIn(min = 48.dp), spoken = "${HealthWords.DAY}, ${picked.format(bookDay)}") {
                            DatePickerDialog(ctx, { _, y, m, d -> dayStr = LocalDate.of(y, m + 1, d).toString() }, picked.year, picked.monthValue - 1, picked.dayOfMonth).show()
                        }
                        Stencil(HealthWords.TIME)
                        ButtonPair {
                            OutlineButton(if (timeStr.isEmpty()) HealthWords.ADD_TIME else timeStr, Modifier.heightIn(min = 48.dp), spoken = HealthWords.TIME) {
                                val cur = FolderCheck.time(timeStr) ?: LocalTime.of(9, 0)
                                TimePickerDialog(ctx, { _, h, m -> timeStr = "%02d:%02d".format(h, m) }, cur.hour, cur.minute, true).show()
                            }
                        }
                        if (timeStr.isNotEmpty()) TextAction(HealthWords.NO_TIME, C.text2) { timeStr = "" }
                        if (statusLine.isNotBlank()) Text(statusLine, style = T.small, color = C.text)
                        if (big) { Spacer(Modifier.height(4.dp)); bottom() }
                    } else if (drafting) {
                        Panel { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Stencil("Mail draft")
                            Text("To: ${draft.to.replace("@", "@\u200B")}", style = T.small, color = C.text)
                            Text("Subject: $subjectLine", style = T.bold, color = C.text)
                            Rule()
                            if (words.secondary != null) {
                                Stencil(HealthWords.GERMAN_TO_SEND, color = C.text2)
                                Text(draft.body, style = T.body, color = C.text)
                                Rule()
                                Stencil(HealthWords.ENGLISH_FOR_YOU, color = C.text2)
                                Text(words.secondary, style = T.body, color = C.text)
                            } else {
                                Text(draft.body, style = T.body, color = C.text)
                            }
                            OutlineButton(if (needsName) HealthWords.ADD_NAME else HealthWords.EDIT_NAME, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { openNameEditor() }
                        } }
                        Panel(border = C.amber, fill = C.amberBg) { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Stencil(HealthWords.SEND_THIS_MAIL, color = C.amberText)
                            val who = info.practice.trim().ifBlank { draft.to }
                            val fromText = senderAddress.takeIf { it.isNotBlank() }?.let { "To $who, from ${it.replace("@", "@\u200B")}." } ?: "To $who."
                            Text(fromText, style = T.body, color = C.text)
                            if (draftHasPlaceholder) {
                                Text(HealthWords.NAME_WARNING, style = T.small, color = C.amberText)
                                TextAction(if (needsName) HealthWords.ADD_NAME else HealthWords.EDIT_NAME, C.text) { openNameEditor() }
                            }
                            if (!canSend) Text(HealthWords.MAIL_NO_SENDER, style = T.small, color = C.text2)
                            if (faultLine.isNotBlank()) Text(faultLine, style = T.small, color = C.amberText)
                            if (big) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (canSend) PrimaryButton(HealthWords.SEND, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !busy) { sendMail(saveOnly = false) }
                                    else if (canDraft) PrimaryButton(HealthWords.SAVE_AS_DRAFT, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !busy) { sendMail(saveOnly = true) }
                                    OutlineButton(HealthWords.NOT_NOW, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !busy) { drafting = false }
                                }
                            } else ButtonPair {
                                OutlineButton(HealthWords.NOT_NOW, Modifier.heightIn(min = 48.dp), enabled = !busy) { drafting = false }
                                if (canSend) PrimaryButton(HealthWords.SEND, Modifier.heightIn(min = 48.dp), enabled = !busy) { sendMail(saveOnly = false) }
                                else if (canDraft) PrimaryButton(HealthWords.SAVE_AS_DRAFT, Modifier.heightIn(min = 48.dp), enabled = !busy) { sendMail(saveOnly = true) }
                            }
                        } }
                        Spacer(Modifier.height(8.dp))
                    } else {
                        Panel { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (words.secondary != null) {
                                Stencil(HealthWords.GERMAN_TO_SEND, color = C.text2)
                                Text(words.primary, style = T.bold.copy(fontSize = 18.sp, lineHeight = 25.sp), color = C.text)
                                Rule()
                                Stencil(HealthWords.ENGLISH_FOR_YOU, color = C.text2)
                                Text(words.secondary, style = T.body.copy(fontSize = 18.sp, lineHeight = 25.sp), color = C.text)
                            } else {
                                Text(words.primary, style = T.bold.copy(fontSize = 18.sp, lineHeight = 25.sp), color = C.text)
                            }
                            if (needsName) {
                                Rule()
                                Text(HealthWords.NAME_NOTE, style = T.small, color = C.text2)
                            }
                        } }
                        ButtonPair {
                            OutlineButton(if (copied) HealthWords.COPIED else HealthWords.COPY, Modifier.heightIn(min = 48.dp)) {
                                copyText(ctx, words.copyText())
                                copied = true
                            }
                            if (referralReason.isNotBlank()) OutlineButton(if (addReason) HealthWords.REMOVE_REASON else HealthWords.ADD_REASON, Modifier.heightIn(min = 48.dp)) { addReason = !addReason }
                        }
                        OutlineButton(if (needsName) HealthWords.ADD_NAME else HealthWords.EDIT_NAME, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { openNameEditor() }
                        if (statusLine.isNotBlank()) Text(statusLine, style = T.small, color = C.text)
                        if (faultLine.isNotBlank()) Text(faultLine, style = T.small, color = C.amberText)

                        if (onlineUrl != null) {
                            Rule()
                            Stencil(HealthWords.BOOK_ONLINE)
                            Text(words.online, style = T.body, color = C.text)
                            OutlineButton(HealthWords.OPEN_BOOKING, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { openUrl(ctx, onlineUrl) }
                        }
                        if (phone.isNotBlank()) {
                            Rule()
                            Stencil(HealthWords.BY_PHONE)
                            if (hours.isNotBlank()) Text(hours, style = T.body, color = C.text)
                            if (openNow.isNotBlank()) Text(openNow, style = T.body, color = C.text2)
                            if (dialable) OutlineButton(HealthWords.CALL_PRACTICE, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { dial(ctx, phone) }
                            else Text(phone, style = T.body, color = C.text)
                        }
                        if (mail.isNotBlank()) {
                            Rule()
                            Stencil(HealthWords.BY_MAIL)
                            if (hasMailbox) {
                                OutlineButton(HealthWords.WRITE_TO_PRACTICE, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { drafting = true }
                            }
                            Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { copyText(ctx, mail) }, contentAlignment = Alignment.CenterStart) {
                                Text(mail.replace("@", "@\u200B"), style = T.body.copy(textDecoration = TextDecoration.Underline), color = C.accentText)
                            }
                        }
                        if (formUrl != null) {
                            Rule()
                            Stencil(HealthWords.BOOK_FORM)
                            OutlineButton(HealthWords.OPEN_THE_FORM, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { openUrl(ctx, formUrl) }
                        }
                        if (has116) {
                            Rule()
                            Stencil(HealthWords.TITLE_116117)
                            Text(HealthBooking.groupCode(referralCode), style = T.monoB.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text)
                            Text(HealthWords.BOOK_116117_INFO, style = T.small, color = C.text2)
                            if (big) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlineButton(HealthWords.BOOK_116117, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { openUrl(ctx, "https://www.116117.de/") }
                                    OutlineButton(HealthWords.COPY_CODE, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { copyText(ctx, referralCode.trim()) }
                                }
                            } else ButtonPair {
                                OutlineButton(HealthWords.COPY_CODE, Modifier.heightIn(min = 48.dp)) { copyText(ctx, referralCode.trim()) }
                                OutlineButton(HealthWords.BOOK_116117, Modifier.heightIn(min = 48.dp)) { openUrl(ctx, "https://www.116117.de/") }
                            }
                        }
                        if (big) { Spacer(Modifier.height(4.dp)); bottom() }
                    }
                }
                if (!drafting && !big) {
                    Rule()
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { bottom() }
                }
            }
        }
    }
}

@Composable
internal fun DoctorChatCardRow(m: Message) {
    val state = remember(m.content) { DoctorTool.decode(m.content) }
    val ctx = LocalContext.current
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    var kept by remember(m.id) { mutableStateOf(setOf<String>()) }
    var statusLine by remember(m.id) { mutableStateOf("") }
    var picking by remember { mutableStateOf<Pair<String, DoctorFind.CandidateInfo>?>(null) }
    var bookTarget by remember { mutableStateOf<Pair<Folder, DoctorFind.CandidateInfo>?>(null) }
    val healthFolders by produceState<List<Folder>>(emptyList(), m.id, state.status) {
        value = withContext(Dispatchers.IO) { runCatching { DoctorTool.healthFolders(ctx) }.getOrDefault(emptyList()) }
    }
    fun pickFolder(info: DoctorFind.CandidateInfo, book: Boolean) {
        val folders = healthFolders
        if (folders.isEmpty()) return
        if (folders.size == 1) {
            if (book) bookTarget = folders.first() to info
            else {
                val f = folders.first()
                FolderDesk.word(ctx, f.id) { it.keepDoctor(f.id, info) }
                kept = kept + info.name
                statusLine = ""
            }
        } else picking = (if (book) "book" else "keep") to info
    }
    picking?.let { (what, info) ->
        PickSheet(HealthWords.WHICH_HEALTH, { picking = null }, caps = false) {
            healthFolders.forEach { f ->
                SheetRow(f.shown, "") {
                    picking = null
                    if (what == "book") bookTarget = f to info
                    else {
                        FolderDesk.word(ctx, f.id) { it.keepDoctor(f.id, info) }
                        kept = kept + info.name
                        statusLine = ""
                    }
                }
            }
        }
    }
    bookTarget?.let { (folder, info) ->
        val referral by produceState<FolderEntry?>(null, folder.id) {
            value = withContext(Dispatchers.IO) {
                runCatching { FolderDesk.dao(ctx).entriesOnce(folder.id).firstOrNull { HealthPeople.isReferral(it) && !it.gone } }.getOrNull()
            }
        }
        val hasMailbox by produceState(false, folder.id) {
            value = withContext(Dispatchers.IO) { runCatching { app.caboose.mail.MailHub.linkedAll(ctx).any { it.trouble == null } }.getOrDefault(false) }
        }
        BookSheet(
            info = info,
            region = state.region.ifBlank { HealthOrders.region() },
            referralReason = referral?.words.orEmpty(),
            referralCode = referral?.let { HealthPeople.referralCode(it) }.orEmpty(),
            hasMailbox = hasMailbox,
            onClose = { bookTarget = null },
            onBooked = { value ->
                FolderDesk.word(ctx, folder.id) { it.bookDoctor(folder.id, info, value) }
                statusLine = HealthWords.APPOINTMENT_ADDED
                bookTarget = null
            },
        )
    }
    CompositionLocalProvider(LocalDensity provides density, LocalConfiguration provides configuration) {
        val big = bigText() || Adaptive.bigFont(density.fontScale)
        Column(Modifier.fillMaxWidth().padding(start = gutter()).clip(CardShape).background(C.surface).border(2.dp, C.line, CardShape).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (state.status) {
                DoctorTool.ChatState.PLAN -> {
                    Stencil(HealthWords.FIND_DOCTORS, C.text2)
                    Text(HealthWords.doctorPlanTitle(state.kind, state.place), style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text)
                    Text(DoctorTool.planSummary(state.region, state.insurance, state.languages), style = T.small, color = C.text2)
                    PrimaryButton(HealthWords.START_BUTTON, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { DoctorTool.start(ctx, m.id) }
                    if (statusLine.isNotBlank()) Text(statusLine, style = T.small, color = C.text)
                }
                DoctorTool.ChatState.RUNNING -> {
                    Stencil(HealthWords.FIND_DOCTORS, C.text2)
                    ActiveSearchLine(state.line)
                    OutlineButton(HealthWords.STOP_SEARCH, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { DoctorTool.stop(m.id) }
                }
                DoctorTool.ChatState.NO_RESULTS, DoctorTool.ChatState.FAILED -> {
                    Stencil(HealthWords.FIND_DOCTORS, C.text2)
                    Text(state.message.ifBlank { HealthWords.FINDING_DOCTORS }, style = T.body, color = if (state.status == DoctorTool.ChatState.FAILED) C.amberText else C.text)
                    if (state.status == DoctorTool.ChatState.NO_RESULTS) Text(HealthWords.NO_RESULTS_NEXT, style = T.body, color = C.text2)
                }
                else -> {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Stencil(HealthWords.doctorsFound(state.cards.size), C.text2)
                        Spacer(Modifier.weight(1f))
                    }
                    if (statusLine.isNotBlank()) Text(statusLine, style = T.small, color = C.text)
                    state.cards.forEachIndexed { i, info ->
                        if (i > 0) Rule()
                        val rows = remember(info, i) { DoctorFind.card(info) }
                        val blocked = remember(info) { DoctorFind.isExcluded(info) }
                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Text(rows.who, style = T.bold.copy(fontSize = 18.sp, lineHeight = 24.sp), color = C.text)
                            if (rows.register.isNotBlank()) Text(rows.register, style = T.small, color = C.text2)
                            CardFact(HealthWords.DISTANCE, rows.distance) {
                                if (rows.distance != HealthWords.DISTANCE_UNKNOWN) CardAction(HealthWords.DIRECTIONS) { openMaps(ctx, info) }
                            }
                            CardFact(HealthWords.NEW_PATIENTS, rows.newPatients, flag = rows.rowFlags["new_patients"])
                            CardFact(HealthWords.INSURANCE, rows.insurance, flag = rows.rowFlags["insurance"])
                            CardFact(HealthWords.LANGUAGES, rows.languages, flag = rows.rowFlags["languages"])
                            CardFact(HealthWords.HOW_TO_BOOK, rows.booking, flag = rows.rowFlags["booking"])
                            CardFact(HealthWords.OPEN_HOURS, rows.hours, flag = rows.rowFlags["hours"])
                            Stencil(HealthWords.REVIEWS)
                            if (rows.reviews.firstOrNull() != HealthWords.NO_REVIEWS) Text(HealthWords.PEOPLE_REPORT, style = T.small, color = C.text2)
                            rows.reviews.forEach { Text(it, style = T.body, color = C.text) }
                            rows.themes.forEach { Text(it, style = T.small, color = C.text2) }
                            if (rows.flags.isNotEmpty() || rows.flagsLine != null) {
                                Stencil(HealthWords.RED_FLAGS)
                                if (rows.flags.isEmpty()) rows.flagsLine?.let { Text(it, style = T.body, color = C.text) }
                                else rows.flags.forEach { f ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
                                        Image(rememberVectorPainter(Ic.Warn), null, colorFilter = ColorFilter.tint(C.accentText), modifier = Modifier.padding(top = 3.dp).size(16.dp))
                                        Text(f.title, style = T.bold, color = C.accentText)
                                    }
                                    if (f.detail.isNotBlank()) Text(f.detail, style = T.small, color = C.text2)
                                }
                            }
                            if (info.read.isNotBlank()) runCatching { LocalDate.parse(info.read) }.getOrNull()?.let { d ->
                                Text(HealthWords.readOn(HealthDates.day(d)), style = T.small, color = C.text2)
                            }
                            if (info.name in kept) {
                                Text(HealthWords.KEPT_DOCTOR, style = T.bold, color = C.text)
                                if (blocked) OutlineButton(HealthWords.BOOK, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { pickFolder(info, true) }
                                else PrimaryButton(HealthWords.BOOK, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { pickFolder(info, true) }
                            } else if (big) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (blocked) OutlineButton(HealthWords.BOOK, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { pickFolder(info, true) }
                                    else PrimaryButton(HealthWords.BOOK, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { pickFolder(info, true) }
                                    OutlineButton(HealthWords.KEEP_DOCTOR, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { pickFolder(info, false) }
                                }
                            } else ButtonPair {
                                OutlineButton(HealthWords.KEEP_DOCTOR, Modifier.heightIn(min = 48.dp)) { pickFolder(info, false) }
                                if (blocked) OutlineButton(HealthWords.BOOK, Modifier.heightIn(min = 48.dp)) { pickFolder(info, true) }
                                else PrimaryButton(HealthWords.BOOK, Modifier.heightIn(min = 48.dp)) { pickFolder(info, true) }
                            }
                        }
                    }
                }
            }
        }
    }
}
