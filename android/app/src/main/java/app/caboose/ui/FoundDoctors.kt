package app.caboose.ui

import android.content.Intent
import android.net.Uri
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.caboose.folders.*
import app.caboose.notforme.NotForMe
import app.caboose.place.Spot
import kotlinx.coroutines.launch
import java.time.LocalDate

/** One found doctor of a list: [key] is its entry id in a folder, or its place in a chat card. */
internal class FoundDoctor(val key: Long, val info: DoctorFind.CandidateInfo)

/**
 * Found doctors, folded: one row each, one opened at a time, and the far or unknown ones and those not for the person in last rows.
 * The same in a health folder and in a chat card, see docs/design/not-for-me.md.
 */
@Composable
internal fun FoundDoctorList(
    shown: DoctorFind.Shown<FoundDoctor>,
    origin: Spot?,
    onMyDoctor: (FoundDoctor) -> Unit,
    onBook: (FoundDoctor) -> Unit,
    onNotForMe: (FoundDoctor) -> Unit,
    onSuggestAgain: (NotForMe.Place) -> Unit,
    padding: Dp = 14.dp,
) {
    var open by rememberSaveable { mutableStateOf<Long?>(null) }
    var restOpen by rememberSaveable { mutableStateOf(false) }
    var hiddenOpen by rememberSaveable { mutableStateOf(false) }
    val rows = shown.rows
    val first = shown.fold.shown.map { rows[it] }
    val rest = shown.fold.rest.map { rows[it] }
    val list = if (restOpen) first + rest else first
    list.forEachIndexed { i, d ->
        if (i > 0) Rule()
        if (open == d.key) OpenedDoctor(d, origin, padding, onClose = { open = null }, onMyDoctor = { onMyDoctor(d) }, onBook = { onBook(d) }, onNotForMe = { open = null; onNotForMe(d) })
        else FoldedDoctor(d, origin, padding) { open = d.key }
    }
    if (rest.isNotEmpty() && !restOpen) {
        if (list.isNotEmpty()) Rule()
        LastRow(shown.fold.restLine, padding) { restOpen = true }
    }
    if (shown.hidden.isNotEmpty()) {
        Rule()
        LastRow(NotForMe.hiddenLine(shown.hidden.size), padding, opened = hiddenOpen) { hiddenOpen = !hiddenOpen }
        if (hiddenOpen) shown.hidden.forEach { p ->
            Row(Modifier.fillMaxWidth().padding(start = padding, end = padding - 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(p.name, style = T.body, color = C.text)
                    if (p.address.isNotBlank()) Text(p.address, style = T.small, color = C.text2)
                }
                TextAction(NotForMe.SUGGEST_AGAIN, C.text, "${NotForMe.SUGGEST_AGAIN}: ${p.name}") { onSuggestAgain(p) }
            }
        }
    }
}

@Composable
private fun Chevron(down: Boolean = false) =
    Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text2), modifier = Modifier.size(iconSize(18)).rotate(if (down) 90f else 0f))

@Composable
private fun LastRow(text: String, padding: Dp, opened: Boolean = false, onClick: () -> Unit) =
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).focusRing().clickable(role = Role.Button, onClick = onClick).padding(horizontal = padding, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(text, style = T.body, color = C.text2, modifier = Modifier.weight(1f))
        Chevron(opened)
    }

@Composable
private fun FlagLine(title: String) = Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
    Image(rememberVectorPainter(Ic.Warn), null, colorFilter = ColorFilter.tint(C.accentText), modifier = Modifier.padding(top = 3.dp).size(iconSize(16)))
    Text(title, style = T.bold, color = C.accentText)
}

@Composable
private fun FoldedDoctor(d: FoundDoctor, origin: Spot?, padding: Dp, onOpen: () -> Unit) {
    val f = remember(d.info, origin) { DoctorFind.folded(d.info, origin) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).focusRing().clickable(role = Role.Button, onClickLabel = "Open") { onOpen() }.padding(horizontal = padding, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(f.name, style = T.bold, color = C.text)
            if (f.line.isNotBlank()) Text(f.line, style = T.small, color = C.text2)
            if (f.flag.isNotBlank()) FlagLine(f.flag)
        }
        Chevron()
    }
}

@Composable
private fun OpenedDoctor(d: FoundDoctor, origin: Spot?, padding: Dp, onClose: () -> Unit, onMyDoctor: () -> Unit, onBook: () -> Unit, onNotForMe: () -> Unit) {
    val ctx = LocalContext.current
    val info = d.info
    val rows = remember(info, origin) { DoctorFind.card(info, origin) }
    val km = remember(info, origin) { DoctorFind.km(info, origin) }
    val name = info.name.trim().ifBlank { info.practice.trim() }
    val big = bigText()
    Column(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).focusRing().clickable(role = Role.Button, onClickLabel = "Fold") { onClose() }.padding(start = padding, end = padding, top = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(name, style = T.bold.copy(fontSize = 18.sp, lineHeight = 24.sp), color = C.text, modifier = Modifier.weight(1f))
            Chevron(down = true)
        }
        Column(Modifier.padding(horizontal = padding), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            val kind = DoctorFind.kindLine(info, rows)
            if (kind.isNotBlank()) Text(kind, style = T.small, color = C.text2)
            if (info.address.isNotBlank()) Text(info.address.trim(), style = T.body, color = C.text)
            if (km != null) Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${NotForMe.km(km * 1000.0)} · ", style = T.body, color = C.text)
                CardAction(HealthWords.DIRECTIONS) { openMaps(ctx, info) }
            }
            if (rows.newPatients != HealthWords.NEW_PATIENTS_UNKNOWN) CardFact(HealthWords.NEW_PATIENTS, rows.newPatients, flag = rows.rowFlags["new_patients"])
            val open = DoctorFind.openNow(info).ifBlank { if (rows.hours != HealthWords.HOURS_NOT_FOUND) rows.hours else "" }
            if (open.isNotBlank()) CardFact(HealthWords.OPEN_NOW, open, flag = rows.rowFlags["hours"])
            if (rows.insurance != HealthWords.NOT_STATED) CardFact(HealthWords.INSURANCE, rows.insurance, flag = rows.rowFlags["insurance"])
            if (rows.booking != HealthWords.NOT_STATED) CardFact(HealthWords.HOW_TO_BOOK, rows.booking, flag = rows.rowFlags["booking"])
            if (rows.languages != HealthWords.NOT_STATED) CardFact(HealthWords.LANGUAGES, rows.languages, flag = rows.rowFlags["languages"])
            if (rows.reviews.firstOrNull() != HealthWords.NO_REVIEWS) Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Stencil(HealthWords.REVIEWS, color = C.text2)
                rows.reviews.forEach { Text(it, style = T.body, color = C.text) }
                rows.themes.forEach { Text("${HealthWords.PEOPLE_REPORT}: ${it.replaceFirstChar { c -> c.lowercase() }}", style = T.small, color = C.text2) }
            }
            if (rows.flags.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Stencil(HealthWords.RED_FLAGS, color = C.text2)
                rows.flags.forEach { f ->
                    FlagLine(f.title)
                    if (f.detail.isNotBlank()) Text(f.detail, style = T.small, color = C.text2)
                }
            }
            val notFound = remember(info, rows) { DoctorFind.notFound(info, rows) }
            if (notFound.isNotBlank()) Text(notFound, style = T.small, color = C.text2)
            val blocked = DoctorFind.isExcluded(info)
            val book: @Composable (Modifier) -> Unit = { m ->
                if (blocked) OutlineButton(HealthWords.BOOK, m.heightIn(min = 48.dp), spoken = "${HealthWords.BOOK} $name", onClick = onBook)
                else PrimaryButton(HealthWords.BOOK, m.heightIn(min = 48.dp), spoken = "${HealthWords.BOOK} $name", onClick = onBook)
            }
            Spacer(Modifier.height(2.dp))
            if (big) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                book(Modifier.fillMaxWidth())
                OutlineButton(HealthWords.MY_DOCTOR, Modifier.fillMaxWidth().heightIn(min = 48.dp), spoken = "${HealthWords.MY_DOCTOR}: $name", onClick = onMyDoctor)
            } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton(HealthWords.MY_DOCTOR, Modifier.heightIn(min = 48.dp), spoken = "${HealthWords.MY_DOCTOR}: $name", onClick = onMyDoctor)
                book(Modifier)
            }
            Box(Modifier.offset(x = (-2).dp)) { TextAction(NotForMe.NOT_FOR_ME, C.text, "${NotForMe.NOT_FOR_ME}: $name", onNotForMe) }
        }
    }
}

/** An exact string a person may copy: an address or a number, in a box, copied with a tap. */
@Composable
internal fun CopyBox(text: String) {
    val ctx = LocalContext.current
    Box(
        Modifier.heightIn(min = 32.dp).clip(RoundedCornerShape(6.dp)).background(C.surface2).border(1.dp, C.edge, RoundedCornerShape(6.dp))
            .clickable(role = Role.Button, onClickLabel = app.caboose.ui.Chips.copy(text)) { copyText(ctx, text) }
            .padding(horizontal = 6.dp, vertical = 3.dp),
        contentAlignment = Alignment.CenterStart,
    ) { Text(text, style = T.mono, color = C.text) }
}

/** Your doctors: Your practice first, then one row per kind, each opening its sheet, and Add a doctor. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun YourDoctorsPart(state: FolderState, onPractice: () -> Unit, onDoctor: (FolderEntry) -> Unit, onAdd: () -> Unit) {
    val ctx = LocalContext.current
    val practice = state.health.firstOrNull { it.kind == "person" && it.label == "practice" && !it.gone && it.value.isNotBlank() }
    val own = state.people.filter { HealthPeople.isOwnDoctor(it) }.sortedWith(compareBy({ HealthPeople.parse(it).role != "gp" }, { it.id }))
    Part(HealthWords.YOUR_DOCTORS) {
        var n = 0
        @Composable fun row(label: String, name: String, under: String, address: String, phone: String, site: String, away: String? = null, onClick: () -> Unit) {
            if (n++ > 0) Rule()
            Column(
                Modifier.fillMaxWidth().focusRing().clickable(role = Role.Button, onClickLabel = "Change", onClick = onClick).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Stencil(label, color = C.text2)
                Text(name, style = T.bold, color = C.text)
                if (under.isNotBlank()) Text(under, style = T.body, color = C.text2)
                if (away != null) Text(away, style = T.body, color = C.amberText)
                if (address.isNotBlank() || phone.isNotBlank()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 2.dp)) {
                    if (address.isNotBlank()) CopyBox(address)
                    if (phone.isNotBlank()) CopyBox(phone)
                }
                if (site.isNotBlank()) {
                    val host = NotForMe.host(site)
                    TextAction(host, C.text, "${HealthWords.WEB_PAGE}: $host") {
                        app.caboose.share.ShareFiles.startOrSay(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(if (site.startsWith("http")) site else "https://$site")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), false)
                    }
                }
            }
        }
        if (practice != null) {
            val p = HealthOrders.parsePractice(practice)
            row(HealthWords.YOUR_PRACTICE, practice.value, practice.words, p.address, p.phone, p.site.ifBlank { p.page }, onClick = onPractice)
        }
        val notices = HealthPage.currentNotices(state.health, LocalDate.now())
        own.forEach { e ->
            val i = HealthPeople.parse(e)
            row(HealthPeople.roleLabel(i.role), e.value.ifBlank { e.words }, if (e.value.isBlank()) "" else e.words, i.address, i.phone, i.site, HealthPeople.awayLine(e, notices)) { onDoctor(e) }
        }
        if (n > 0) Rule()
        Box(Modifier.padding(14.dp)) { OutlineButton(HealthWords.ADD_DOCTOR, Modifier.heightIn(min = 48.dp), onClick = onAdd) }
    }
}

/** What the doctor sheet saves. */
internal class DoctorFields(val kind: String, val name: String, val words: String, val address: String, val phone: String, val site: String)

/** Add a doctor, or change one of Your doctors: Paste their details first, then the fields. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DoctorSheet(current: FolderEntry?, onClose: () -> Unit, onTakeOut: (() -> Unit)?, paste: suspend (String) -> HealthPeople.Pasted, onSaved: (DoctorFields) -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val info = remember(current?.id) { current?.let { HealthPeople.parse(it) } ?: HealthPeople.PersonInfo() }
    var kind by rememberSaveable(current?.id) { mutableStateOf(info.role.let { if (it.isBlank()) "" else HealthWords.kindLabel(it) }) }
    var name by rememberSaveable(current?.id) { mutableStateOf(current?.value.orEmpty()) }
    var words by rememberSaveable(current?.id) { mutableStateOf(current?.words.orEmpty()) }
    var address by rememberSaveable(current?.id) { mutableStateOf(info.address) }
    var phone by rememberSaveable(current?.id) { mutableStateOf(info.phone) }
    var site by rememberSaveable(current?.id) { mutableStateOf(info.site) }
    var busy by remember { mutableStateOf(false) }
    var fault by remember { mutableStateOf("") }
    fun pasteNow() {
        if (busy) return
        val clip = ctx.getSystemService(android.content.ClipboardManager::class.java)?.primaryClip
        val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
        if (text.isBlank()) { fault = HealthWords.NOTHING_TO_PASTE; return }
        scope.launch {
            busy = true; fault = ""
            try {
                val p = paste(text)
                if (p == HealthPeople.Pasted()) fault = HealthWords.PASTE_FAILED
                if (p.kind.isNotBlank()) kind = p.kind
                if (p.name.isNotBlank()) name = p.name else if (p.practice.isNotBlank()) name = p.practice
                if (p.practice.isNotBlank() && p.name.isNotBlank()) words = p.practice
                if (p.address.isNotBlank()) address = p.address
                if (p.phone.isNotBlank()) phone = p.phone
                if (p.site.isNotBlank()) site = p.site
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) {
                fault = HealthWords.PASTE_FAILED
            } finally { busy = false }
        }
    }
    // ModalBottomSheet composes in its own window, which drops the outer density used by the rest of the app.
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        CompositionLocalProvider(LocalDensity provides density, LocalConfiguration provides configuration) {
            val big = bigText() || Adaptive.bigFont(density.fontScale)
            val save: () -> Unit = { onSaved(DoctorFields(kind.trim(), name.trim(), words.trim(), address.trim(), phone.trim(), site.trim())) }
            val actions: @Composable () -> Unit = {
                if (big) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton(HealthWords.SAVE, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = name.isNotBlank(), onClick = save)
                    OutlineButton(HealthWords.CANCEL, Modifier.fillMaxWidth().heightIn(min = 52.dp), onClick = onClose)
                } else ButtonPair {
                    OutlineButton(HealthWords.CANCEL, Modifier.heightIn(min = 52.dp), onClick = onClose)
                    PrimaryButton(HealthWords.SAVE, Modifier.heightIn(min = 52.dp), enabled = name.isNotBlank(), onClick = save)
                }
            }
            Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = if (big) 16.dp else 0.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Display(if (current == null) HealthWords.ADD_DOCTOR else HealthWords.EDIT_DOCTOR, 28, caps = false)
                    Column(
                        Modifier.fillMaxWidth().clip(CardShape).background(C.surface2).focusRing(CardShape).clickable(role = Role.Button, enabled = !busy) { pasteNow() }
                            .semantics(mergeDescendants = true) { contentDescription = "${HealthWords.PASTE_DETAILS}. ${HealthWords.PASTE_DETAILS_LINE}" }
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (busy) ActiveSearchLine(HealthWords.PASTE_DETAILS) else Text(HealthWords.PASTE_DETAILS, style = T.bold, color = C.text)
                        Text(HealthWords.PASTE_DETAILS_LINE, style = T.small, color = C.text2)
                    }
                    if (fault.isNotBlank()) Text(fault, style = T.body, color = C.amberText)
                    Stencil(HealthWords.WHAT_THEY_ARE); Field(kind, HealthWords.WHAT_THEY_ARE_HINT, label = HealthWords.WHAT_THEY_ARE) { kind = it.replace("\n", " ") }
                    Stencil(HealthWords.DOCTOR_NAME); Field(name, "Dr Jonas Feld", label = HealthWords.DOCTOR_NAME) { name = it.replace("\n", " ") }
                    Stencil(HealthWords.ADDRESS); Field(address, HealthWords.ADDRESS_HINT, label = HealthWords.ADDRESS) { address = it.replace("\n", ", ") }
                    Stencil(HealthWords.PHONE_NUMBER); Field(phone, "0555 2290 75", label = HealthWords.PHONE_NUMBER) { phone = it.replace("\n", " ") }
                    Stencil(HealthWords.WEB_PAGE); Field(site, HealthWords.WEB_PAGE_HINT, label = HealthWords.WEB_PAGE) { site = it.replace("\n", "").trim() }
                    if (onTakeOut != null) Box(Modifier.offset(x = (-2).dp)) { TextAction(HealthWords.TAKE_OUT_DOCTOR, C.text, "${HealthWords.TAKE_OUT_DOCTOR}: $name", onTakeOut) }
                    if (big) { Spacer(Modifier.height(4.dp)); actions() }
                }
                if (!big) Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { actions() }
            }
        }
    }
}
