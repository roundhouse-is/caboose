package app.caboose.ui

import android.app.DatePickerDialog
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.caboose.data.AppLock
import app.caboose.agent.Catalog
import app.caboose.agent.ExplainChats
import app.caboose.agent.ExplainInfo
import app.caboose.agent.Jobs
import app.caboose.agent.Router
import app.caboose.agent.Tri
import app.caboose.data.ModelJob
import app.caboose.data.Prefs
import app.caboose.data.AppDb
import app.caboose.folders.*
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.ZoneId

/** Whether this phone can offer **Explain this report** on [paper]. */
internal fun canExplain(ctx: Context, paper: FolderMail, files: List<FolderFile>): Boolean {
    val s = Prefs.get(ctx).value
    val use = Jobs.use(s, ModelJob.Chat) ?: return false
    if (use.model.isBlank()) return false
    if (paper.text.isBlank()) {
        val f = files.firstOrNull { it.id == paper.file && paper.file != 0L }
        val picture = f?.mime?.startsWith("image/") == true || paper.subject.substringAfterLast('.', "").lowercase() in setOf("jpg", "jpeg", "png", "webp", "heic")
        if (picture && Router.vision(s.chatModel, Catalog.lists.value[s.of(ModelJob.Chat).id]) == Tri.No) return false
    }
    return true
}

/** The read date from an entry's source paper. */
private fun sourceDay(state: FolderState, e: FolderEntry): LocalDate {
    val m = state.mail(e)
    return (m?.at ?: e.at).let { java.time.Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate() }
}

@Composable
private fun SourceLine(state: FolderState, e: FolderEntry, onOpenPaper: (() -> Unit)? = null) {
    if (e.source == FolderEntry.ADDED || e.source == FolderEntry.SAID) return
    val m = state.mail(e)
    val day = HealthOrders.plainDate(sourceDay(state, e))
    val label = if (m?.isPaper == true) "${HealthWords.MED_SOURCE_PAPER} $day" else "${HealthWords.MED_SOURCE} $day"
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = T.small, color = C.text2)
        if (onOpenPaper != null) TextAction(HealthWords.MED_OPEN_PAPER, C.text, spoken = "${HealthWords.OPEN_ITS_PAPER}") { onOpenPaper() }
    }
}

/** The trips that are still to come, for Your health and not for that of somebody else. */
@Composable
internal fun rememberAway(state: FolderState): List<HealthOrders.Away> {
    val ctx = LocalContext.current; if (state.patient.isNotEmpty()) return emptyList()
    return produceState(emptyList(), state) { AppDb.get(ctx).invalidationTracker.createFlow("folders", "folder_entries").collect { value = PackDesk.away(ctx, app.caboose.agent.TripBuild.today()) } }.value
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MedicinesPart(
    state: FolderState,
    region: String,
    today: LocalDate,
    onAdd: () -> Unit,
    onEdit: (FolderEntry) -> Unit,
    onOrderNow: (FolderEntry) -> Unit,
    onCollected: (FolderEntry) -> Unit,
    onPractice: () -> Unit,
    onLink: (FolderEntry) -> Unit,
    onOpenPaper: (FolderEntry) -> Unit,
    previewRedeemInstalled: Set<String>? = null,
    onMarkFinished: ((FolderEntry) -> Unit)? = null,
    onStopMedicine: ((FolderEntry) -> Unit)? = null,
    onRestart: ((FolderEntry) -> Unit)? = null,
    onRemove: ((FolderEntry) -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val prefs = remember(ctx) { app.caboose.data.Prefs.get(ctx) }
    val settings by prefs.flow.collectAsState()
    val isDE = region.equals("DE", ignoreCase = true)
    var pickRedeemApp by rememberSaveable { mutableStateOf(false) }
    var pastOpen by rememberSaveable { mutableStateOf(false) }
    val redeem = remember(isDE, settings.rxApp, settings.rxAppName, previewRedeemInstalled) {
        if (!isDE) null
        else HealthRedeem.android(
            savedPkg = settings.rxApp,
            savedName = settings.rxAppName,
            isInstalled = { pkg -> previewRedeemInstalled?.contains(pkg) ?: HealthApps.installed(ctx, pkg) },
        )
    }
    if (pickRedeemApp) {
        val apps = remember { HealthApps.launchable(ctx) }
        PickSheet(HealthWords.HOW_YOU_REDEEM, { pickRedeemApp = false }) {
            SheetRow(HealthWords.WITH_YOUR_CARD, "") {
                prefs.update { it.copy(rxApp = "", rxAppName = "") }
                pickRedeemApp = false
            }
            apps.forEach { a ->
                SheetRow(a.name, a.id) {
                    prefs.update { it.copy(rxApp = a.id, rxAppName = a.name) }
                    pickRedeemApp = false
                }
            }
        }
    }
    val keptDiags = state.health.filter { it.kind == "diagnosis" && it.sure && !it.gone }
    val practice = state.health.firstOrNull { it.kind == "person" && it.label == "practice" && !it.gone }
    val closed = HealthOrders.closed(state.health); val trips = rememberAway(state)
    val groups = remember(state.health, region, today, closed, trips) { HealthHub.medicineGroups(state.health, region, today, closed, trips) }
    val zone = ZoneId.systemDefault()

    @Composable
    fun medRow(e: FolderEntry, pastRow: Boolean = false) {
        val info = HealthOrders.parseInfo(e)
        val course = HealthOrders.effectiveCourse(info)
        val isShortOrUnknown = course == HealthOrders.COURSE_SHORT_TERM || course == HealthOrders.COURSE_UNKNOWN
        val repeats = HealthOrders.repeats(info)
        val order = if (!pastRow && repeats) HealthOrders.order(e.value, info, region, closed, trips = trips) else null
        val title = listOf(e.value, e.words).filter { it.isNotBlank() }.joinToString(" ")
        val isLinked = info.links.any { l -> keptDiags.any { it.id == l.diagnosis } }
        val actions = buildList {
            add(MsgAction(HealthWords.EDIT_ITEM) { onEdit(e) })
            if (!pastRow && keptDiags.isNotEmpty() && !isLinked) add(MsgAction(HealthWords.MED_LINK) { onLink(e) })
            if (!pastRow && isDE && order?.turn != null && info.stage == "collect") {
                add(MsgAction(HealthWords.USE_ANOTHER_APP) { pickRedeemApp = true })
            }
            if (e.sourceId > 0L) add(MsgAction(HealthWords.OPEN_PDF) { onOpenPaper(e) })
            if (!pastRow && isShortOrUnknown && onMarkFinished != null) add(MsgAction(HealthWords.MARK_FINISHED) { onMarkFinished(e) })
            if (!pastRow && onStopMedicine != null) add(MsgAction(HealthWords.STOP_MEDICINE) { onStopMedicine(e) })
            if (pastRow && onRestart != null) add(MsgAction(HealthWords.RESTART_MEDICINE) { onRestart(e) })
            if (onRemove != null) add(MsgAction(HealthWords.REMOVE_ENTRY, danger = true) { onRemove(e) })
        }
        WithMenu(actions, "More for $title") { mod ->
            Column(
                mod.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "edit medicine") { onEdit(e) }
                    .semantics(mergeDescendants = true) { contentDescription = HealthOrders.spoken(e, info, region, today, closed, trips) }
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(title, style = T.bold, color = C.text)
                if (pastRow) {
                    val line = HealthOrders.rowLine(e, info, region, today, closed, trips)
                    if (line.isNotBlank()) Text(line, style = T.small, color = C.text2)
                } else if (isShortOrUnknown) {
                    val start = HealthHub.sourceDate(e, state.mail(e), zone)
                    val progress = HealthOrders.shortCourseProgress(info, start, today)
                    val frac = HealthOrders.shortCourseFraction(info, start, today)
                    val dose = HealthOrders.dosePerDay(info)
                    val line = when {
                        course == HealthOrders.COURSE_UNKNOWN -> listOfNotNull(dose.takeIf { it.isNotBlank() }, HealthWords.SET_DURATION_OR_ONGOING).joinToString(" \u00B7 ")
                        else -> listOfNotNull(dose.takeIf { it.isNotBlank() }, progress ?: HealthWords.MED_SHORT_COURSE).joinToString(" \u00B7 ")
                    }
                    Text(line, style = T.small, color = C.text2)
                    if (frac != null) {
                        Box(Modifier.fillMaxWidth().height(4.dp).background(C.surface2)) {
                            Box(Modifier.fillMaxWidth(frac).height(4.dp).background(C.text2))
                        }
                    }
                    if (onMarkFinished != null) {
                        OutlineButton(HealthWords.MARK_FINISHED, Modifier.heightIn(min = 48.dp)) { onMarkFinished(e) }
                    }
                } else {
                    val line = HealthOrders.rowLine(e, info, region, today, closed, trips)
                    if (line.isNotBlank()) {
                        val past = order?.turn?.due?.isBefore(today) == true
                        if (past) {
                            Text(buildAnnotatedString {
                                val marks = listOf("Order by", "Pick up by", "Collect by").map { line.indexOf(it) }.filter { it >= 0 }.minOrNull() ?: 0
                                append(line.substring(0, marks))
                                withStyle(SpanStyle(color = C.accentText, fontWeight = FontWeight.Bold)) { append(line.substring(marks)) }
                            }, style = T.body, color = C.text2)
                        } else Text(line, style = T.body, color = C.text2)
                    }
                    if (info.stage != "collect") order?.turn?.line?.let { Text(it, style = T.small, color = C.text2) }
                }
                if (isLinked) {
                    Text(HealthRead.medicineLinks(e, keptDiags), style = T.small, color = C.text2)
                } else if (!pastRow && keptDiags.isNotEmpty()) {
                    Box(Modifier.offset(x = (-8).dp)) {
                        TextAction(HealthWords.MED_LINK, C.text2, spoken = "${HealthWords.MED_LINK}: $title") { onLink(e) }
                    }
                }
                if (!pastRow && order?.turn != null) {
                    if (info.stage == "collect") {
                        if (isDE && redeem != null) {
                            if (redeem.line.isNotBlank()) Text(redeem.line, style = T.small, color = C.text2)
                            ButtonPair {
                                if (redeem.button != null && redeem.pkg != null) {
                                    OutlineButton(redeem.button, Modifier.heightIn(min = 48.dp)) { HealthRedeem.open(ctx, redeem.pkg) }
                                }
                                OutlineButton(HealthWords.PICKED_UP, Modifier.heightIn(min = 48.dp)) { onCollected(e) }
                            }
                        } else {
                            OutlineButton(HealthWords.PICKED_UP, Modifier.heightIn(min = 48.dp)) { onCollected(e) }
                        }
                    } else OutlineButton(HealthWords.ORDER_NOW, Modifier.heightIn(min = 48.dp)) { onOrderNow(e) }
                }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (groups.activeCount == 0 && groups.past.isEmpty()) {
            Part(HealthWords.MEDICINES) {
                Text(HealthWords.NO_MEDICINES, style = T.body, color = C.text2, modifier = Modifier.padding(14.dp))
                Rule()
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ButtonPair {
                        OutlineButton(HealthWords.ADD_MEDICINE) { onAdd() }
                        if (practice == null) OutlineButton(HealthWords.ADD_PRACTICE) { onPractice() } else Spacer(Modifier)
                    }
                }
            }
            return@Column
        }
        if (groups.ongoing.isNotEmpty()) {
            Part(HealthWords.ONGOING) {
                groups.ongoing.forEachIndexed { i, e ->
                    if (i > 0) Rule()
                    medRow(e)
                }
            }
        }
        if (groups.shortCourses.isNotEmpty()) {
            Part(HealthWords.SHORT_COURSES) {
                groups.shortCourses.forEachIndexed { i, e ->
                    if (i > 0) Rule()
                    medRow(e)
                }
            }
        }
        if (groups.asNeeded.isNotEmpty()) {
            Part(HealthWords.AS_NEEDED_SECTION) {
                groups.asNeeded.forEachIndexed { i, e ->
                    if (i > 0) Rule()
                    medRow(e)
                }
            }
        }
        if (groups.past.isNotEmpty()) {
            Panel {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Button) { pastOpen = !pastOpen }
                        .semantics { stateDescription = if (pastOpen) HealthWords.EXPLAIN_EXPANDED else HealthWords.EXPLAIN_COLLAPSED }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("${HealthWords.PAST_COURSES} (${groups.past.size})", style = T.bold, color = C.text)
                    androidx.compose.foundation.Image(
                        androidx.compose.ui.graphics.vector.rememberVectorPainter(Ic.Chevron),
                        null,
                        colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(C.text2),
                        modifier = Modifier.size(18.dp).let { m -> if (pastOpen) m.rotate(90f) else m },
                    )
                }
                if (pastOpen) {
                    groups.past.forEach { e ->
                        Rule()
                        medRow(e, pastRow = true)
                    }
                }
            }
        }
        Panel {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ButtonPair {
                    OutlineButton(HealthWords.ADD_MEDICINE) { onAdd() }
                    if (practice == null) OutlineButton(HealthWords.ADD_PRACTICE) { onPractice() } else Spacer(Modifier)
                }
            }
        }
    }
}

@Composable
internal fun CheckThesePart(
    state: FolderState,
    region: String,
    onKeep: (FolderEntry) -> Unit,
    onNotRight: (FolderEntry) -> Unit,
    onOpenPaper: (FolderEntry) -> Unit,
) {
    val waiting = state.health.filter { (it.kind == "medicine" || it.kind == "diagnosis") && it.doubt == FolderEntry.AWAITS && !it.confirmed && !it.gone }
    if (waiting.isEmpty()) return
    val keptMeds = state.health.filter { it.kind == "medicine" && it.sure && !it.gone }
    Part(HealthWords.CHECK_THESE) {
        Text(HealthWords.CHECK_LINE, style = T.body, color = C.text2, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
        waiting.forEachIndexed { i, e ->
            if (i > 0) Rule()
            val m = state.mail(e)
            val paper = m?.subject?.ifBlank { null } ?: HealthWords.OPEN_THE_PAPER
            val day = HealthOrders.plainDate(sourceDay(state, e))
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (e.kind == "medicine") {
                    val info = HealthOrders.parseInfo(e)
                    val same = keptMeds.firstOrNull { it.id != e.id && it.value.trim().equals(e.value.trim(), ignoreCase = true) }
                    val head = if (same != null) HealthWords.again(e.value.ifBlank { e.words }, "letter", day)
                    else {
                        val dose = if (info.as_needed) HealthWords.MED_AS_NEEDED_ROW else HealthOrders.dosePerDay(info)
                        listOf(e.value, e.words, dose).filter { it.isNotBlank() }.joinToString(", ").let { if (it.isBlank()) e.quote else it }
                    }
                    Text(head, style = T.bold, color = C.text)
                } else {
                    val d = HealthOrders.parseDiagnosis(e)
                    val cert = HealthRead.certaintyWords(d.certainty)
                    val head = listOf(e.value.ifBlank { e.quote }, d.code, cert).filter { it.isNotBlank() }.joinToString(", ")
                    Text(head, style = T.bold, color = C.text)
                }
                Text(paper, style = T.small, color = C.text2)
                ButtonPair {
                    OutlineButton(HealthWords.NOT_RIGHT) { onNotRight(e) }
                    OutlineButton(HealthWords.OPEN_ITS_PAPER) { onOpenPaper(e) }
                    PrimaryButton(HealthWords.KEEP) { onKeep(e) }
                }
            }
        }
    }
}

@Composable
internal fun DiagnosesPart(
    state: FolderState,
    onOpen: (List<FolderEntry>) -> Unit,
) {
    val rows = HealthRead.diagnoses(state.health)
    val meds = state.health.filter { it.kind == "medicine" && it.sure && !it.gone }
    Part(HealthWords.DIAGNOSES) {
        if (rows.isEmpty()) {
            Text(HealthWords.NO_DIAGNOSES, style = T.body, color = C.text2, modifier = Modifier.padding(14.dp))
        }
        rows.forEachIndexed { i, row ->
            if (i > 0) Rule()
            val linked = meds.filter { e -> HealthOrders.parseInfo(e).links.any { l -> row.entries.any { it.id == l.diagnosis } } }
            Column(
                Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "open diagnosis") { onOpen(row.entries) }
                    .semantics(mergeDescendants = true) { contentDescription = listOf(row.words, row.translation, row.status, row.timeline.orEmpty()).filter { it.isNotBlank() }.joinToString(". ") }
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(row.words, style = T.bold, color = C.text)
                if (row.translation.isNotBlank()) Text("${HealthWords.TRANSLATION} ${row.translation}", style = T.body, color = C.text2)
                if (row.status.isNotBlank()) Text(row.status, style = T.body, color = C.text)
                row.timeline?.let { Text(it, style = T.small, color = C.text2) }
                if (linked.isNotEmpty()) Text("${HealthWords.MEDICINES_FOR} ${linked.joinToString(", ") { it.value.ifBlank { it.words } }}", style = T.small, color = C.text2)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MedicineSheet(
    folderId: Long,
    state: FolderState,
    initial: FolderEntry?,
    region: String,
    today: LocalDate,
    onClose: () -> Unit,
    onSaved: (name: String, strength: String, info: MedicineInfo) -> Unit,
    onLink: (FolderEntry) -> Unit,
    onTakeOut: (FolderEntry) -> Unit,
    onOpenPaper: (FolderEntry) -> Unit,
    onPracticeUpdate: ((PracticeInfo) -> Unit)? = null,
    onMarkFinished: ((FolderEntry) -> Unit)? = null,
    onRestart: ((FolderEntry) -> Unit)? = null,
    onRemove: ((FolderEntry) -> Unit)? = null,
) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val prefs = remember(ctx) { app.caboose.data.Prefs.get(ctx) }
    val settings by prefs.flow.collectAsState()
    val isDE = region.equals("DE", ignoreCase = true)
    var pickRedeemApp by rememberSaveable(initial?.id ?: 0L) { mutableStateOf(false) }
    val info = remember(initial?.id) { initial?.let { HealthOrders.parseInfo(it) } ?: MedicineInfo() }
    val practiceEntry = remember(state) { state.health.firstOrNull { it.kind == "person" && it.label == "practice" && !it.gone } }
    val practiceInfo = remember(practiceEntry?.plan) { practiceEntry?.let { HealthOrders.parsePractice(it) } ?: PracticeInfo() }
    val key = initial?.id ?: 0L
    val initialCourseLabel = remember(key, info) {
        when (HealthOrders.effectiveCourse(info)) {
            HealthOrders.COURSE_SHORT_TERM, HealthOrders.COURSE_UNKNOWN -> HealthWords.MED_SHORT_COURSE
            HealthOrders.COURSE_AS_NEEDED -> HealthWords.MED_AS_NEEDED_ROW
            else -> HealthWords.ONGOING
        }
    }
    var name by rememberSaveable(key) { mutableStateOf(initial?.value.orEmpty()) }
    var strength by rememberSaveable(key) { mutableStateOf(initial?.words.orEmpty()) }
    var courseLabel by rememberSaveable(key) { mutableStateOf(initialCourseLabel) }
    var perDay by rememberSaveable(key) { mutableStateOf(info.per_day) }
    var pack by rememberSaveable(key) { mutableStateOf(info.pack) }
    var durationDays by rememberSaveable(key) { mutableStateOf(info.duration_days) }
    var endDate by rememberSaveable(key) { mutableStateOf(info.end_date) }
    var began by rememberSaveable(key) { mutableStateOf(info.began.ifBlank { today.toString() }) }
    var needs by rememberSaveable(key) { mutableStateOf(info.needs) }
    var left by rememberSaveable(key) { mutableStateOf(info.left) }
    var way by rememberSaveable(key) { mutableStateOf(info.way) }
    var pickWay by rememberSaveable(key) { mutableStateOf(false) }
    var pickApp by rememberSaveable(key) { mutableStateOf(false) }
    val isShort = courseLabel == HealthWords.MED_SHORT_COURSE
    val asNeeded = courseLabel == HealthWords.MED_AS_NEEDED_ROW
    val isOngoing = courseLabel == HealthWords.ONGOING
    val isPast = HealthOrders.isPast(info)
    val sourcePaper = remember(initial?.id, state) { initial?.let { state.mail(it) } }
    val shownWay = HealthOrders.effectiveWay(way, practiceInfo)
    fun pickDate(now: String, set: (String) -> Unit) {
        val d = FolderCheck.date(now) ?: today
        DatePickerDialog(ctx, { _, y, m, x -> set(LocalDate.of(y, m + 1, x).toString()) }, d.year, d.monthValue - 1, d.dayOfMonth).show()
    }
    if (pickWay) {
        val codes = buildList {
            add("phone"); add("form"); add("app"); if (practiceInfo.mail.isNotBlank()) add("mail"); add("in_person")
        }
        PickSheet(HealthWords.HOW_YOU_ORDER, { pickWay = false }) {
            codes.forEach { code ->
                SheetRow(HealthWords.wayLabel(code), if (code == "app" && practiceInfo.appName.isNotBlank()) practiceInfo.appName else "") {
                    way = code
                    pickWay = false
                    if (code == "app") pickApp = true
                }
            }
        }
    }
    if (pickRedeemApp) {
        val apps = remember { HealthApps.launchable(ctx) }
        PickSheet(HealthWords.HOW_YOU_REDEEM, { pickRedeemApp = false }) {
            SheetRow(HealthWords.WITH_YOUR_CARD, "") {
                prefs.update { it.copy(rxApp = "", rxAppName = "") }
                pickRedeemApp = false
            }
            apps.forEach { a ->
                SheetRow(a.name, a.id) {
                    prefs.update { it.copy(rxApp = a.id, rxAppName = a.name) }
                    pickRedeemApp = false
                }
            }
        }
    }
    if (pickApp) {
        val apps = remember { HealthApps.launchable(ctx) }
        PickSheet(HealthWords.PICK_APP, { pickApp = false }) {
            if (apps.isEmpty()) Text(HealthWords.NO_APPS_FOUND, style = T.body, color = C.text2)
            apps.forEach { a ->
                SheetRow(a.name, a.id) {
                    pickApp = false
                    onPracticeUpdate?.invoke(practiceInfo.copy(app = a.id, appName = a.name))
                }
            }
        }
    }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Display(if (initial == null) HealthWords.ADD_MEDICINE else initial.value.ifBlank { HealthWords.MEDICINES }, 28)
                Stencil(HealthWords.MED_NAME); Field(name, "Ramipril", label = HealthWords.MED_NAME) { name = it.replace("\n", " ") }
                Stencil(HealthWords.MED_STRENGTH); Field(strength, HealthWords.MED_STRENGTH_HINT, label = HealthWords.MED_STRENGTH) { strength = it.replace("\n", " ") }
                Stencil(HealthWords.COURSE_TYPE)
                Segmented(listOf(HealthWords.MED_SHORT_COURSE, HealthWords.ONGOING, HealthWords.MED_AS_NEEDED_ROW), courseLabel) { courseLabel = it }
                if (!asNeeded) {
                    Stencil(HealthWords.MED_DOSE); Field(perDay, HealthWords.MED_DOSE_HINT, label = HealthWords.MED_DOSE) { perDay = it.replace("\n", " ") }
                }
                if (isShort) {
                    Stencil(HealthWords.DURATION_DAYS); Field(durationDays, HealthWords.DURATION_DAYS_HINT, label = HealthWords.DURATION_DAYS) { durationDays = it.filter(Char::isDigit) }
                    Stencil(HealthWords.END_DATE)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlineButton(FolderCheck.date(endDate)?.let(HealthOrders::plainDate) ?: HealthWords.PICK_DATE, Modifier.heightIn(min = 48.dp)) { pickDate(endDate) { endDate = it } }
                        if (endDate.isNotBlank()) TextAction(HealthWords.CLEAR_DATE, C.text2) { endDate = "" }
                    }
                }
                if (isOngoing) {
                    Stencil(HealthWords.MED_PACK); Field(pack, HealthWords.MED_PACK_HINT, label = HealthWords.MED_PACK) { pack = it.replace("\n", " ") }
                    Stencil(HealthWords.MED_BEGAN)
                    OutlineButton(FolderCheck.date(began)?.let(FolderState::on) ?: today.toString(), spoken = "${HealthWords.MED_BEGAN}, ${FolderCheck.date(began)?.let(FolderState::on) ?: today}") { pickDate(began) { began = it } }
                    Stencil(HealthWords.MED_NEEDS); Field(needs, HealthWords.MED_NEEDS_HINT, label = HealthWords.MED_NEEDS) { needs = it.replace("\n", " ") }
                    OutlineButton(HealthWords.howYouOrder(HealthWords.wayLabel(shownWay)), Modifier.fillMaxWidth().heightIn(min = 48.dp)) { pickWay = true }
                    if (isDE) {
                        val redeemLabel = remember(settings.rxApp, settings.rxAppName) {
                            HealthRedeem.choiceLabel(settings.rxApp, settings.rxAppName) { HealthApps.installed(ctx, it) }
                        }
                        OutlineButton(HealthWords.howYouRedeem(redeemLabel), Modifier.fillMaxWidth().heightIn(min = 48.dp)) { pickRedeemApp = true }
                    }
                }
                if (initial != null) {
                    if (isOngoing) {
                        Stencil(HealthWords.MED_PILL_COUNT)
                        Field(left, HealthWords.MED_LEFT, label = HealthWords.MED_LEFT) { left = it.replace("\n", " ") }
                    }
                    SourceLine(state, initial) { if (initial.sourceId > 0) onOpenPaper(initial) }
                    if (isPast && onRestart != null) {
                        OutlineButton(HealthWords.RESTART_MEDICINE, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { onClose(); onRestart(initial) }
                    } else if (!isPast && isShort && onMarkFinished != null) {
                        OutlineButton(HealthWords.MARK_FINISHED, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { onClose(); onMarkFinished(initial) }
                    }
                    ButtonPair {
                        OutlineButton(HealthWords.MED_LINK, Modifier.heightIn(min = 52.dp)) { onClose(); onLink(initial) }
                        OutlineButton(if (isPast && onRemove != null) HealthWords.REMOVE_ENTRY else HealthWords.MED_TAKE_OUT, Modifier.heightIn(min = 52.dp)) {
                            onClose()
                            if (isPast && onRemove != null) onRemove(initial) else onTakeOut(initial)
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ButtonPair {
                    OutlineButton(HealthWords.CANCEL, Modifier.heightIn(min = 52.dp), onClick = onClose)
                    PrimaryButton(if (initial == null) HealthWords.SAVE else HealthWords.SAVE_CHANGES, Modifier.heightIn(min = 52.dp), enabled = name.isNotBlank()) {
                        val courseCode = when {
                            asNeeded -> HealthOrders.COURSE_AS_NEEDED
                            isShort -> HealthOrders.COURSE_SHORT_TERM
                            else -> HealthOrders.COURSE_ONGOING
                        }
                        val counted = if (isOngoing && left.isNotBlank()) {
                            if (left != info.left || info.counted.isBlank()) today.toString() else info.counted
                        } else ""
                        val out = info.copy(
                            per_day = if (asNeeded) "" else perDay.trim(),
                            as_needed = asNeeded,
                            course = courseCode,
                            duration_days = if (isShort) durationDays.trim() else "",
                            end_date = if (isShort) endDate.trim() else "",
                            pack = if (isOngoing) pack.trim() else "",
                            began = if (isOngoing) began.trim() else info.began,
                            left = if (isOngoing) left.trim() else "",
                            counted = counted,
                            needs = if (isOngoing) needs.trim() else "",
                            way = if (isOngoing) way else info.way,
                        )
                        onSaved(name.trim(), strength.trim(), out)
                    }
                }
            }
        }
    }
}

@Composable
internal fun PracticePart(
    state: FolderState,
    region: String,
    today: LocalDate,
    onChangePage: () -> Unit,
    onNotRight: (FolderEntry) -> Unit,
    onRemind: (FolderEntry) -> Unit,
) {
    val practice = state.health.firstOrNull { it.kind == "person" && it.label == "practice" && !it.gone } ?: return
    val info = HealthOrders.parsePractice(practice)
    val ctx = LocalContext.current
    val zone = ZoneId.systemDefault()
    val dayFmt = remember { java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.ENGLISH) }
    val failFmt = remember { java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.ENGLISH) }
    val timeFmt = remember { java.time.format.DateTimeFormatter.ofPattern("HH:mm", java.util.Locale.ENGLISH) }
    var pastOpen by rememberSaveable { mutableStateOf(false) }
    val current = remember(state.health, today) { HealthPage.currentNotices(state.health, today) }
    val past = remember(state.health, today) { HealthPage.pastNotices(state.health, today) }
    fun openPage(e: FolderEntry) {
        val page = HealthOrders.parsePractice(state.health.firstOrNull { it.id == practice.id } ?: practice).page
        if (page.isNotBlank()) app.caboose.share.ShareFiles.startOrSay(ctx, Intent(Intent.ACTION_VIEW, android.net.Uri.parse(page)), false)
    }
    // Your doctors shows the practice itself; this part is only for what its page says.
    if (info.checked == 0L && info.fault.isBlank() && current.isEmpty() && past.isEmpty()) return
    Part(HealthWords.PRACTICE_PART) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (info.fault == HealthPage.ROBOTS) {
                Text(HealthWords.ROBOTS_REFUSED, style = T.body, color = C.amberText)
                OutlineButton(HealthWords.CHANGE_THE_PAGE, Modifier.heightIn(min = 48.dp), onClick = onChangePage)
                return@Column
            }
            if (info.fault.isNotBlank()) {
                val day = HealthPage.faultDay(info, zone)?.format(failFmt).orEmpty()
                Text(HealthWords.pageFailLine(day), style = T.body, color = C.amberText)
                TextAction(HealthWords.CHANGE_THE_PAGE, C.text, onClick = onChangePage)
            } else if (info.checked > 0L) {
                val at = java.time.Instant.ofEpochMilli(info.checked).atZone(zone).toLocalTime().format(timeFmt)
                Text(HealthWords.pageReadLine(at), style = T.small, color = C.text2)
            }
        }
        if (info.fault == HealthPage.ROBOTS) return@Part
        current.forEach { e ->
            Rule()
            val n = HealthOrders.parseNotice(e)
            val seen = FolderCheck.date(n.seen)?.format(dayFmt) ?: n.seen
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(HealthPage.noticeTitle(e), style = T.bold, color = C.text)
                Text(HealthWords.noticeSeen(seen), style = T.small, color = C.text2)
                ButtonPair {
                    if (n.kind == "offer") OutlineButton(HealthWords.REMIND_ME) { onRemind(e) }
                    OutlineButton(HealthWords.NOT_RIGHT) { onNotRight(e) }
                    if (info.page.isNotBlank()) OutlineButton(HealthWords.OPEN_THE_PAGE) { openPage(e) } else Spacer(Modifier)
                }
            }
        }
        if (past.isNotEmpty()) {
            Rule()
            Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = if (pastOpen) "Hide past notices" else "Show past notices") { pastOpen = !pastOpen }.padding(14.dp)) {
                Text("${HealthWords.PAST}, ${past.size}", style = T.body, color = C.text)
                if (pastOpen) past.forEach { e ->
                    val n = HealthOrders.parseNotice(e)
                    val seen = FolderCheck.date(n.seen)?.format(dayFmt) ?: n.seen
                    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(HealthPage.noticeTitle(e), style = T.bold, color = C.text)
                        Text(HealthWords.noticeSeen(seen), style = T.small, color = C.text2)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlineButton(HealthWords.NOT_RIGHT) { onNotRight(e) }
                            if (info.page.isNotBlank()) OutlineButton(HealthWords.OPEN_THE_PAGE) { openPage(e) }
                        }
                    }
                }
            }
        }
    }
}

private inline fun <reified T> kept() = Saver<T, String>({ Json.encodeToString(it) }, { Json.decodeFromString<T>(it) })

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PracticeSheet(
    onClose: () -> Unit,
    current: FolderEntry?,
    folderId: Long = 0L,
    onSaved: (String, PracticeInfo) -> Unit,
    canSearch: Boolean = true,
    find: (suspend (String, String?) -> List<HealthRead.PracticeHit>)? = null,
    previewFn: (suspend (HealthRead.PracticeHit) -> HealthPage.Preview)? = null,
    usePage: (suspend (String, String, PracticeInfo, HealthRead.PracticeHit, HealthPage.Preview) -> Unit)? = null,
    seededHits: List<HealthRead.PracticeHit> = emptyList(),
) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val initial = remember(current?.id) { current?.let { HealthOrders.parsePractice(it) } ?: PracticeInfo() }
    var info by rememberSaveable(current?.id, stateSaver = kept<PracticeInfo>()) { mutableStateOf(initial) }
    var name by rememberSaveable(current?.id) { mutableStateOf(current?.value.orEmpty()) }
    var phone by rememberSaveable(current?.id) { mutableStateOf(initial.phone) }
    var address by rememberSaveable(current?.id) { mutableStateOf(initial.address) }
    var pageText by rememberSaveable(current?.id) { mutableStateOf(initial.page) }
    var hits by rememberSaveable(current?.id, seededHits, stateSaver = kept<List<HealthRead.PracticeHit>>()) { mutableStateOf(seededHits) }
    var preview by rememberSaveable(current?.id, stateSaver = kept<HealthPage.Preview?>()) { mutableStateOf<HealthPage.Preview?>(null) }
    var anotherWay by rememberSaveable(current?.id) { mutableStateOf(false) }
    var pickPracticeApp by rememberSaveable(current?.id) { mutableStateOf(false) }
    // The saved practice that the sheet has taken in. The sheet begins anew after an unlock, and what was typed since stays.
    var taken by rememberSaveable(current?.id) { mutableStateOf(current?.plan) }
    var busy by remember { mutableStateOf(false) }
    var fault by remember { mutableStateOf("") }
    if (pickPracticeApp) {
        val apps = remember { HealthApps.launchable(ctx) }
        PickSheet(HealthWords.PICK_APP, { pickPracticeApp = false }) {
            if (apps.isEmpty()) Text(HealthWords.NO_APPS_FOUND, style = T.body, color = C.text2)
            apps.forEach { a ->
                SheetRow(a.name, a.id) {
                    info = info.copy(app = a.id, appName = a.name, ways = listOf("app"))
                    preview = preview?.copy(ways = listOf("app"))
                    pickPracticeApp = false
                    anotherWay = false
                }
            }
        }
    }
    LaunchedEffect(current?.plan) {
        if (current != null && current.plan != taken) {
            taken = current.plan
            val p = HealthOrders.parsePractice(current)
            info = p
            if (phone.isBlank() && p.phone.isNotBlank()) phone = p.phone
            if (p.page.isNotBlank()) pageText = p.page
        }
    }
    fun runSearch() {
        if (name.trim().isEmpty() || busy) return
        scope.launch {
            busy = true; fault = ""
            try {
                val got = find?.invoke(name.trim(), null) ?: FolderDesk.findPractice(ctx, name.trim(), null)
                hits = got
                if (got.isEmpty()) fault = HealthWords.NO_PRACTICES
            } catch (e: Exception) {
                fault = e.message.orEmpty().ifBlank { "The practice could not be found." }
            } finally { busy = false }
        }
    }
    fun pickHit(hit: HealthRead.PracticeHit) {
        if (busy) return
        scope.launch {
            busy = true; fault = ""
            try {
                val got = if (previewFn != null) previewFn(hit) else FolderDesk.previewPractice(ctx, hit)
                preview = got
                anotherWay = false
                hits = emptyList()
            } catch (e: Exception) {
                fault = e.message.orEmpty().ifBlank { "The practice's page could not be read." }
            } finally { busy = false }
        }
    }
    fun confirmPage() {
        val pv = preview ?: return
        if (busy) return
        scope.launch {
            busy = true; fault = ""
            try {
                if (usePage != null) usePage(name.trim(), phone.trim(), info, pv.hit, pv)
                else {
                    FolderDesk.usePracticePage(ctx, folderId, name.trim(), phone.trim(), info, pv.hit, pv)
                    HealthPageRunner.schedule(ctx)
                }
                preview = null
            } catch (e: Exception) {
                fault = e.message.orEmpty().ifBlank { "The practice's page could not be read." }
            } finally { busy = false }
        }
    }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Display(HealthWords.PRACTICE, 28)
                Stencil(HealthWords.PRACTICE_NAME); Field(name, "Praxis Beispiel", label = HealthWords.PRACTICE_NAME) { name = it.replace("\n", " ") }
                if (canSearch) {
                    OutlineButton(HealthWords.FIND_IT, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = name.isNotBlank() && !busy) { runSearch() }
                } else {
                    Stencil(HealthWords.ITS_PAGE); Field(pageText, HealthWords.ITS_PAGE_HINT, label = HealthWords.ITS_PAGE) { pageText = it.replace("\n", " ") }
                }
                if (fault.isNotBlank()) Text(fault, style = T.body, color = C.amberText)
                if (hits.isNotEmpty()) {
                    Panel { Column {
                        hits.forEachIndexed { i, h ->
                            if (i > 0) Rule()
                            Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(h.name, style = T.bold, color = C.text)
                                    if (h.address.isNotBlank()) Text(h.address, style = T.small, color = C.text2)
                                }
                                TextAction(HealthWords.THIS_ONE, C.text, spoken = "${HealthWords.THIS_ONE} ${h.name}") { pickHit(h) }
                            }
                        }
                    } }
                    OutlineButton(HealthWords.NONE_OF_THESE, Modifier.fillMaxWidth(), onClick = { hits = emptyList() })
                }
                val pv = preview
                if (pv != null) {
                    Panel { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Stencil(HealthWords.WOULD_READ_PAGE)
                        Text(pv.title, style = T.bold, color = C.text)
                        Text(pv.page, style = T.mono, color = C.text2)
                        if (pv.wayQuote.isNotBlank() || pv.ways.isNotEmpty()) {
                            Stencil(HealthWords.PRACTICE_PAGE_HOW)
                            if (pv.wayQuote.isNotBlank()) Text(pv.wayQuote, style = T.body, color = C.text)
                            if (pv.ways.isNotEmpty()) Text(pv.ways.joinToString(", ") { HealthWords.wayLabel(it) }, style = T.small, color = C.text2)
                            TextAction(HealthWords.ANOTHER_WAY, C.text, spoken = HealthWords.ANOTHER_WAY) { anotherWay = !anotherWay }
                            if (anotherWay) {
                                val codes = buildList {
                                    add("phone"); add("form"); add("app"); if (pv.mail.isNotBlank()) add("mail"); add("in_person")
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    codes.forEach { code ->
                                        OutlineButton(HealthWords.wayLabel(code), Modifier.fillMaxWidth()) {
                                            preview = pv.copy(ways = listOf(code))
                                            if (code == "app") pickPracticeApp = true else anotherWay = false
                                        }
                                    }
                                }
                            }
                        }
                        ButtonPair {
                            OutlineButton(HealthWords.NOT_THIS_PAGE, Modifier.heightIn(min = 48.dp)) { preview = null; anotherWay = false }
                            PrimaryButton(HealthWords.USE_THIS_PAGE, Modifier.heightIn(min = 48.dp)) { confirmPage() }
                        }
                    } }
                } else if (current != null && info.page.isNotBlank()) {
                    Panel { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Stencil(HealthWords.WOULD_READ_PAGE)
                        Text(info.title.ifBlank { info.page }, style = T.bold, color = C.text)
                        Text(info.page, style = T.mono, color = C.text2)
                        if (info.way_quote.isNotBlank() || info.ways.isNotEmpty()) {
                            Stencil(HealthWords.PRACTICE_PAGE_HOW)
                            if (info.way_quote.isNotBlank()) Text(info.way_quote, style = T.body, color = C.text)
                            if (info.ways.isNotEmpty()) Text(info.ways.joinToString(", ") { HealthWords.wayLabel(it) }, style = T.small, color = C.text2)
                            TextAction(HealthWords.ANOTHER_WAY, C.text, spoken = HealthWords.ANOTHER_WAY) { anotherWay = !anotherWay }
                            if (anotherWay) {
                                val codes = buildList {
                                    add("phone"); add("form"); add("app"); if (info.mail.isNotBlank()) add("mail"); add("in_person")
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    codes.forEach { code ->
                                        OutlineButton(HealthWords.wayLabel(code), Modifier.fillMaxWidth()) {
                                            info = info.copy(ways = listOf(code))
                                            if (code == "app") pickPracticeApp = true else anotherWay = false
                                        }
                                    }
                                }
                            }
                        }
                    } }
                }
                Stencil(HealthWords.PRACTICE_PHONE); Field(phone, "0221 5550100", label = HealthWords.PRACTICE_PHONE) { phone = it.replace("\n", " ") }
                if (info.phoneFromPage) Text(HealthWords.FROM_ITS_WEB_PAGE, style = T.small, color = C.text2)
                Stencil(HealthWords.ADDRESS); Field(address, HealthWords.ADDRESS_HINT, label = HealthWords.ADDRESS) { address = it.replace("\n", ", ") }
            }
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ButtonPair {
                    OutlineButton(HealthWords.CANCEL, Modifier.heightIn(min = 52.dp), onClick = onClose)
                    PrimaryButton(HealthWords.SAVE, Modifier.heightIn(min = 52.dp), enabled = name.isNotBlank() && (canSearch || phone.isNotBlank() || pageText.isNotBlank())) {
                        var next = info.copy(phone = phone.trim(), address = address.trim())
                        if (!canSearch) {
                            val p = pageText.trim().let { if (it.isEmpty()) "" else if (it.startsWith("http://") || it.startsWith("https://")) it else "https://$it" }
                            next = next.copy(page = p, site = if (p == info.page) info.site else "", title = if (p == info.page) info.title else "")
                        }
                        onSaved(name.trim(), next)
                    }
                }
            }
        }
    }
}

private fun canDial(ctx: Context, phone: String): Boolean =
    phone.isNotBlank() && Intent(Intent.ACTION_DIAL, android.net.Uri.fromParts("tel", phone, null)).resolveActivity(ctx.packageManager) != null

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OrderNowSheet(
    e: FolderEntry,
    state: FolderState,
    region: String,
    today: LocalDate,
    hasMailbox: Boolean = false,
    initialDraftOpen: Boolean = false,
    previewSenderAddress: String? = null,
    onClose: () -> Unit,
    onOrdered: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val info = HealthOrders.parseInfo(e)
    val words = HealthOrders.words(e, state.health, region, today)
    val practiceEntry = state.health.firstOrNull { it.kind == "person" && it.label == "practice" && !it.gone }
    val practice = practiceEntry?.let { HealthOrders.parsePractice(it) } ?: PracticeInfo()
    val way = HealthOrders.effectiveWay(info.way, practice)
    val appInstalled = remember(practice.app) { HealthApps.installed(ctx, practice.app) }
    val dialable = remember(practice.phone) { canDial(ctx, practice.phone) }
    val action = HealthOrders.orderMainAction(way, practice, hasMailbox, dialable, appInstalled, isAndroid = true)
    val formUrl = practice.form.ifBlank { practice.page }.trim()
    var drafting by rememberSaveable(e.id) { mutableStateOf(initialDraftOpen && action.way == "mail" && hasMailbox) }
    var busy by remember { mutableStateOf(false) }
    var statusLine by remember { mutableStateOf("") }
    var faultLine by remember { mutableStateOf("") }
    val draft = remember(practice.mail, words.lines) { HealthOrders.mailDraft(practice.mail, words.lines) }
    val sender = remember(hasMailbox, ctx) {
        if (!hasMailbox || previewSenderAddress != null) null else runCatching { app.caboose.mail.MailHub.linkedAll(ctx).firstOrNull { it.trouble == null } }.getOrNull()
    }
    val senderAddress = previewSenderAddress ?: sender?.address.orEmpty()
    val canSend = previewSenderAddress != null || sender?.store?.value?.send == true
    val canDraft = previewSenderAddress == null && sender?.store?.value?.read == true
    fun sendOrderMail(saveOnly: Boolean) {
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
                val pinned = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    app.caboose.mail.MailHub.pin(ctx, tool, payload)
                }
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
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
    val actions: @Composable () -> Unit = {
        val mainLabel = action.button
        ButtonPair {
            OutlineButton(HealthWords.COPY, Modifier.heightIn(min = 52.dp)) {
                copyText(ctx, words.lines.joinToString("\n"))
            }
            if (mainLabel != null) {
                OutlineButton(mainLabel, Modifier.heightIn(min = 52.dp)) {
                    when (action.way) {
                        "phone" -> dial(ctx, practice.phone)
                        "form" -> if (formUrl.isNotBlank()) app.caboose.share.ShareFiles.startOrSay(ctx, Intent(Intent.ACTION_VIEW, android.net.Uri.parse(formUrl)), false)
                        "app" -> if (!HealthApps.open(ctx, practice.app)) app.caboose.share.ShareFiles.tell(ctx, app.caboose.share.ShareFiles.NO_APP)
                        "mail" -> drafting = true
                    }
                }
            }
        }
        ButtonPair {
            OutlineButton(HealthWords.CANCEL, Modifier.heightIn(min = 52.dp), onClick = onClose)
            PrimaryButton(HealthWords.I_ORDERED, Modifier.heightIn(min = 52.dp)) { onOrdered() }
        }
    }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(HealthWords.orderTitle(e.value, state.patient), style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text, modifier = Modifier.semantics { heading() })
                if (drafting && action.way == "mail") {
                    Panel { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Stencil("Mail draft")
                        Text("To: ${app.caboose.mail.MailBuilder.shown(draft.to).replace("@", "@\u200B")}", style = T.small, color = C.text)
                        Text("Subject: ${draft.subject}", style = T.bold, color = C.text)
                        Rule()
                        Text(draft.body, style = T.body, color = C.text)
                    } }
                    Panel(border = C.amber, fill = C.amberBg) { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Stencil(HealthWords.SEND_THIS_MAIL, color = C.amberText)
                        val who = practiceEntry?.value.orEmpty().ifBlank { draft.to }
                        val fromText = senderAddress.takeIf { it.isNotBlank() }?.let { "To $who, from ${it.replace("@", "@\u200B")}." } ?: "To $who."
                        Text(fromText, style = T.body, color = C.text)
                        if (!canSend) Text(HealthWords.MAIL_NO_SENDER, style = T.small, color = C.text2)
                        if (faultLine.isNotBlank()) Text(faultLine, style = T.small, color = C.amberText)
                        ButtonPair {
                            OutlineButton(HealthWords.NOT_NOW, Modifier.heightIn(min = 48.dp), enabled = !busy) { drafting = false }
                            if (canSend) PrimaryButton(HealthWords.SEND, Modifier.heightIn(min = 48.dp), enabled = !busy) { sendOrderMail(saveOnly = false) }
                            else if (canDraft) PrimaryButton(HealthWords.SAVE_AS_DRAFT, Modifier.heightIn(min = 48.dp), enabled = !busy) { sendOrderMail(saveOnly = true) }
                        }
                    } }
                    Spacer(Modifier.height(16.dp))
                } else {
                    if (state.patient.isNotBlank()) {
                        Text(HealthWords.SAY_WHOSE_RX, style = T.body, color = C.text)
                    }
                    if (words.lines.size == 2) {
                        Panel { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Stencil(HealthWords.GERMAN_TO_SEND, color = C.text2)
                            Text(words.lines[0], style = T.bold.copy(fontSize = 18.sp, lineHeight = 25.sp), color = C.text)
                            Rule()
                            Stencil(HealthWords.ENGLISH_FOR_YOU, color = C.text2)
                            Text(words.lines[1], style = T.body.copy(fontSize = 18.sp, lineHeight = 25.sp), color = C.text)
                        } }
                    } else {
                        Text(words.lines.joinToString("\n\n"), style = T.bold.copy(fontSize = 20.sp, lineHeight = 27.sp), color = C.text)
                    }
                    words.card?.let { Text(it, style = T.body, color = C.text2) }
                    when {
                        action.way == "form" && formUrl.isNotBlank() -> {
                            val label = (action.note ?: formUrl).replace("/", "/\u200B")
                            Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) {
                                app.caboose.share.ShareFiles.startOrSay(ctx, Intent(Intent.ACTION_VIEW, android.net.Uri.parse(formUrl)), false)
                            }, contentAlignment = Alignment.CenterStart) {
                                Text(label, style = T.body.copy(textDecoration = TextDecoration.Underline), color = C.accentText)
                            }
                        }
                        action.way == "mail" && practice.mail.isNotBlank() -> {
                            val label = practice.mail.replace("@", "@\u200B")
                            Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) {
                                if (hasMailbox) drafting = true else copyText(ctx, practice.mail)
                            }, contentAlignment = Alignment.CenterStart) {
                                Text(label, style = T.body.copy(textDecoration = TextDecoration.Underline), color = C.accentText)
                            }
                        }
                        action.way == "phone" && practice.phone.isNotBlank() -> {
                            Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) {
                                if (dialable) dial(ctx, practice.phone) else copyText(ctx, practice.phone)
                            }, contentAlignment = Alignment.CenterStart) {
                                Text(practice.phone, style = T.body.copy(textDecoration = TextDecoration.Underline), color = C.accentText)
                            }
                        }
                        action.note != null -> Text(action.note, style = T.body, color = C.text2)
                    }
                    if (statusLine.isNotBlank()) Text(statusLine, style = T.small, color = C.text)
                    if (faultLine.isNotBlank()) Text(faultLine, style = T.small, color = C.amberText)
                    if (bigText()) {
                        Column(Modifier.padding(top = 4.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            actions()
                        }
                    }
                }
            }
            if (!drafting && !bigText()) {
                Rule()
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    actions()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DiagnosisSheet(
    entries: List<FolderEntry>,
    state: FolderState,
    onClose: () -> Unit,
    onChronic: (Boolean) -> Unit,
    onOpenPaper: () -> Unit,
    onExplain: (() -> Unit)?,
    onConvertToFinding: (() -> Unit)? = null,
) {
    val row = remember(entries) { HealthRead.diagnoses(entries.filter { it.kind == "diagnosis" }).firstOrNull() }
        ?: HealthRead.diagnoses(entries).firstOrNull() ?: return
    val chronicBy = row.chronicBy
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Display(row.words, 28)
                if (row.translation.isNotBlank()) Text("${HealthWords.TRANSLATION} ${row.translation}", style = T.body, color = C.text)
                if (row.status.isNotBlank()) Text(row.status, style = T.bold, color = C.text)
                row.timeline?.let { Text(it, style = T.body, color = C.text2) }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Chronic guard parity with iOS: never offer Mark as chronic when the letter already stated it.
                    val hasChronicToggle = chronicBy != "letter"
                    val hasPaper = row.entries.any { state.mail(it) != null }
                    when {
                        hasChronicToggle && hasPaper -> ButtonPair {
                            if (chronicBy == "person") OutlineButton(HealthWords.NOT_CHRONIC) { onClose(); onChronic(false) }
                            else OutlineButton(HealthWords.MARK_CHRONIC) { onClose(); onChronic(true) }
                            OutlineButton(HealthWords.OPEN_ITS_PAPER) { onClose(); onOpenPaper() }
                        }
                        hasChronicToggle -> OutlineButton(
                            if (chronicBy == "person") HealthWords.NOT_CHRONIC else HealthWords.MARK_CHRONIC,
                            Modifier.fillMaxWidth(),
                        ) { onClose(); onChronic(chronicBy != "person") }
                        hasPaper -> OutlineButton(HealthWords.OPEN_ITS_PAPER, Modifier.fillMaxWidth()) { onClose(); onOpenPaper() }
                    }
                    if (onConvertToFinding != null) OutlineButton(HealthWords.MOVE_TO_FINDINGS, Modifier.fillMaxWidth()) { onClose(); onConvertToFinding() }
                    if (onExplain != null) OutlineButton(HealthWords.EXPLAIN_LETTER, Modifier.fillMaxWidth()) { onClose(); onExplain() }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
internal fun LinkMedicineSheet(
    e: FolderEntry,
    state: FolderState,
    today: LocalDate,
    onClose: () -> Unit,
    onPick: (FolderEntry) -> Unit,
) {
    val rows = HealthRead.diagnoses(state.health)
    PickSheet(HealthWords.MED_LINK, onClose) {
        if (rows.isEmpty()) Text(HealthWords.NO_DIAGNOSES, style = T.body, color = C.text2)
        rows.forEach { r -> SheetRow(r.words, r.status) { onClose(); onPick(r.entries.first()) } }
    }
}

@Composable
internal fun CallRow(label: String, number: String?, onCall: (String) -> Unit) {
    if (number == null) {
        Text(label, style = T.body, color = C.text, modifier = Modifier.fillMaxWidth())
        return
    }
    val call = HealthWords.call(number)
    val gap = 8.dp
    if (bigText() || Adaptive.bigFont(LocalDensity.current.fontScale)) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap)) {
            Text(label, style = T.body, color = C.text, modifier = Modifier.fillMaxWidth())
            OutlineButton(call, Modifier.fillMaxWidth()) { onCall(number) }
        }
        return
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val measurer = rememberTextMeasurer()
        val density = LocalDensity.current
        val buttonWidth = measurer.measure(call, T.bold.copy(fontWeight = FontWeight.ExtraBold), density = density).size.width + with(density) { 40.dp.roundToPx() }
        val labelWidth = (constraints.maxWidth - buttonWidth - with(density) { gap.roundToPx() }).coerceAtLeast(1)
        val lines = measurer.measure(label, T.body, constraints = Constraints(maxWidth = labelWidth), density = density).lineCount
        if (lines > 2) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap)) {
                Text(label, style = T.body, color = C.text, modifier = Modifier.fillMaxWidth())
                OutlineButton(call, Modifier.fillMaxWidth()) { onCall(number) }
            }
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(gap)) {
                Text(label, style = T.body, color = C.text, modifier = Modifier.weight(1f))
                OutlineButton(call, Modifier.heightIn(min = 48.dp)) { onCall(number) }
            }
        }
    }
}

@Composable
internal fun ExplainCard(info: ExplainInfo?, region: String, onCall: (String) -> Unit, onOpenReport: (() -> Unit)?) {
    val rows = HealthWords.explainCard(region)
    Panel(border = C.line, fill = C.surface) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(HealthWords.WHOM_TO_CALL, style = T.bold, color = C.text, modifier = Modifier.semantics { heading() })
            rows.forEach { (label, number) -> CallRow(label, number, onCall) }
            Text(HealthWords.EXPLAIN_NOTE, style = T.small, color = C.text2)
            if (onOpenReport != null) OutlineButton(HealthWords.OPEN_THE_REPORT) { onOpenReport() }
        }
    }
}

@Composable
internal fun LockedFolder(title: String = HealthWords.LOCKED_TITLE, onUnlock: () -> Unit, hasScreenLock: Boolean, onSettings: () -> Unit, body: String = HealthWords.LOCKED_BODY) {
    Panel {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = T.bold.copy(fontSize = 20.sp), color = C.text)
            Text(body, style = T.body, color = C.text2)
            if (hasScreenLock) PrimaryButton(HealthWords.UNLOCK, Modifier.fillMaxWidth()) { onUnlock() }
            else {
                Text(HealthWords.SET_LOCK_FIRST, style = T.body, color = C.text)
                OutlineButton(HealthWords.OPEN_SETTINGS, Modifier.fillMaxWidth()) { onSettings() }
            }
        }
    }
}

/** [LockedScreen] of the health folder [f], with its Unlock. */
@Composable
internal fun LockedFolderScreen(f: Folder, chatLine: String? = null, onBack: (() -> Unit)?, backLabel: String = "Back to chats") {
    val ctx = LocalContext.current
    LockedScreen(title = HealthWords.lockedTitle(f.shown), chatLine = chatLine, body = if (chatLine != null) HealthWords.chatBody(f.shown) else HealthWords.LOCKED_BODY, onUnlock = { AppLockUi.unlocked(ctx, true, HealthWords.reason(f.shown)) {} }, hasScreenLock = AppLock.hasScreenLock(ctx),
        onSettings = { runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS)) } }, onBack = onBack, backLabel = backLabel)
}

@Composable
internal fun LockedScreen(
    title: String,
    bar: String = title,
    chatLine: String? = null,
    body: String = if (chatLine != null) HealthWords.LOCKED_CHAT_BODY else HealthWords.LOCKED_BODY,
    onUnlock: () -> Unit,
    hasScreenLock: Boolean,
    onSettings: () -> Unit,
    onBack: (() -> Unit)? = null,
    backLabel: String = "Back to chats",
) {
    Box(Modifier.fillMaxSize().background(C.bg)) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            ScreenBar(bar, calm = true, leading = onBack?.let { go -> { IconBtn(Ic.Back, backLabel, onClick = go) } })
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp)) {
                LockedFolder(title, onUnlock, hasScreenLock, onSettings, body)
                if (chatLine != null) Text(chatLine, style = T.small, color = C.text2, modifier = Modifier.padding(top = 10.dp))
            }
        }
    }
}
