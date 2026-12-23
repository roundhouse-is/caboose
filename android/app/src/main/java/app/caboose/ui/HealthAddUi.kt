package app.caboose.ui

import android.app.DatePickerDialog
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.caboose.agent.Catalog
import app.caboose.agent.Jobs
import app.caboose.data.ModelJob
import app.caboose.data.Prefs
import app.caboose.folders.*
import app.caboose.scan.PaperServer
import java.io.File
import java.time.LocalDate

/**
 * Whether **Add a medicine** offers to read a picture: the server has a model that reads pictures, as [PaperServer.model] decides, or
 * its model list is not loaded yet, so nothing is hidden for that.
 */
internal fun readsMedicinePictures(ctx: Context): Boolean {
    val s = Prefs.get(ctx).value
    val use = Jobs.use(s, ModelJob.Chat) ?: return false
    if (!use.server.ready) return false
    return Catalog.lists.value[s.pick(ModelJob.Chat).server] == null || PaperServer.model(s) != null
}

/** One medicine of the review, as the person edits it. */
private class MedDraft(e: FolderEntry, today: LocalDate) {
    val entry = e
    val info = HealthOrders.parseInfo(e)
    var name by mutableStateOf(e.value)
    var strength by mutableStateOf(e.words)
    var perDay by mutableStateOf(info.per_day)
    var asNeeded by mutableStateOf(info.as_needed)
    var pack by mutableStateOf(info.pack)
    var prescriber by mutableStateOf(info.prescriber)
    var written by mutableStateOf(info.written)
    var began by mutableStateOf(info.began.ifBlank { today.toString() })
    var out by mutableStateOf(false)
    fun saved(): MedicineInfo = info.copy(per_day = perDay.trim(), as_needed = asNeeded, pack = pack.trim(), prescriber = prescriber.trim(), written = written.trim(), began = began, unsure = emptyMap())
    companion object {
        /** What was typed, for when the lock shuts over the review or the phone is turned. */
        fun kept(e: FolderEntry, today: LocalDate) = listSaver<MedDraft, Any>(
            { d -> listOf(d.name, d.strength, d.perDay, d.asNeeded, d.pack, d.prescriber, d.written, d.began, d.out) },
            { l -> MedDraft(e, today).apply {
                name = l[0] as String; strength = l[1] as String; perDay = l[2] as String; asNeeded = l[3] as Boolean; pack = l[4] as String
                prescriber = l[5] as String; written = l[6] as String; began = l[7] as String; out = l[8] as Boolean
            } })
    }
}

/**
 * **Add a medicine** with a picture: the choice of **Take a photo**, **Choose a picture or file** or **Type it**, the reading, and the
 * review of every medicine found before **Save**. [picked] starts the reading of a picture at once, [reader] reads it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MedicineAddFlow(
    folderId: Long,
    state: FolderState,
    today: LocalDate,
    onType: () -> Unit,
    onClose: () -> Unit,
    onFault: (String) -> Unit,
    onSaved: () -> Unit,
    picked: Uri? = null,
    reader: FolderDesk.MedReader = FolderDesk.medReader,
) {
    val ctx = LocalContext.current
    val reads by FolderDesk.medRead.collectAsState()
    var started by rememberSaveable { mutableStateOf(false) }
    fun read(how: String, u: Uri, name: String) { started = true; FolderDesk.readMedicines(ctx, folderId, how, u, name, reader) }
    LaunchedEffect(picked) { if (picked != null && !started) read(FolderMail.SHARED, picked, fileName(ctx, picked)) }
    val shoot = rememberCamera({ f -> read(FolderMail.CAMERA, Uri.fromFile(f), "") }, onFault)
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> u?.let { read(FolderMail.SHARED, it, fileName(ctx, it)) } }
    val r = reads[folderId]?.takeIf { started }
    fun close() { if (r != null && !r.reading) FolderDesk.medRead.value -= folderId; onClose() }

    if (r == null) {
        PickSheet(HealthWords.ADD_MEDICINE, ::close, caps = false) {
            SheetRow(HealthWords.MED_TAKE_PHOTO, HealthWords.MED_TAKE_PHOTO_NOTE) { shoot() }
            SheetRow(HealthWords.MED_CHOOSE, HealthWords.MED_CHOOSE_NOTE) { choose.launch(arrayOf("image/*", "application/pdf")) }
            SheetRow(HealthWords.MED_TYPE, HealthWords.MED_TYPE_NOTE) { onClose(); onType() }
        }
        return
    }
    val found = remember(state.health, r.paper) {
        if (r.paper == 0L) emptyList() else state.health.filter { it.kind == "medicine" && it.sourceId == r.paper && it.doubt == FolderEntry.AWAITS && !it.gone }.sortedBy { it.id }
    }
    val drafts = found.map { e -> key(e.id) { rememberSaveable(saver = MedDraft.kept(e, today)) { MedDraft(e, today) } } }
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    ModalBottomSheet(onDismissRequest = ::close, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        // The sheet is a window of its own, which drops the density of the rest of the app.
        CompositionLocalProvider(LocalDensity provides density, LocalConfiguration provides configuration) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    when {
                        r.reading -> {
                            Display(HealthWords.MED_READING, 28, caps = false)
                            TaskLine(HealthWords.MED_READING)
                            Text(HealthWords.MED_READING_NOTE, style = T.body, color = C.text2)
                        }
                        r.fault.isNotEmpty() -> {
                            Display(HealthWords.ADD_MEDICINE, 28, caps = false)
                            Text(r.fault, style = T.body, color = C.text)
                        }
                        drafts.isEmpty() -> {
                            Display(HealthWords.ADD_MEDICINE, 28, caps = false)
                            Text(HealthWords.MED_NONE_FOUND, style = T.body, color = C.text)
                        }
                        else -> {
                            Display(HealthWords.MED_REVIEW, 28, caps = false)
                            Text(HealthWords.MED_REVIEW_NOTE, style = T.body, color = C.text2)
                            drafts.forEach { d -> if (!d.out) DraftCard(d, today, many = drafts.size > 1) }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                }
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    val kept = drafts.filter { !it.out }
                    if (!r.reading && r.fault.isEmpty() && drafts.isNotEmpty()) ButtonPair {
                        OutlineButton(HealthWords.CANCEL, Modifier.heightIn(min = 52.dp), onClick = ::close)
                        PrimaryButton(HealthWords.saveMedicines(kept.size), Modifier.heightIn(min = 52.dp), enabled = kept.isNotEmpty() && kept.all { it.name.isNotBlank() }) {
                            val keep = kept.map { Triple(it.entry, it.name.trim() to it.strength.trim(), it.saved()) }; val leave = drafts.filter { it.out }.map { it.entry }
                            FolderDesk.word(ctx, folderId) { w ->
                                keep.forEach { (e, words, info) -> w.saveHealth(folderId, e, HealthOrders.encodeInfo(info), words = words.second, value = words.first) }
                                leave.forEach { w.takeOut(folderId, it.id) }
                            }
                            close(); onSaved()
                        }
                    } else if (r.reading) {
                        OutlineButton(HealthWords.CLOSE, Modifier.fillMaxWidth().heightIn(min = 52.dp), onClick = ::close)
                    } else ButtonPair {
                        OutlineButton(HealthWords.CLOSE, Modifier.heightIn(min = 52.dp), onClick = ::close)
                        PrimaryButton(HealthWords.MED_TYPE, Modifier.heightIn(min = 52.dp)) { close(); onType() }
                    }
                }
            }
        }
    }
}

@Composable
private fun DraftCard(d: MedDraft, today: LocalDate, many: Boolean) {
    val ctx = LocalContext.current
    fun pick(now: String, set: (String) -> Unit) {
        val day = FolderCheck.date(now) ?: today
        DatePickerDialog(ctx, { _, y, m, x -> set(LocalDate.of(y, m + 1, x).toString()) }, day.year, day.monthValue - 1, day.dayOfMonth).show()
    }
    @Composable fun unsure(field: String) = d.info.unsure[field]?.let { Text(HealthWords.medCheck(it), style = T.small, color = C.amberText) }
    Panel {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Stencil(HealthWords.MED_NAME); Field(d.name, "Ramipril", label = HealthWords.MED_NAME) { d.name = it.replace("\n", " ") }
            Stencil(HealthWords.MED_STRENGTH); Field(d.strength, HealthWords.MED_STRENGTH_HINT, label = HealthWords.MED_STRENGTH) { d.strength = it.replace("\n", " ") }
            unsure(HealthPhoto.STRENGTH)
            Stencil(HealthWords.MED_DOSE); Field(d.perDay, HealthWords.MED_DOSE_HINT, label = HealthWords.MED_DOSE) { d.perDay = it.replace("\n", " ") }
            unsure(HealthPhoto.PER_DAY)
            SwitchRow(HealthWords.MED_AS_NEEDED, d.asNeeded) { d.asNeeded = it }
            Stencil(HealthWords.MED_PACK); Field(d.pack, HealthWords.MED_PACK_HINT, label = HealthWords.MED_PACK) { d.pack = it.replace("\n", " ") }
            unsure(HealthPhoto.PACK)
            Stencil(HealthWords.MED_BEGAN)
            val began = FolderCheck.date(d.began)?.let(FolderState::on) ?: today.toString()
            OutlineButton(began, Modifier.fillMaxWidth(), spoken = "${HealthWords.MED_BEGAN}, $began") { pick(d.began) { d.began = it } }
            if (d.info.prescriber.isNotEmpty() || d.prescriber.isNotEmpty()) {
                Stencil(HealthWords.MED_PRESCRIBER); Field(d.prescriber, HealthWords.MED_PRESCRIBER, label = HealthWords.MED_PRESCRIBER) { d.prescriber = it.replace("\n", " ") }
            }
            if (d.info.written.isNotEmpty()) {
                Stencil(HealthWords.MED_WRITTEN)
                val on = FolderCheck.date(d.written)?.let(FolderState::on) ?: d.written
                OutlineButton(on, Modifier.fillMaxWidth(), spoken = "${HealthWords.MED_WRITTEN}, $on") { pick(d.written) { d.written = it } }
            }
            if (many) TextAction(HealthWords.MED_LEAVE_OUT, C.text) { d.out = true }
        }
    }
}
