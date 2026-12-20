package app.caboose.ui

import android.content.Context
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
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.caboose.data.PersonLanguage
import app.caboose.data.Prefs
import app.caboose.folders.*
import app.caboose.place.Position
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private fun dayOf(e: FolderEntry): LocalDate = java.time.Instant.ofEpochMilli(e.at).atZone(ZoneId.systemDefault()).toLocalDate()

internal fun openMaps(ctx: Context, info: DoctorFind.CandidateInfo) {
    val q = if (info.lat != null && info.lon != null) "${info.lat},${info.lon}" else info.address
    if (q.isBlank()) return
    val uri = Uri.parse("geo:0,0?q=" + Uri.encode(q))
    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
}

@Composable
internal fun CardFact(label: String, value: String, flag: DoctorFind.Flag? = null, action: (@Composable () -> Unit)? = null) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Stencil(label, color = C.text2)
        if (flag != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
                Image(rememberVectorPainter(Ic.Warn), null, colorFilter = ColorFilter.tint(C.accentText), modifier = Modifier.padding(top = 3.dp).size(16.dp))
                Text(value, style = T.bold, color = C.accentText)
            }
            if (flag.detail.isNotBlank()) Text(flag.detail, style = T.small, color = C.text2)
        } else {
            Text(value, style = T.body, color = C.text)
        }
        action?.invoke()
    }
}

@Composable
internal fun CardAction(label: String, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).focusRing()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(end = 8.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(label, style = T.bold.copy(fontWeight = FontWeight.ExtraBold, fontSize = 14.sp), color = C.accentText)
    }
}

@Composable
internal fun ActiveSearchLine(raw: String) {
    val base = raw.ifBlank { HealthWords.FINDING_DOCTORS }
    val text = if (base.endsWith("...") || base.endsWith(".")) base else "$base..."
    Row(
        Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 3.dp, color = C.text2, trackColor = C.line)
        Text(text, style = T.body, color = C.text)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PeoplePart(
    state: FolderState,
    region: String,
    today: LocalDate,
    canSearch: Boolean,
    findStatus: DoctorDesk.Status?,
    onAddPerson: () -> Unit,
    onRole: (FolderEntry) -> Unit,
    onFind: (String) -> Unit,
    onKeep: (FolderEntry) -> Unit,
    onBook: (FolderEntry) -> Unit,
    onSearchFurther: (Boolean) -> Unit,
    onStopSearch: () -> Unit,
    onSetPractice: () -> Unit,
) {
    val ctx = LocalContext.current
    fun personRank(e: FolderEntry): Int {
        val info = HealthPeople.parse(e)
        return when {
            info.role == "gp" -> 0
            info.role == "preferred" -> 1
            HealthPeople.isReferral(e) -> 2
            info.role == "pharmacy" -> 4
            else -> 3
        }
    }
    val people = state.people.filter { HealthPeople.isPersonRow(it) && it.sure }.sortedWith(compareBy({ personRank(it) }, { it.id }))
    val candidates = state.health.filter { it.kind == "candidate" && !it.gone }
    val running = findStatus?.running == true
    var sort by rememberSaveable { mutableStateOf("near") }
    Part(HealthWords.PEOPLE) {
        if (people.isEmpty() && candidates.isEmpty()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (running) ActiveSearchLine(findStatus.line)
                else if (findStatus?.fault?.isNotBlank() == true) Text(findStatus.fault, style = T.body, color = C.amberText)
                else if (!findStatus?.noResults.isNullOrBlank()) {
                    Text(findStatus.noResults, style = T.body, color = C.text)
                    ButtonPair {
                        OutlineButton(HealthWords.SEARCH_FURTHER, Modifier.heightIn(min = 48.dp)) { onSearchFurther(false) }
                        OutlineButton(HealthWords.ANY_INSURANCE, Modifier.heightIn(min = 48.dp)) { onSearchFurther(true) }
                    }
                    Rule()
                }
                ButtonPair {
                    OutlineButton(HealthWords.ADD_PERSON, Modifier.heightIn(min = 48.dp)) { onAddPerson() }
                    if (running) OutlineButton(HealthWords.STOP_SEARCH, Modifier.heightIn(min = 48.dp)) { onStopSearch() }
                    else if (canSearch) PrimaryButton(HealthWords.FIND_A_DOCTOR, Modifier.heightIn(min = 48.dp)) { onFind("") }
                }
            }
            return@Part
        }

        people.forEachIndexed { i, e ->
            if (i > 0) Rule()
            val info = remember(e.id, e.plan) { HealthPeople.parse(e) }
            val ref = HealthPeople.isReferral(e)
            val role = HealthPeople.roleLabel(info.role)
            val sourceLine = when {
                e.source == FolderEntry.ADDED || e.source == FolderEntry.SAID -> HealthWords.ADDED_BY_YOU
                else -> HealthWords.fromLetter(HealthDates.day(java.time.Instant.ofEpochMilli(state.mail(e)?.at ?: e.at).atZone(ZoneId.systemDefault()).toLocalDate()))
            }
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(e.value.ifBlank { e.words }, style = T.bold, color = C.text)
                if (e.words.isNotBlank()) Text(e.words, style = T.body, color = C.text)
                Text(sourceLine, style = T.small, color = C.text2)
                val placeShown = HealthPeople.placeLine(e.words, info.place)
                if (placeShown.isNotBlank()) Text(placeShown, style = T.small, color = C.text2)
                if (info.phone.isNotBlank()) Text(info.phone, style = T.small, color = C.text2)
                if (!ref && role == HealthWords.ROLE_PREFERRED) {
                    HealthPeople.awayLine(e, state.health)?.let { Text(it, style = T.body, color = C.amberText) }
                }
                if (ref) {
                    if (canSearch) OutlineButton(HealthWords.findKind(e.value), Modifier.heightIn(min = 48.dp)) { onFind(e.value) }
                } else {
                    OutlineButton(role.ifBlank { HealthWords.SET_ROLE }, Modifier.heightIn(min = 48.dp)) { onRole(e) }
                }
            }
        }

        if (running) {
            Rule()
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ActiveSearchLine(findStatus.line)
            }
        } else if (findStatus?.fault?.isNotBlank() == true) {
            Rule()
            Text(findStatus.fault, style = T.body, color = C.amberText, modifier = Modifier.padding(14.dp))
        }

        if (candidates.isNotEmpty()) {
            if (people.isNotEmpty()) Rule()
            Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Section(HealthWords.doctorsFound(candidates.size))
                if (candidates.size > 1) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Chip(HealthWords.SORT_NEAREST, sort == "near", onClick = { sort = "near" })
                        Chip(HealthWords.SORT_SOONEST, sort == "soon", onClick = { sort = "soon" })
                    }
                }
            }
            val parsed = candidates.map { it to DoctorFind.decodeCandidate(it.plan) }
            val ordered = if (sort == "soon") {
                val sorted = DoctorFind.sortSoonest(parsed.map { it.second })
                parsed.sortedBy { c -> sorted.indexOfFirst { it.name == c.second.name && it.address == c.second.address } }
            } else {
                val origin = remember { runCatching { Position.last(ctx, false)?.spot }.getOrNull() }
                val sorted = DoctorFind.sortNearest(parsed.map { it.second }, origin)
                parsed.sortedBy { c -> sorted.indexOfFirst { it.name == c.second.name && it.address == c.second.address } }
            }
            ordered.forEachIndexed { i, (e, info) ->
                if (i > 0) Rule()
                val rows = remember(e.id, e.plan, info) { DoctorFind.card(info) }
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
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
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Stencil(HealthWords.REVIEWS)
                        if (rows.reviews.firstOrNull() != HealthWords.NO_REVIEWS) Text(HealthWords.PEOPLE_REPORT, style = T.small, color = C.text2)
                        rows.reviews.forEach { Text(it, style = T.body, color = C.text) }
                        rows.themes.forEach { Text(it, style = T.small, color = C.text2) }
                    }
                    if (rows.flags.isNotEmpty() || rows.flagsLine != null) {
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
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
                    }
                    if (rows.notKnown.isNotBlank()) Text(rows.notKnown, style = T.body, color = C.text2)
                    if (info.read.isNotBlank()) runCatching { LocalDate.parse(info.read) }.getOrNull()?.let { d ->
                        Text(HealthWords.readOn(HealthDates.day(d)), style = T.small, color = C.text2)
                    }
                    val blocked = DoctorFind.isExcluded(info)
                    if (e.mine) {
                        Text(HealthWords.KEPT_DOCTOR, style = T.bold, color = C.text)
                        if (blocked) OutlineButton(HealthWords.BOOK, Modifier.fillMaxWidth().heightIn(min = 48.dp), spoken = "${HealthWords.BOOK} ${info.name}") { onBook(e) }
                        else PrimaryButton(HealthWords.BOOK, Modifier.fillMaxWidth().heightIn(min = 48.dp), spoken = "${HealthWords.BOOK} ${info.name}") { onBook(e) }
                    } else if (bigText()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (blocked) OutlineButton(HealthWords.BOOK, Modifier.fillMaxWidth().heightIn(min = 48.dp), spoken = "${HealthWords.BOOK} ${info.name}") { onBook(e) }
                            else PrimaryButton(HealthWords.BOOK, Modifier.fillMaxWidth().heightIn(min = 48.dp), spoken = "${HealthWords.BOOK} ${info.name}") { onBook(e) }
                            OutlineButton(HealthWords.KEEP_DOCTOR, Modifier.fillMaxWidth().heightIn(min = 48.dp), spoken = "${HealthWords.KEEP_DOCTOR} ${info.name}") { onKeep(e) }
                        }
                    } else ButtonPair {
                        OutlineButton(HealthWords.KEEP_DOCTOR, Modifier.heightIn(min = 48.dp), spoken = "${HealthWords.KEEP_DOCTOR} ${info.name}") { onKeep(e) }
                        if (blocked) OutlineButton(HealthWords.BOOK, Modifier.heightIn(min = 48.dp), spoken = "${HealthWords.BOOK} ${info.name}") { onBook(e) }
                        else PrimaryButton(HealthWords.BOOK, Modifier.heightIn(min = 48.dp), spoken = "${HealthWords.BOOK} ${info.name}") { onBook(e) }
                    }
                }
            }
        }

        val noResults = findStatus?.noResults.orEmpty()
        if (!running && noResults.isNotBlank() && candidates.isEmpty()) {
            if (people.isNotEmpty()) Rule()
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(noResults, style = T.body, color = C.text)
                ButtonPair {
                    OutlineButton(HealthWords.SEARCH_FURTHER, Modifier.heightIn(min = 48.dp)) { onSearchFurther(false) }
                    OutlineButton(HealthWords.ANY_INSURANCE, Modifier.heightIn(min = 48.dp)) { onSearchFurther(true) }
                }
            }
        }

        Rule()
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (canSearch || running) {
                ButtonPair {
                    if (people.isNotEmpty()) OutlineButton(HealthWords.ADD_PERSON, Modifier.heightIn(min = 48.dp)) { onAddPerson() } else Spacer(Modifier)
                    if (running) OutlineButton(HealthWords.STOP_SEARCH, Modifier.heightIn(min = 48.dp)) { onStopSearch() }
                    else PrimaryButton(HealthWords.FIND_A_DOCTOR, Modifier.heightIn(min = 48.dp)) { onFind("") }
                }
            } else if (people.isNotEmpty()) {
                OutlineButton(HealthWords.ADD_PERSON, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { onAddPerson() }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddPersonSheet(onClose: () -> Unit, onSaved: (name: String, what: String, phone: String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var what by rememberSaveable { mutableStateOf("") }
    var phone by rememberSaveable { mutableStateOf("") }
    // ModalBottomSheet composes in its own window, which drops the outer density used by the rest of the app.
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        CompositionLocalProvider(LocalDensity provides density, LocalConfiguration provides configuration) {
            val big = bigText() || Adaptive.bigFont(density.fontScale)
            val saveAction: () -> Unit = { onSaved(name.trim(), what.trim(), phone.trim()) }
            val actionButtons: @Composable () -> Unit = {
                if (big) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        PrimaryButton(HealthWords.SAVE, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = name.isNotBlank(), onClick = saveAction)
                        OutlineButton(HealthWords.CANCEL, Modifier.fillMaxWidth().heightIn(min = 52.dp), onClick = onClose)
                    }
                } else {
                    ButtonPair {
                        OutlineButton(HealthWords.CANCEL, Modifier.heightIn(min = 52.dp), onClick = onClose)
                        PrimaryButton(HealthWords.SAVE, Modifier.heightIn(min = 52.dp), enabled = name.isNotBlank(), onClick = saveAction)
                    }
                }
            }
            Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = if (big) 16.dp else 0.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Display(HealthWords.ADD_PERSON, 28, caps = false)
                    Stencil(HealthWords.PERSON_NAME); Field(name, "Dr Lena Beispiel", label = HealthWords.PERSON_NAME) { name = it.replace("\n", " ") }
                    Stencil(HealthWords.PERSON_ROLE_OPTIONAL); Field(what, HealthWords.PERSON_ROLE_HINT, label = HealthWords.PERSON_ROLE_OPTIONAL) { what = it.replace("\n", " ") }
                    Stencil(HealthWords.PERSON_PHONE_OPTIONAL); Field(phone, "0221 5550100", label = HealthWords.PERSON_PHONE_OPTIONAL) { phone = it.replace("\n", " ") }
                    if (big) { Spacer(Modifier.height(4.dp)); actionButtons() }
                }
                if (!big) Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { actionButtons() }
            }
        }
    }
}

@Composable
internal fun PersonRoleSheet(person: FolderEntry, onClose: () -> Unit, onPick: (String) -> Unit) {
    val info = remember(person.id, person.plan) { HealthPeople.parse(person) }
    PickSheet(HealthWords.SET_ROLE, onClose, caps = false) {
        Text(person.value, style = T.bold, color = C.text)
        listOf("gp" to HealthWords.ROLE_GP, "preferred" to HealthWords.ROLE_PREFERRED, "pharmacy" to HealthWords.ROLE_PHARMACY, "" to HealthWords.ROLE_NONE).forEach { (code, label) ->
            SheetRow(label, if (code.isNotEmpty() && info.role == code) "Current" else "") { onPick(code) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun FindDoctorSheet(
    region: String,
    initialKind: String,
    initialInsurance: String,
    onClose: () -> Unit,
    onFind: (DoctorDesk.Spec, app.caboose.place.Spot?) -> Unit,
) {
    val ctx = LocalContext.current
    val prefs = remember(ctx) { Prefs.get(ctx) }
    val appLanguage = remember { PersonLanguage.name(prefs.value.language) }
    val regionLang = if (region.equals("DE", true)) "German" else "English"
    val defaultLangs = remember(appLanguage, regionLang) { listOf(appLanguage, regionLang).filter { it.isNotBlank() }.distinct() }
    val initialKey = remember(initialKind) { if (initialKind.isNotBlank()) HealthWords.referralKindKey(initialKind) else "gp" }
    var kind by rememberSaveable { mutableStateOf(initialKey) }
    var custom by rememberSaveable { mutableStateOf(if (initialKey == "other") initialKind else "") }
    var pickKind by rememberSaveable { mutableStateOf(false) }
    var where by rememberSaveable { mutableStateOf("town") }
    var town by rememberSaveable { mutableStateOf("") }
    var insurance by rememberSaveable { mutableStateOf(initialInsurance.ifBlank { if (region.equals("DE", true)) "public" else "nhs" }) }
    var langs by rememberSaveable { mutableStateOf(defaultLangs) }
    var depth by rememberSaveable { mutableStateOf("normal") }
    val hasHere = remember { app.caboose.place.LocationAccess.has(ctx) }
    val kindLabels = listOf(
        "gp" to HealthWords.KIND_GP, "dermatologist" to HealthWords.KIND_DERM, "eye_doctor" to HealthWords.KIND_EYE,
        "dentist" to HealthWords.KIND_DENTIST, "gynaecologist" to HealthWords.KIND_GYN, "psychotherapist" to HealthWords.KIND_PSY,
        "cardiologist" to HealthWords.KIND_CARDIO, "orthopaedist" to HealthWords.KIND_ORTHO, "ent_doctor" to HealthWords.KIND_ENT,
        "paediatrician" to HealthWords.KIND_PAED, "other" to HealthWords.KIND_OTHER,
    )
    val kindLabel = kindLabels.firstOrNull { it.first == kind }?.second ?: HealthWords.KIND_OTHER
    val insChoices = when {
        region.equals("DE", true) -> listOf("public" to HealthWords.INS_PUBLIC, "private" to HealthWords.INS_PRIVATE, "self_pay" to HealthWords.INS_SELF)
        region.equals("GB", true) || region.equals("UK", true) -> listOf("nhs" to HealthWords.INS_NHS, "private" to HealthWords.INS_PRIVATE)
        else -> emptyList()
    }
    val canGo = (kind != "other" || custom.isNotBlank()) && (where == "here" || town.isNotBlank())
    if (pickKind) {
        PickSheet(HealthWords.WHAT_KIND, { pickKind = false }, caps = false) {
            kindLabels.forEach { (code, label) -> SheetRow(label, "") { kind = code; pickKind = false } }
        }
    }
    // ModalBottomSheet composes in its own window, which drops the outer density used by the rest of the app.
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        CompositionLocalProvider(LocalDensity provides density, LocalConfiguration provides configuration) {
            val big = bigText() || Adaptive.bigFont(density.fontScale)
            val findAction: () -> Unit = {
                val spec = DoctorDesk.Spec(
                    kind = kind, custom = if (kind == "other") custom.trim() else "", town = if (where == "town") town.trim() else "",
                    region = region, insurance = insurance, languages = langs, depth = when (depth) { "quick" -> 3; "deep" -> 10; else -> 6 },
                    language = appLanguage, nearHere = where == "here",
                )
                val origin = if (where == "here") runCatching { Position.last(ctx, false)?.spot }.getOrNull() else null
                onFind(spec, origin)
            }
            val actionButtons: @Composable () -> Unit = {
                if (big) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        PrimaryButton(HealthWords.FIND_DOCTORS, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = canGo, onClick = findAction)
                        OutlineButton(HealthWords.CANCEL, Modifier.fillMaxWidth().heightIn(min = 52.dp), onClick = onClose)
                    }
                } else {
                    ButtonPair {
                        OutlineButton(HealthWords.CANCEL, Modifier.heightIn(min = 52.dp), onClick = onClose)
                        PrimaryButton(HealthWords.FIND_DOCTORS, Modifier.heightIn(min = 52.dp), enabled = canGo, onClick = findAction)
                    }
                }
            }
            Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = if (big) 16.dp else 0.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Display(HealthWords.FIND_A_DOCTOR, 28, caps = false)
                    Stencil(HealthWords.WHAT_KIND)
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 50.dp).clip(CardShape).background(C.surface).border(2.dp, C.edge, CardShape)
                            .focusRing(CardShape).clickable(role = Role.Button) { pickKind = true }
                            .semantics { contentDescription = "${HealthWords.WHAT_KIND} $kindLabel" }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(kindLabel, style = T.body, color = C.text, modifier = Modifier.weight(1f))
                        Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.accentText), modifier = Modifier.size(18.dp).rotate(90f))
                    }
                    if (kind == "other") { Field(custom, "Like: Dermatologe", label = HealthWords.KIND_OTHER) { custom = it.replace("\n", " ") } }
                    if (hasHere) {
                        Stencil(HealthWords.WHERE)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Chip(HealthWords.NEAR_HERE, where == "here", onClick = { where = "here" })
                            Chip(HealthWords.TOWN_HINT, where == "town", onClick = { where = "town" })
                        }
                        if (where == "town") Field(town, HealthWords.TOWN_EXAMPLE, label = HealthWords.TOWN_HINT) { town = it.replace("\n", " ") }
                    } else {
                        Stencil(HealthWords.TOWN_HINT)
                        Field(town, HealthWords.TOWN_EXAMPLE, label = HealthWords.TOWN_HINT) { town = it.replace("\n", " ") }
                    }
                    if (insChoices.isNotEmpty()) {
                        Stencil(HealthWords.INSURANCE)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            insChoices.forEach { (code, label) -> Chip(label, insurance == code, onClick = { insurance = code }) }
                        }
                    }
                    Stencil(HealthWords.LANGUAGES)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        (defaultLangs + langs).distinct().forEach { l ->
                            Chip(l, l in langs, onClick = { langs = if (l in langs) langs - l else langs + l })
                        }
                    }
                    Text(HealthWords.LANGUAGES_HINT, style = T.small, color = C.text2)
                    Stencil(HealthWords.HOW_MANY)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("quick" to HealthWords.QUICK, "normal" to HealthWords.NORMAL, "deep" to HealthWords.DEEP).forEach { (code, label) ->
                            Chip(label, depth == code, onClick = { depth = code })
                        }
                    }
                    if (big) { Spacer(Modifier.height(4.dp)); actionButtons() }
                }
                if (!big) Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { actionButtons() }
            }
        }
    }
}
