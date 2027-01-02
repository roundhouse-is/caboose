package app.caboose.ui

import android.app.DatePickerDialog
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.caboose.folders.*
import java.time.LocalDate
import java.time.ZoneId

/** Compact bordered badge for health item types, destinations, and statuses. Never conveys meaning by color alone. */
@Composable
internal fun HealthBadge(text: String, border: Color = C.edge, textColor: Color = C.text2, fill: Color = Color.Transparent) {
    Box(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(fill)
            .border(1.dp, border, RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(text, style = T.label.copy(fontSize = 11.sp, letterSpacing = 0.5.sp), color = textColor)
    }
}

/** 48dp touch-target leading checkbox used in Review from papers. */
@Composable
private fun ReviewCheckbox(checked: Boolean, spoken: String, onToggle: () -> Unit) {
    Box(
        Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(10.dp))
            .focusRing(RoundedCornerShape(10.dp))
            .toggleable(checked, role = Role.Checkbox, onValueChange = { onToggle() })
            .semantics { contentDescription = spoken },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(22.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(if (checked) C.text else Color.Transparent)
                .border(2.dp, if (checked) C.text else C.edge, RoundedCornerShape(5.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) {
                Image(
                    rememberVectorPainter(Ic.Check),
                    null,
                    colorFilter = ColorFilter.tint(C.bg),
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

/** Overview hub for Your health: review banner, Today & next, active care episode, summary counts, and empty state. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HealthOverviewHub(
    state: FolderState,
    told: FolderTold,
    region: String,
    today: LocalDate,
    files: List<FolderFile>,
    trips: List<HealthOrders.Away>,
    closed: List<HealthOrders.Closed>,
    onOpenView: (String) -> Unit,
    onAddMedicine: () -> Unit,
    onAddPapers: () -> Unit,
    onAddPractice: () -> Unit,
    onOrderNow: (FolderEntry) -> Unit,
    onCollected: (FolderEntry) -> Unit,
    onMarkBooked: (FolderEntry) -> Unit,
    onAdminDone: (FolderEntry) -> Unit,
    onAdminReply: (FolderEntry) -> Unit,
    onArchiveEpisode: (Long) -> Unit,
    onKeepEpisodeActive: (Long) -> Unit,
    onOpenPaper: (Long) -> Unit,
    onHideSafetyNet: (Long, Boolean) -> Unit,
) {
    val ctx = LocalContext.current
    val zone = ZoneId.systemDefault()
    val waitingGroups = remember(state.mails, state.health) { HealthHub.reviewGroups(state.mails, state.health, zone) }
    val waitingCount = remember(waitingGroups) { waitingGroups.sumOf { it.entries.size } }
    val medGroups = remember(state.health, region, today, closed, trips) { HealthHub.medicineGroups(state.health, region, today, closed, trips) }
    val diagRows = remember(state.health) { HealthRead.diagnoses(state.health, zone) }
    val findingGroups = remember(state.mails, state.health) { HealthHub.findingsByPaper(state.mails, state.health, zone) }
    val findingCount = remember(findingGroups) { findingGroups.sumOf { it.entries.size } }
    val episodes = remember(state.mails, state.health, told, today) { HealthHub.episodeViews(state.mails, state.health, told, today, zone) }
    val activeEpisodes = remember(episodes) { episodes.filter { !it.archived } }
    val pastEpisodes = remember(episodes) { episodes.filter { it.archived } }
    val nextActions = remember(state, region, today, closed, trips) { HealthHub.todayAndNext(state, region, today, closed, trips, limit = 3) }
    val practice = remember(state.health) { state.health.firstOrNull { it.kind == "person" && it.label == "practice" && !it.gone && it.value.isNotBlank() } }
    val doctorCount = remember(state.people) { state.people.count { HealthPeople.isOwnDoctor(it) } }
    val paperCount = state.papers.size
    val mailCount = state.inside.size
    var pastEpOpen by rememberSaveable { mutableStateOf(false) }

    val isEmpty = waitingCount == 0 && medGroups.activeCount == 0 && medGroups.past.isEmpty() &&
        diagRows.isEmpty() && findingCount == 0 && episodes.isEmpty() &&
        nextActions.isEmpty() && practice == null && doctorCount == 0 && paperCount == 0 && mailCount == 0

    if (isEmpty) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(HealthWords.EMPTY_HEALTH_INTRO, style = T.body, color = C.text2)
            Panel {
                GoRow(HealthWords.ADD_MEDICINE, "", "add medicine", onAddMedicine)
                Rule()
                GoRow(HealthWords.BRING_IN_PAPERS, "", "add papers", onAddPapers)
                Rule()
                GoRow(HealthWords.ADD_PRACTICE, "", "add practice", onAddPractice)
            }
        }
        return
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        if (waitingCount > 0) {
            Panel(border = C.amber, fill = C.amberBg) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .focusRing(CardShape)
                        .clickable(role = Role.Button, onClickLabel = HealthWords.CHECK_THESE) { onOpenView(HealthHub.VIEW_REVIEW) }
                        .semantics(mergeDescendants = true) {}
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(HealthWords.reviewBanner(waitingCount, waitingGroups.size), style = T.bold, color = C.text)
                        Text(HealthWords.CHECK_THESE, style = T.small, color = C.text2)
                    }
                    Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text2), modifier = Modifier.size(18.dp))
                }
            }
        }

        if (nextActions.isNotEmpty()) {
            val firstPrimaryIndex = nextActions.indexOfFirst { it is HealthHub.NextAction.RepeatOrder && !it.collect }
            Part(HealthWords.TODAY_AND_NEXT) {
                nextActions.forEachIndexed { i, item ->
                    if (i > 0) Rule()
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            val overdue = item.due?.isBefore(today) == true
                            HealthBadge(item.tag, border = if (overdue) C.accent else C.edge, textColor = if (overdue) C.accentText else C.text2)
                            item.due?.let { d ->
                                Text(
                                    HealthOrders.shortDate(d),
                                    style = T.mono.copy(fontWeight = if (overdue) FontWeight.SemiBold else FontWeight.Normal),
                                    color = if (overdue) C.accentText else C.text2,
                                )
                            }
                        }
                        Text(item.title, style = T.bold, color = C.text)
                        when (item) {
                            is HealthHub.NextAction.RepeatOrder -> {
                                item.note?.takeIf { it.isNotBlank() && !item.collect }?.let { Text(it, style = T.small, color = C.text2) }
                                val label = if (item.collect) HealthWords.PICKED_UP else HealthWords.ORDER_NOW
                                if (!item.collect && i == firstPrimaryIndex) {
                                    PrimaryButton(label, Modifier.heightIn(min = 48.dp)) { onOrderNow(item.entry) }
                                } else if (item.collect) {
                                    OutlineButton(label, Modifier.heightIn(min = 48.dp)) { onCollected(item.entry) }
                                } else {
                                    OutlineButton(label, Modifier.heightIn(min = 48.dp)) { onOrderNow(item.entry) }
                                }
                            }
                            is HealthHub.NextAction.FollowUp -> {
                                if (item.translation.isNotBlank()) Text(item.translation, style = T.small, color = C.text2)
                                OutlineButton(HealthWords.MARK_BOOKED, Modifier.heightIn(min = 48.dp)) { onMarkBooked(item.entry) }
                            }
                            is HealthHub.NextAction.AdminStep -> {
                                if (item.entry.who == "person") {
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        if (FolderReply.canReply(state, item.entry)) {
                                            OutlineButton("Reply", Modifier.heightIn(min = 48.dp)) { onAdminReply(item.entry) }
                                        }
                                        OutlineButton(HealthWords.MARK_FINISHED, Modifier.heightIn(min = 48.dp)) { onAdminDone(item.entry) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        val topEpisode = activeEpisodes.firstOrNull()
        if (topEpisode != null) {
            ActiveEpisodeSummaryCard(
                view = topEpisode,
                onOpen = { onOpenView("${HealthHub.VIEW_EPISODE_PREFIX}${topEpisode.episode.sourceId}") },
                onArchive = { onArchiveEpisode(topEpisode.episode.sourceId) },
                onKeepActive = { onKeepEpisodeActive(topEpisode.episode.sourceId) },
                onOpenPaper = onOpenPaper,
                onHideSafetyNet = onHideSafetyNet,
            )
        }

        val medsSummary = buildList {
            if (medGroups.ongoing.isNotEmpty()) add("${medGroups.ongoing.size} ${HealthWords.ONGOING.lowercase()}")
            if (medGroups.shortCourses.isNotEmpty()) add("${medGroups.shortCourses.size} ${if (medGroups.shortCourses.size == 1) "short course" else "short courses"}")
            if (medGroups.asNeeded.isNotEmpty()) add("${medGroups.asNeeded.size} ${HealthWords.AS_NEEDED_SECTION.lowercase()}")
            if (isEmpty() && medGroups.past.isNotEmpty()) add("${medGroups.past.size} past")
        }.joinToString(" \u00B7 ").ifEmpty { HealthWords.NONE_YET }

        val condSummary = buildList {
            if (diagRows.isNotEmpty()) add(HealthWords.diagnosisCount(diagRows.size))
            if (findingCount > 0) add(HealthWords.findingCount(findingCount))
        }.joinToString(" \u00B7 ").ifEmpty { HealthWords.NONE_YET }

        val teamSummary = when {
            practice != null && doctorCount > 0 -> "${practice.value} + $doctorCount ${if (doctorCount == 1) "doctor" else "doctors"}"
            practice != null -> practice.value
            doctorCount > 0 -> "$doctorCount ${if (doctorCount == 1) "doctor" else "doctors"}"
            else -> HealthWords.ADD_PRACTICE
        }

        val docSummary = buildList {
            if (paperCount > 0) add(HealthWords.paperCount(paperCount))
            if (mailCount > 0) add(HealthWords.mailCount(mailCount))
        }.joinToString(" \u00B7 ").ifEmpty { HealthWords.NONE_YET }

        Panel {
            GoRow(HealthWords.MEDICINES, medsSummary, "open medicines") { onOpenView(HealthHub.VIEW_MEDICINES) }
            Rule()
            GoRow(HealthWords.CONDITIONS_AND_FINDINGS, condSummary, "open conditions and findings") { onOpenView(HealthHub.VIEW_CONDITIONS) }
            Rule()
            GoRow(HealthWords.CARE_TEAM, teamSummary, "open care team") { onOpenView(HealthHub.VIEW_CARE_TEAM) }
            Rule()
            GoRow(HealthWords.DOCUMENTS, docSummary, "open documents") { onOpenView(HealthHub.VIEW_DOCUMENTS) }
        }

        if (activeEpisodes.size > 1) {
            Part(HealthWords.CARE_EPISODES) {
                activeEpisodes.drop(1).forEachIndexed { i, v ->
                    if (i > 0) Rule()
                    val summary = episodeSummaryLine(v.episode)
                    GoRow(v.displayTitle, summary, "open episode ${v.displayTitle}") {
                        onOpenView("${HealthHub.VIEW_EPISODE_PREFIX}${v.episode.sourceId}")
                    }
                }
            }
        }

        if (pastEpisodes.isNotEmpty()) {
            PastEpisodesSection(
                pastEpisodes = pastEpisodes,
                open = pastEpOpen,
                onToggle = { pastEpOpen = !pastEpOpen },
                onOpenEpisode = { onOpenView("${HealthHub.VIEW_EPISODE_PREFIX}$it") },
            )
        }
    }
}

private fun episodeSummaryLine(ep: HealthEpisodes.Episode): String = buildList {
    if (ep.medicines.isNotEmpty()) add("${ep.medicines.size} ${if (ep.medicines.size == 1) "medicine" else "medicines"}")
    if (ep.careSteps.isNotEmpty()) add("${ep.careSteps.size} ${if (ep.careSteps.size == 1) "step" else "steps"}")
    val condTotal = ep.diagnoses.size + ep.findings.size
    if (condTotal > 0) add("$condTotal ${if (condTotal == 1) "item" else "items"}")
    add(HealthWords.paperCount(1))
}.joinToString(" \u00B7 ")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActiveEpisodeSummaryCard(
    view: HealthHub.EpisodeView,
    onOpen: () -> Unit,
    onArchive: () -> Unit,
    onKeepActive: () -> Unit,
    onOpenPaper: (Long) -> Unit,
    onHideSafetyNet: (Long, Boolean) -> Unit,
) {
    val ep = view.episode
    var safetyOpen by rememberSaveable(ep.sourceId) { mutableStateOf(false) }
    Panel {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .focusRing(CardShape)
                    .clickable(role = Role.Button, onClickLabel = "open care episode") { onOpen() }
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Stencil(HealthWords.DEST_EPISODE, color = C.text3)
                    Text(view.displayTitle, style = T.bold, color = C.text)
                    Text(episodeSummaryLine(ep), style = T.small, color = C.text2)
                }
                Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text2), modifier = Modifier.size(18.dp))
            }
            if (view.visibleSafetyNets.isNotEmpty()) {
                Rule()
                SafetyNetDisclosure(
                    entries = view.visibleSafetyNets,
                    open = safetyOpen,
                    onToggle = { safetyOpen = !safetyOpen },
                    onHide = { e -> onHideSafetyNet(e.id, true) },
                    onOpenPaper = if (ep.sourceId > 0L) ({ onOpenPaper(ep.sourceId) }) else null,
                )
            }
            if (view.shouldOfferArchive) {
                Rule()
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(HealthWords.ARCHIVE_EPISODE_ASK, style = T.small.copy(fontWeight = FontWeight.Bold), color = C.text)
                    ButtonPair {
                        OutlineButton(HealthWords.KEEP_ACTIVE, Modifier.heightIn(min = 48.dp), onClick = onKeepActive)
                        OutlineButton(HealthWords.ARCHIVE_EPISODE, Modifier.heightIn(min = 48.dp), onClick = onArchive)
                    }
                }
            }
        }
    }
}

@Composable
private fun PastEpisodesSection(
    pastEpisodes: List<HealthHub.EpisodeView>,
    open: Boolean,
    onToggle: () -> Unit,
    onOpenEpisode: (Long) -> Unit,
) {
    Panel {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button) { onToggle() }
                .semantics { stateDescription = if (open) HealthWords.EXPLAIN_EXPANDED else HealthWords.EXPLAIN_COLLAPSED }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("${HealthWords.PAST_EPISODES} (${pastEpisodes.size})", style = T.bold, color = C.text)
            Image(
                rememberVectorPainter(Ic.Chevron),
                null,
                colorFilter = ColorFilter.tint(C.text2),
                modifier = Modifier.size(18.dp).rotate(if (open) 90f else 0f),
            )
        }
        if (open) {
            pastEpisodes.forEach { v ->
                Rule()
                GoRow(v.displayTitle, episodeSummaryLine(v.episode), "open past episode") {
                    onOpenEpisode(v.episode.sourceId)
                }
            }
        }
    }
}

/** Calm safety-net block with no Done checkbox. Hide only collapses it; it stays on the report and inside the episode. */
@Composable
internal fun SafetyNetDisclosure(
    entries: List<FolderEntry>,
    open: Boolean,
    onToggle: () -> Unit,
    onHide: ((FolderEntry) -> Unit)? = null,
    onOpenPaper: (() -> Unit)? = null,
    title: String = HealthWords.WHEN_TO_GET_HELP,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button) { onToggle() }
                .semantics { stateDescription = if (open) HealthWords.EXPLAIN_EXPANDED else HealthWords.EXPLAIN_COLLAPSED }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Image(rememberVectorPainter(Ic.Warn), null, colorFilter = ColorFilter.tint(C.amberText), modifier = Modifier.size(18.dp))
            Text(title, style = T.bold, color = C.text, modifier = Modifier.weight(1f))
            Image(
                rememberVectorPainter(Ic.Chevron),
                null,
                colorFilter = ColorFilter.tint(C.text2),
                modifier = Modifier.size(18.dp).rotate(if (open) 90f else 0f),
            )
        }
        if (open) {
            Column(
                Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                entries.forEachIndexed { i, e ->
                    if (i > 0) Rule()
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val primary = e.words.ifBlank { e.value }.ifBlank { e.quote }
                        Text(primary, style = T.body, color = C.text)
                        if (e.value.isNotBlank() && e.words.isNotBlank() && e.value != e.words) {
                            Text(e.value, style = T.small, color = C.text2)
                        }
                        Text(HealthWords.STILL_ON_REPORT, style = T.small, color = C.text3)
                        if (onHide != null || onOpenPaper != null) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (onOpenPaper != null) TextAction(HealthWords.OPEN_PDF, C.text, onClick = onOpenPaper)
                                if (onHide != null) TextAction(HealthWords.HIDE, C.text2, spoken = "${HealthWords.HIDE} $primary") { onHide(e) }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Dedicated Episode detail subview grouping linked visit items without duplicating database rows. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HealthEpisodeView(
    view: HealthHub.EpisodeView,
    region: String,
    today: LocalDate,
    files: List<FolderFile>,
    onOpenPaper: (Long) -> Unit,
    onExplain: ((FolderMail, List<FolderFile>) -> Unit)?,
    onEditMedicine: (FolderEntry) -> Unit,
    onMarkBooked: (FolderEntry) -> Unit,
    onOpenConditions: () -> Unit,
    onHideSafetyNet: (Long, Boolean) -> Unit,
    onArchive: () -> Unit,
    onKeepActive: () -> Unit,
    onRestoreActive: () -> Unit,
) {
    val ctx = LocalContext.current
    val ep = view.episode
    var safetyOpen by rememberSaveable(ep.sourceId) { mutableStateOf(false) }
    var hiddenSafetyOpen by rememberSaveable(ep.sourceId) { mutableStateOf(false) }
    val explainable = ep.paper?.takeIf { onExplain != null && canExplain(ctx, it, files) }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Panel {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(view.displayTitle, style = T.bold.copy(fontSize = 20.sp), color = C.text, modifier = Modifier.semantics { heading() })
                Text(episodeSummaryLine(ep), style = T.small, color = C.text2)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (ep.sourceId > 0L) OutlineButton(HealthWords.OPEN_PDF, Modifier.heightIn(min = 48.dp)) { onOpenPaper(ep.sourceId) }
                    if (explainable != null && onExplain != null) OutlineButton(HealthWords.EXPLAIN, Modifier.heightIn(min = 48.dp)) { onExplain(explainable, files) }
                }
            }
        }

        if (view.shouldOfferArchive) {
            Panel(border = C.line, fill = C.surface2) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(HealthWords.ARCHIVE_EPISODE_ASK, style = T.bold, color = C.text)
                    ButtonPair {
                        OutlineButton(HealthWords.KEEP_ACTIVE, Modifier.heightIn(min = 48.dp), onClick = onKeepActive)
                        OutlineButton(HealthWords.ARCHIVE_EPISODE, Modifier.heightIn(min = 48.dp), onClick = onArchive)
                    }
                }
            }
        } else if (view.archived) {
            Panel {
                Row(
                    Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(HealthWords.PAST_EPISODES, style = T.small, color = C.text2)
                    TextAction(HealthWords.MOVE_TO_ACTIVE, C.text, onClick = onRestoreActive)
                }
            }
        }

        if (ep.medicines.isNotEmpty()) {
            Part(HealthWords.SHORT_COURSES) {
                ep.medicines.forEachIndexed { i, e ->
                    if (i > 0) Rule()
                    val info = HealthOrders.parseInfo(e)
                    val title = listOf(e.value, e.words).filter { it.isNotBlank() }.joinToString(" ")
                    val line = HealthOrders.shortCourseProgress(info, HealthHub.sourceDate(e, ep.paper, ZoneId.systemDefault()), today)
                        ?: HealthOrders.rowLine(e, info, region, today)
                    GoRow(title, line, "edit medicine $title") { onEditMedicine(e) }
                }
            }
        }

        val followUps = ep.careSteps.filter { it.label == "follow_up" || it.label == "appointment" || it.label == "booked" }
        val dailyCare = ep.careSteps.filterNot { it.label == "follow_up" || it.label == "appointment" || it.label == "booked" }

        if (followUps.isNotEmpty()) {
            Part(HealthWords.FOLLOW_UP) {
                followUps.forEachIndexed { i, e ->
                    if (i > 0) Rule()
                    val info = HealthOrders.parseCareStep(e)
                    val due = FolderCheck.date(e.due.ifBlank { info.due })
                    val primary = e.words.ifBlank { e.value }.ifBlank { e.quote }
                    val booked = e.label == "booked"
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            HealthBadge(if (booked) HealthWords.BOOKED_LABEL else HealthWords.FOLLOW_UP)
                            due?.let { Text(HealthOrders.shortDate(it), style = T.mono, color = C.text2) }
                        }
                        Text(primary, style = T.bold, color = C.text)
                        if (e.value.isNotBlank() && e.words.isNotBlank() && e.value != e.words) {
                            Text(e.value, style = T.small, color = C.text2)
                        }
                        if (!booked) {
                            OutlineButton(HealthWords.MARK_BOOKED, Modifier.heightIn(min = 48.dp)) { onMarkBooked(e) }
                        }
                    }
                }
            }
        }

        if (dailyCare.isNotEmpty()) {
            Part(HealthWords.TYPE_CARE_STEP) {
                dailyCare.forEachIndexed { i, e ->
                    if (i > 0) Rule()
                    val info = HealthOrders.parseCareStep(e)
                    val due = FolderCheck.date(e.due.ifBlank { info.due })
                    val primary = e.words.ifBlank { e.value }.ifBlank { e.quote }
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            HealthBadge(if (e.label == "device") HealthWords.TYPE_DEVICE else HealthWords.TYPE_SELF_CARE)
                            when {
                                info.duration_quote.isNotBlank() -> Text(info.duration_quote, style = T.small, color = C.text2)
                                due != null -> Text(HealthWords.untilOn(HealthOrders.shortDate(due)), style = T.small, color = C.text2)
                            }
                        }
                        Text(primary, style = T.body, color = C.text)
                        if (e.value.isNotBlank() && e.words.isNotBlank() && e.value != e.words) {
                            Text(e.value, style = T.small, color = C.text2)
                        }
                    }
                }
            }
        }

        if (view.visibleSafetyNets.isNotEmpty()) {
            Panel(border = C.amber, fill = C.surface) {
                SafetyNetDisclosure(
                    entries = view.visibleSafetyNets,
                    open = safetyOpen,
                    onToggle = { safetyOpen = !safetyOpen },
                    onHide = { e -> onHideSafetyNet(e.id, true) },
                    onOpenPaper = if (ep.sourceId > 0L) ({ onOpenPaper(ep.sourceId) }) else null,
                )
            }
        }

        if (view.hiddenSafetyNets.isNotEmpty()) {
            Panel {
                SafetyNetDisclosure(
                    entries = view.hiddenSafetyNets,
                    open = hiddenSafetyOpen,
                    onToggle = { hiddenSafetyOpen = !hiddenSafetyOpen },
                    title = "${HealthWords.WHEN_TO_GET_HELP} (hidden)",
                    onOpenPaper = if (ep.sourceId > 0L) ({ onOpenPaper(ep.sourceId) }) else null,
                )
                if (hiddenSafetyOpen) {
                    Rule()
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                        view.hiddenSafetyNets.forEach { e ->
                            TextAction(HealthWords.SHOW_AGAIN, C.text) { onHideSafetyNet(e.id, false) }
                        }
                    }
                }
            }
        }

        if (ep.diagnoses.isNotEmpty() || ep.findings.isNotEmpty()) {
            Part(HealthWords.CONDITIONS_AND_FINDINGS) {
                (ep.diagnoses + ep.findings).forEachIndexed { i, e ->
                    if (i > 0) Rule()
                    val title = e.value.ifBlank { e.quote }
                    val note = e.words.ifBlank { if (e.kind == "finding") HealthWords.CATEGORY_FINDING else HealthWords.CATEGORY_DIAGNOSIS }
                    GoRow(title, note, "open conditions and findings", onOpenConditions)
                }
            }
        }
    }
}

/** Review from papers body (scrollable list, grouped by source paper). Footer lives in [ReviewStickyBar]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReviewFromPapersBody(
    groups: List<HealthHub.ReviewGroup>,
    selected: Set<Long>,
    files: List<FolderFile>,
    onToggle: (Long) -> Unit,
    onSelectAll: () -> Unit,
    onClearAll: () -> Unit,
    onOpenPaper: (Long) -> Unit,
    onExplain: ((FolderMail, List<FolderFile>) -> Unit)?,
    onEdit: (FolderEntry) -> Unit,
    onSkip: (FolderEntry) -> Unit,
    onViewExcerpt: (FolderEntry) -> Unit,
) {
    val ctx = LocalContext.current
    val allIds = remember(groups) { groups.flatMap { g -> g.entries.map { it.id } } }
    if (allIds.isEmpty()) {
        Text(HealthWords.NOTHING_TO_REVIEW, style = T.body, color = C.text2)
        return
    }
    val allSelected = allIds.isNotEmpty() && allIds.all { it in selected }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(HealthWords.CHECK_LINE, style = T.body, color = C.text2)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${selected.count { it in allIds }} of ${allIds.size}",
                style = T.small,
                color = C.text2,
            )
            TextAction(
                if (allSelected) HealthWords.CLEAR_SELECTION else HealthWords.SELECT_ALL,
                C.text,
            ) { if (allSelected) onClearAll() else onSelectAll() }
        }
        groups.forEach { g ->
            val paper = g.paper
            val explainable = paper?.takeIf { onExplain != null && canExplain(ctx, it, files) }
            Panel {
                Column(Modifier.fillMaxWidth()) {
                    Column(
                        Modifier.fillMaxWidth().background(C.surface2).padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(g.title, style = T.bold, color = C.text, modifier = Modifier.semantics { heading() })
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (g.sourceId > 0L) {
                                TextAction(HealthWords.OPEN_PDF, C.text, spoken = "${HealthWords.OPEN_PDF}: ${g.title}") { onOpenPaper(g.sourceId) }
                            }
                            if (explainable != null && onExplain != null) {
                                TextAction(HealthWords.EXPLAIN, C.text, spoken = "${HealthWords.EXPLAIN}: ${g.title}") { onExplain(explainable, files) }
                            }
                        }
                    }
                    g.entries.forEach { e ->
                        Rule()
                        ReviewItemRow(
                            e = e,
                            checked = e.id in selected,
                            onToggle = { onToggle(e.id) },
                            onEdit = { onEdit(e) },
                            onSkip = { onSkip(e) },
                            onViewExcerpt = { onViewExcerpt(e) },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReviewItemRow(
    e: FolderEntry,
    checked: Boolean,
    onToggle: () -> Unit,
    onEdit: () -> Unit,
    onSkip: () -> Unit,
    onViewExcerpt: () -> Unit,
) {
    val badge = remember(e) { HealthHub.reviewBadge(e) }
    val primary = remember(e) {
        when (e.kind) {
            "medicine" -> {
                val info = HealthOrders.parseInfo(e)
                val dose = if (info.as_needed) HealthWords.MED_AS_NEEDED_ROW else HealthOrders.dosePerDay(info)
                listOf(e.value, e.words, dose).filter { it.isNotBlank() }.joinToString(" ").ifBlank { e.quote }
            }
            "diagnosis" -> {
                val d = HealthOrders.parseDiagnosis(e)
                listOf(e.value.ifBlank { e.quote }, d.code, HealthRead.certaintyWords(d.certainty)).filter { it.isNotBlank() }.joinToString(", ")
            }
            else -> e.value.ifBlank { e.quote }
        }
    }
    val translation = remember(e) {
        when (e.kind) {
            "medicine" -> ""
            else -> e.words.takeIf { it.isNotBlank() && it != primary }.orEmpty()
        }
    }
    val extraCourseLine = remember(e) {
        if (e.kind != "medicine") ""
        else {
            val info = HealthOrders.parseInfo(e)
            val c = HealthOrders.effectiveCourse(info)
            when {
                c == HealthOrders.COURSE_SHORT_TERM -> listOfNotNull(
                    info.duration_days.trim().toIntOrNull()?.takeIf { it > 0 }?.let { "$it ${if (it == 1) "day" else "days"}" },
                    FolderCheck.date(info.end_date)?.let { HealthWords.endsOn(HealthOrders.shortDate(it)) },
                    info.duration_quote.takeIf { it.isNotBlank() },
                ).firstOrNull().orEmpty()
                c == HealthOrders.COURSE_UNKNOWN -> HealthWords.NO_REPEAT_REMINDER
                else -> ""
            }
        }
    }
    val badgeBorder = if (e.kind == "safety_net") C.amber else C.edge
    val badgeText = if (e.kind == "safety_net") C.amberText else C.text2
    val actions = listOfNotNull(
        MsgAction(HealthWords.EDIT_ITEM) { onEdit() }.takeIf { e.kind == "medicine" || e.kind == "diagnosis" || e.kind == "finding" },
        MsgAction(HealthWords.VIEW_EXCERPT) { onViewExcerpt() }.takeIf { e.quote.isNotBlank() },
        MsgAction(HealthWords.SKIP, note = HealthWords.SKIPPED_SNACK) { onSkip() },
    )
    val spoken = listOf(if (checked) "Selected" else "Not selected", primary, translation, badge.destination).filter { it.isNotBlank() }.joinToString(". ")
    WithMenu(actions, "More for $primary") { rowMod ->
        Row(
            rowMod.fillMaxWidth().padding(start = 2.dp, top = 6.dp, bottom = 8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            ReviewCheckbox(checked, spoken, onToggle)
            Column(
                Modifier.weight(1f).clickable(role = Role.Checkbox) { onToggle() }.padding(top = 6.dp, end = 4.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    HealthBadge(badge.label, border = badgeBorder, textColor = badgeText)
                    if (extraCourseLine.isNotBlank()) Text(extraCourseLine, style = T.small, color = C.text2)
                }
                Text(primary, style = T.bold, color = C.text)
                if (translation.isNotBlank()) {
                    Text("${HealthWords.TRANSLATION} $translation", style = T.small, color = C.text2)
                }
                Text(badge.destination, style = T.small, color = C.text3)
            }
        }
    }
}

/** Single sticky footer bar for Review from papers: one brand-red CTA ("Add N selected") + Skip rest. */
@Composable
internal fun ReviewStickyBar(
    selectedCount: Int,
    onSkipRest: () -> Unit,
    onAddSelected: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(C.bg)) {
        Rule()
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp)) {
            ButtonPair(even = false) {
                OutlineButton(HealthWords.SKIP_REST, Modifier.heightIn(min = 48.dp), onClick = onSkipRest)
                PrimaryButton(HealthWords.addSelected(selectedCount), Modifier.heightIn(min = 52.dp), enabled = selectedCount > 0, onClick = onAddSelected)
            }
        }
    }
}

/** Conditions & findings subview: Diagnoses and Findings from reports grouped by paper date, with disclaimer. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ConditionsAndFindingsView(
    state: FolderState,
    files: List<FolderFile>,
    onOpenDiagnosis: (List<FolderEntry>) -> Unit,
    onConvertEntries: (List<FolderEntry>, String) -> Unit,
    onOpenPaper: (Long) -> Unit,
    onExplain: ((FolderMail, List<FolderFile>) -> Unit)?,
) {
    val ctx = LocalContext.current
    val zone = ZoneId.systemDefault()
    val diagRows = remember(state.health) { HealthRead.diagnoses(state.health, zone) }
    val findingGroups = remember(state.mails, state.health) { HealthHub.findingsByPaper(state.mails, state.health, zone) }
    val meds = remember(state.health) { state.health.filter { it.kind == "medicine" && it.sure && !it.gone } }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Panel(border = C.line, fill = C.surface2) {
            Text(HealthWords.CONDITIONS_DISCLAIMER, style = T.small, color = C.text2, modifier = Modifier.padding(14.dp))
        }

        Part(HealthWords.DIAGNOSES) {
            if (diagRows.isEmpty()) {
                Text(HealthWords.NO_CONDITIONS, style = T.body, color = C.text2, modifier = Modifier.padding(14.dp))
            }
            diagRows.forEachIndexed { i, row ->
                if (i > 0) Rule()
                val linked = meds.filter { e -> HealthOrders.parseInfo(e).links.any { l -> row.entries.any { it.id == l.diagnosis } } }
                val actions = listOf(
                    MsgAction(HealthWords.MOVE_TO_FINDINGS) { onConvertEntries(row.entries, "finding") },
                )
                WithMenu(actions, "More for ${row.words}") { mod ->
                    Column(
                        mod.fillMaxWidth()
                            .clickable(role = Role.Button, onClickLabel = "open diagnosis") { onOpenDiagnosis(row.entries) }
                            .semantics(mergeDescendants = true) {
                                contentDescription = listOf(row.words, row.translation, row.status, row.timeline.orEmpty()).filter { it.isNotBlank() }.joinToString(". ")
                            }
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

        if (findingGroups.isNotEmpty()) {
            Section(HealthWords.FINDINGS_FROM_REPORTS)
            findingGroups.forEach { g ->
                val paper = g.paper
                val explainable = paper?.takeIf { onExplain != null && canExplain(ctx, it, files) }
                Panel {
                    Column(Modifier.fillMaxWidth()) {
                        Column(
                            Modifier.fillMaxWidth().background(C.surface2).padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(g.title, style = T.bold, color = C.text)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (g.sourceId > 0L) TextAction(HealthWords.OPEN_PDF, C.text) { onOpenPaper(g.sourceId) }
                                if (explainable != null && onExplain != null) TextAction(HealthWords.EXPLAIN_REPORT, C.text) { onExplain(explainable, files) }
                            }
                        }
                        g.entries.forEach { e ->
                            Rule()
                            val info = HealthOrders.parseFinding(e)
                            val actions = listOfNotNull(
                                MsgAction(HealthWords.MOVE_TO_DIAGNOSES) { onConvertEntries(listOf(e), "diagnosis") },
                                if (g.sourceId > 0L) MsgAction(HealthWords.OPEN_PDF) { onOpenPaper(g.sourceId) } else null,
                            )
                            WithMenu(actions, "More for ${e.value.ifBlank { e.quote }}") { mod ->
                                Column(mod.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        HealthBadge(HealthWords.CATEGORY_FINDING)
                                        if (info.area.isNotBlank()) Text(info.area, style = T.small, color = C.text2)
                                        if (info.side.isNotBlank()) Text(info.side, style = T.small, color = C.text2)
                                    }
                                    Text(e.value.ifBlank { e.quote }, style = T.bold, color = C.text)
                                    if (e.words.isNotBlank()) Text("${HealthWords.TRANSLATION} ${e.words}", style = T.body, color = C.text2)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Edit sheet for Review items: adjust medicine course/duration or swap Diagnosis <-> Report finding before adding. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReviewEditSheet(
    entry: FolderEntry,
    today: LocalDate,
    onClose: () -> Unit,
    onSaveMedicine: (FolderEntry, MedicineInfo) -> Unit,
    onConvertCategory: (FolderEntry, String) -> Unit,
) {
    val ctx = LocalContext.current
    val medInfo = remember(entry.id, entry.plan) { if (entry.kind == "medicine") HealthOrders.parseInfo(entry) else MedicineInfo() }
    val initialCourse = remember(entry.id, medInfo) {
        when (HealthOrders.effectiveCourse(medInfo)) {
            HealthOrders.COURSE_ONGOING -> HealthWords.ONGOING
            HealthOrders.COURSE_AS_NEEDED -> HealthWords.MED_AS_NEEDED_ROW
            else -> HealthWords.MED_SHORT_COURSE
        }
    }
    var courseLabel by rememberSaveable(entry.id) { mutableStateOf(initialCourse) }
    var durationDays by rememberSaveable(entry.id) { mutableStateOf(medInfo.duration_days) }
    var endDate by rememberSaveable(entry.id) { mutableStateOf(medInfo.end_date) }
    var category by rememberSaveable(entry.id) { mutableStateOf(if (entry.kind == "finding") HealthWords.CATEGORY_FINDING else HealthWords.CATEGORY_DIAGNOSIS) }

    fun pickEnd() {
        val d = FolderCheck.date(endDate) ?: today
        DatePickerDialog(ctx, { _, y, m, x -> endDate = LocalDate.of(y, m + 1, x).toString() }, d.year, d.monthValue - 1, d.dayOfMonth).show()
    }

    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Display(HealthWords.EDIT_ITEM, 26)
            Text(entry.value.ifBlank { entry.quote }, style = T.bold, color = C.text)
            if (entry.kind == "medicine") {
                Stencil(HealthWords.COURSE_TYPE)
                Segmented(listOf(HealthWords.MED_SHORT_COURSE, HealthWords.ONGOING, HealthWords.MED_AS_NEEDED_ROW), courseLabel) { courseLabel = it }
                if (courseLabel == HealthWords.MED_SHORT_COURSE) {
                    Stencil(HealthWords.DURATION_DAYS)
                    Field(durationDays, HealthWords.DURATION_DAYS_HINT, label = HealthWords.DURATION_DAYS) { durationDays = it.filter(Char::isDigit) }
                    Stencil(HealthWords.END_DATE)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlineButton(FolderCheck.date(endDate)?.let(HealthOrders::plainDate) ?: HealthWords.PICK_DATE, Modifier.heightIn(min = 48.dp)) { pickEnd() }
                        if (endDate.isNotBlank()) TextAction(HealthWords.CLEAR_DATE, C.text2) { endDate = "" }
                    }
                }
            } else {
                Stencil(HealthWords.CHANGE_CATEGORY)
                Segmented(listOf(HealthWords.CATEGORY_DIAGNOSIS, HealthWords.CATEGORY_FINDING), category) { category = it }
            }
            ButtonPair {
                OutlineButton(HealthWords.CANCEL, Modifier.heightIn(min = 52.dp), onClick = onClose)
                PrimaryButton(HealthWords.SAVE, Modifier.heightIn(min = 52.dp)) {
                    if (entry.kind == "medicine") {
                        val courseCode = when (courseLabel) {
                            HealthWords.ONGOING -> HealthOrders.COURSE_ONGOING
                            HealthWords.MED_AS_NEEDED_ROW -> HealthOrders.COURSE_AS_NEEDED
                            else -> HealthOrders.COURSE_SHORT_TERM
                        }
                        val next = medInfo.copy(
                            course = courseCode,
                            as_needed = courseCode == HealthOrders.COURSE_AS_NEEDED,
                            per_day = if (courseCode == HealthOrders.COURSE_AS_NEEDED) "" else medInfo.per_day,
                            duration_days = if (courseCode == HealthOrders.COURSE_SHORT_TERM) durationDays.trim() else "",
                            end_date = if (courseCode == HealthOrders.COURSE_SHORT_TERM) endDate.trim() else "",
                        )
                        onSaveMedicine(entry, next)
                    } else {
                        val target = if (category == HealthWords.CATEGORY_FINDING) "finding" else "diagnosis"
                        onConvertCategory(entry, target)
                    }
                }
            }
        }
    }
}

/** Shows the exact source quote excerpt for a review item, with a link to open the full PDF. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReviewExcerptSheet(
    entry: FolderEntry,
    onClose: () -> Unit,
    onOpenPaper: (() -> Unit)?,
) {
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Display(HealthWords.SOURCE_EXCERPT, 26)
            Panel(border = C.line, fill = C.surface2) {
                SelectionContainer {
                    Text(entry.quote.ifBlank { entry.value }, style = T.body, color = C.text, modifier = Modifier.padding(14.dp))
                }
            }
            if (onOpenPaper != null) {
                ButtonPair {
                    OutlineButton(HealthWords.CLOSE, Modifier.heightIn(min = 48.dp), onClick = onClose)
                    OutlineButton(HealthWords.OPEN_PDF, Modifier.heightIn(min = 48.dp)) { onClose(); onOpenPaper() }
                }
            } else {
                OutlineButton(HealthWords.CLOSE, Modifier.fillMaxWidth().heightIn(min = 48.dp), onClick = onClose)
            }
        }
    }
}
