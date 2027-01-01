package app.caboose.watch

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.ExperimentalLayoutApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.actions.ActionsStore
import app.caboose.data.AppDb
import app.caboose.data.Message
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.HealthWords
import app.caboose.mail.MailBuilder
import app.caboose.remind.PlainReminder
import app.caboose.remind.Reminders
import app.caboose.share.ShareFiles
import app.caboose.shop.ShopText
import app.caboose.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Single lamp paired with one unambiguous uppercase word across all watch surfaces. */
@Composable
fun WatchLampPill(state: String, label: String = WatchState.lampWord(state), modifier: Modifier = Modifier) {
    val filled = when (state) {
        WatchState.NEW -> C.green
        WatchState.NEEDS_YOU, WatchState.READING -> C.amber
        WatchState.BLOCKED, WatchState.FAILED -> C.accent
        else -> null
    }
    val textColor = when (state) {
        WatchState.NEW -> C.green
        WatchState.NEEDS_YOU, WatchState.READING -> C.amberText
        WatchState.BLOCKED, WatchState.FAILED -> C.accentText
        else -> C.text2
    }
    Row(
        modifier.semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (filled != null) {
            Lamp(filled)
        } else {
            Box(Modifier.size(9.dp).border(2.dp, C.edge, CircleShape))
        }
        Text(
            label,
            style = T.mono.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
            color = textColor,
            softWrap = bigText() || label.contains('·'),
        )
    }
}

private val FactTileShape = RoundedCornerShape(10.dp)

/** Compact grid of up to 3 verified entity status facts (row at normal text, stacked rows at 200%). */
@Composable
fun EntityFactGrid(
    facts: List<WatchEntityFact>,
    onEndedGround: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val shown = remember(facts) { WatchEntityFacts.sanitize(facts) }
    if (shown.isEmpty()) return
    val tileFill = if (onEndedGround) C.bg else C.surface2
    if (bigText()) {
        Column(
            modifier.fillMaxWidth().testTag("entity-fact-grid"),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            shown.forEach { fact ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(FactTileShape)
                        .background(tileFill)
                        .border(1.dp, C.line, FactTileShape)
                        .semantics(mergeDescendants = true) {}
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Stencil(fact.label, C.text2)
                    Text(fact.value, style = T.bold, color = C.text)
                }
            }
        }
    } else {
        Row(
            modifier.fillMaxWidth().height(IntrinsicSize.Min).testTag("entity-fact-grid"),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            shown.forEach { fact ->
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(FactTileShape)
                        .background(tileFill)
                        .border(1.dp, C.line, FactTileShape)
                        .semantics(mergeDescendants = true) {}
                        .padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Stencil(fact.label, C.text2)
                    Text(fact.value, style = T.bold.copy(fontSize = 15.sp, lineHeight = 20.sp), color = C.text)
                }
            }
        }
    }
}

/**
 * Structured status card for entity watches (flight, game, conference).
 * Uses neutral hollow ENDED lamp for completed states, honest Checked time, no live gate/belt claims,
 * and falls back cleanly (renders nothing) when no verified facts are available.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EntityStatusCard(
    facts: List<WatchEntityFact>,
    checkedAt: Long,
    state: String,
    modifier: Modifier = Modifier,
    label: String = if (state == WatchState.ENDED) "ENDED" else WatchState.lampWord(state),
    title: String = "",
    sourceLine: String = "",
    quote: String = "",
    disclaimer: String = "",
    footerNote: String = "",
    nowMs: Long = System.currentTimeMillis(),
    onClick: (() -> Unit)? = null,
) {
    val shown = remember(facts) { WatchEntityFacts.sanitize(facts) }
    if (shown.isEmpty()) return
    val isEnded = state in WatchState.terminalStates
    val fill = if (isEnded) C.surface2 else C.surface
    val border = if (isEnded) C.edge else C.line
    val headerMod = if (onClick != null) {
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = "Open watch details", onClick = onClick)
    } else {
        Modifier.fillMaxWidth()
    }
    Column(
        modifier
            .testTag("entity-status-card")
            .fillMaxWidth()
            .clip(CardShape)
            .background(fill)
            .border(2.dp, border, CardShape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(headerMod.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                WatchLampPill(state, label)
                Text(WatchUiRules.checkedLabel(checkedAt, nowMs), style = T.small, color = C.text2)
            }
            if (title.isNotBlank()) {
                Text(title, style = T.bold.copy(fontSize = 18.sp, lineHeight = 24.sp), color = C.text)
            }
        }
        EntityFactGrid(shown, onEndedGround = isEnded)
        if (quote.isNotBlank()) {
            Text("\"$quote\"", style = T.body, color = C.text)
        }
        if (sourceLine.isNotBlank()) {
            Text("Source: $sourceLine", style = T.small, color = C.text2)
        }
        if (footerNote.isNotBlank()) {
            Text(footerNote, style = T.small, color = C.text2)
        }
        if (disclaimer.isNotBlank()) {
            Text(disclaimer, style = T.small, color = C.text2)
        }
    }
}

internal fun openExternalUrl(ctx: Context, url: String): Boolean {
    val safe = WatchUiRules.openableUrl(url)
    if (safe.isEmpty()) return false
    return runCatching {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(safe)))
    }.isSuccess
}

internal fun openOrCopyMailDraft(ctx: Context, f: WatchFollowUp): Boolean {
    val uri = MailBuilder.mailto(
        to = if (f.mailTo.isBlank()) emptyList() else listOf(f.mailTo),
        subject = f.mailSubject,
        body = f.mailBody,
    )
    if (ShareFiles.start(ctx, Intent(Intent.ACTION_SENDTO, Uri.parse(uri)), false)) return true
    copyMailDraft(ctx, f)
    return false
}

internal fun copyMailDraft(ctx: Context, f: WatchFollowUp) {
    val text = buildString {
        if (f.mailTo.isNotBlank()) append("To: ").append(f.mailTo).append('\n')
        if (f.mailSubject.isNotBlank()) append("Subject: ").append(f.mailSubject).append('\n')
        if (isNotEmpty()) append('\n')
        append(f.mailBody)
    }
    ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("", text))
}

/** Per-watch follow-up mode picker: Report updates (default) vs Report and look deeper (opt-in). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FollowUpModePicker(
    selectedMode: String,
    availability: WatchFollowUpRules.Availability,
    onSelect: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Stencil("Follow-up", C.text2)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val options = if (availability.hideOption) {
                listOf(WatchFollowUpMode.REPORT to "Report updates")
            } else {
                listOf(
                    WatchFollowUpMode.REPORT to "Report updates",
                    WatchFollowUpMode.REPORT_DEEP to "Report and look deeper",
                )
            }
            options.forEach { (key, label) ->
                val enabled = key == WatchFollowUpMode.REPORT || availability.allowed
                val active = (if (availability.allowed) selectedMode else WatchFollowUpMode.REPORT) == key
                Box(
                    Modifier
                        .heightIn(min = 48.dp)
                        .clip(PillShape)
                        .background(if (active) C.inv else C.surface)
                        .border(2.dp, if (active) C.inv else if (enabled) C.edge else C.line, PillShape)
                        .clickable(enabled = enabled, role = Role.RadioButton) { onSelect(key) }
                        .semantics { selected = active }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        style = T.small.copy(fontWeight = FontWeight.SemiBold),
                        color = when {
                            active -> C.onInv
                            enabled -> C.text
                            else -> C.text3
                        },
                    )
                }
            }
        }
        if (!availability.allowed && availability.reason.isNotBlank()) {
            Text(availability.reason, style = T.small, color = C.text2)
        }
    }
}

/** Renders the bounded read-only follow-up result and any prepared next step (portal, reminder, unsent mail draft). */
@Composable
fun WatchFollowUpCard(
    followUp: WatchFollowUp,
    watchTitle: String,
    eventTitle: String,
    snack: SnackbarHostState? = null,
    showDueDay: Boolean = true,
    onRemind: (String) -> Unit = {},
) {
    if (!followUp.hasContent) return
    val portal = WatchUiRules.openableUrl(followUp.actionUrl)
    val remind = if (showDueDay && followUp.dueDay.isNotBlank()) WatchUiRules.remindLabel(followUp.dueDay) else ""
    if (followUp.skippedReason.isBlank() && followUp.summary.isBlank() && portal.isEmpty() && remind.isEmpty() && !followUp.hasMailDraft) return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    Column(
        Modifier.testTag("watch-follow-up-card").fillMaxWidth().clip(CardShape).background(C.surface2).border(1.dp, C.line, CardShape).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (followUp.skippedReason.isNotBlank()) {
            Stencil("Look deeper skipped", C.text2)
            Text(followUp.skippedReason, style = T.small, color = C.text2)
            return@Column
        }
        Stencil(WatchFollowUpRules.sourceLine(followUp), C.text2)
        if (followUp.summary.isNotBlank()) {
            Text(followUp.summary, style = T.body, color = C.text)
        }
        if (portal.isNotEmpty()) {
            OutlineButton(followUp.actionUrlLabel.ifBlank { "Open portal" }, Modifier.fillMaxWidth()) {
                if (!openExternalUrl(ctx, portal)) scope.launch { snack?.showSnackbar("Could not open that page.") }
            }
        }
        if (remind.isNotEmpty()) {
            OutlineButton(remind, Modifier.fillMaxWidth()) { onRemind(followUp.dueDay) }
        }
        if (followUp.hasMailDraft) {
            Column(
                Modifier.fillMaxWidth().clip(CardShape).background(C.surface).border(1.dp, C.edge, CardShape).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                WatchLampPill(WatchState.DRAFT, "UNSENT DRAFT")
                if (followUp.mailTo.isNotBlank()) Text("To: ${followUp.mailTo}", style = T.small, color = C.text2)
                if (followUp.mailSubject.isNotBlank()) Text(followUp.mailSubject, style = T.bold, color = C.text)
                if (followUp.mailBody.isNotBlank()) {
                    Text(followUp.mailBody, style = T.small, color = C.text, maxLines = upTo(4), overflow = TextOverflow.Ellipsis)
                }
                ButtonPair {
                    OutlineButton("Copy draft", spoken = "Copy draft for $watchTitle") {
                        copyMailDraft(ctx, followUp)
                        scope.launch { snack?.showSnackbar("Draft copied.") }
                    }
                    PrimaryButton("Open mail app", spoken = "Open mail draft for $eventTitle") {
                        if (!openOrCopyMailDraft(ctx, followUp)) {
                            scope.launch { snack?.showSnackbar("No mail app found. Draft copied.") }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Dedicated client-owned WATCH DRAFT / Auto mode Undo receipt card in chat (never `ui_show`).
 */
@Composable
fun WatchDraftCardRow(m: Message, temporary: Boolean, snack: SnackbarHostState? = null) {
    if (temporary) return
    val note = remember(m.content) { WatchDraftNote.of(m.content) } ?: return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val dao = remember { WatchDesk.dao(ctx) }
    val liveWatch by remember(note.watchId) { dao.watchFlow(note.watchId) }.collectAsStateWithLifecycle(null)
    val liveSources by remember(note.watchId) { dao.sourcesOfFlow(note.watchId) }.collectAsStateWithLifecycle(emptyList())
    val folderId = liveWatch?.folderId ?: 0L
    val folderState by produceState<Pair<Long, Folder?>?>(null, folderId) {
        value = if (folderId > 0L) folderId to withContext(Dispatchers.IO) { FolderDesk.dao(ctx).one(folderId) } else 0L to null
    }
    val folderLoaded = folderState?.first == folderId
    val folder = folderState?.second?.takeIf { folderLoaded }
    val healthLocked = AppLockUi.hides((folderId > 0L && !folderLoaded) || folder?.kind == Folder.HEALTH)
    var editing by rememberSaveable(note.watchId) { mutableStateOf(false) }

    val title = liveWatch?.title ?: note.title
    val goal = liveWatch?.goal ?: note.goal
    val kind = liveWatch?.kind ?: note.kind
    val notifyPolicy = liveWatch?.notifyPolicy ?: note.notifyPolicy
    val followUpMode = liveWatch?.followUpMode ?: note.followUpMode
    val official = liveSources.firstOrNull { it.slot == WatchSourceSlot.OFFICIAL }
    val external = liveSources.firstOrNull { it.slot == WatchSourceSlot.EXTERNAL }
    val officialUrl = official?.url?.ifBlank { note.officialUrl } ?: note.officialUrl
    val feedFound = official?.discoveredFeedUrl?.isNotBlank() == true || note.feedDiscovered
    val indexFound = official?.discoveredIndexUrl?.isNotBlank() == true || note.indexDiscovered
    val extOn = (liveWatch?.externalEnabled ?: note.externalEnabled) || (officialUrl.isBlank() && !external?.query.isNullOrBlank())
    val query = external?.query?.ifBlank { note.query } ?: note.query
    val lw = liveWatch
    val effectiveState = when {
        note.state == "cancelled" || lw?.terminalState == WatchTerminal.STOPPED -> "cancelled"
        note.state == "watching" || (lw != null && lw.state != WatchState.DRAFT) -> "watching"
        else -> WatchState.DRAFT
    }

    fun updateMsg(next: WatchDraftNote) {
        scope.launch(Dispatchers.IO) { AppDb.get(ctx).dao().update(m.copy(content = next.encode())) }
    }

    if (healthLocked) {
        Column(
            Modifier.testTag("card-watch-draft").fillMaxWidth().padding(start = gutter()).clip(CardShape).background(C.surface).border(2.dp, C.line, CardShape).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            WatchLampPill(WatchState.ON, "LOCKED")
            Text(HealthWords.lockedTitle(folder?.shown.orEmpty().ifBlank { "Your health" }), style = T.bold, color = C.text)
            OutlineButton(HealthWords.UNLOCK, Modifier.fillMaxWidth()) { AppLockUi.unlocked(ctx, true) {} }
        }
        return
    }

    Column(Modifier.fillMaxWidth().padding(start = gutter()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Column(
            Modifier.testTag("card-watch-draft").fillMaxWidth().clip(CardShape).background(C.surface).border(2.dp, C.line, CardShape).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (effectiveState == "watching") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    WatchLampPill(liveWatch?.state ?: WatchState.READING, if (liveWatch?.state == WatchState.READING) "READING" else "WATCHING")
                    if (note.autoMode) Stencil("AUTO MODE", C.amberText)
                    else if (note.toolAlways) Stencil("ALWAYS", C.text2)
                }
                Text(title, style = T.bold.copy(fontSize = 18.sp, lineHeight = 24.sp), color = C.text)
                Text(goal, style = T.body, color = C.text2)
                ButtonPair {
                    OutlineButton("Undo", spoken = "Undo watch $title") {
                        scope.launch {
                            WatchDesk.stop(ctx, note.watchId)
                            ActionsStore.bump()
                            updateMsg(note.copy(state = "cancelled"))
                            snack?.showSnackbar("Stopped $title.")
                        }
                    }
                    OutlineButton("Open watch", spoken = "Open watch $title") { WatchDesk.openWatch.value = note.watchId }
                }
            } else if (effectiveState == "cancelled") {
                WatchLampPill(WatchState.ENDED, "NOT WATCHING")
                Text("Not watching $title.", style = T.body, color = C.text2)
            } else {
                WatchLampPill(WatchState.DRAFT, "WATCH · DRAFT")
                Text(title, style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text)
                if (goal.isNotBlank()) Text("Goal: $goal", style = T.body, color = C.text)
                if (officialUrl.isNotBlank()) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Stencil("Official", C.text2)
                        Text(officialUrl, style = T.mono.copy(fontSize = 13.sp), color = C.text)
                        val foundBits = listOfNotNull("feed".takeIf { feedFound }, "log index".takeIf { indexFound })
                        if (foundBits.isNotEmpty()) {
                            Text("${foundBits.joinToString(" + ")} discovered", style = T.small, color = C.text2)
                        }
                    }
                }
                if (extOn && query.isNotBlank()) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Stencil("External", C.text2)
                        Text("Search: \"$query\"", style = T.body, color = C.text)
                    }
                }
                val summary = liveWatch?.toSummary() ?: WatchSummary(
                    id = note.watchId, title = title, goal = goal, kind = kind, state = WatchState.DRAFT,
                    notifyPolicy = notifyPolicy, followUpMode = followUpMode, externalEnabled = extOn,
                )
                Text(
                    listOf(
                        WatchUiRules.cadenceLine(summary),
                        WatchUiRules.notifyLabel(notifyPolicy),
                        WatchUiRules.followUpLabel(followUpMode),
                    ).joinToString(" · "),
                    style = T.small,
                    color = C.text2,
                )
                if (kind == WatchType.ENTITY) {
                    Text(WatchEntity.promiseDisclaimer(isIos = false), style = T.small, color = C.text2)
                }
                val followUpAvail = WatchFollowUpRules.availability(
                    isHealthLocked = folder?.kind == Folder.HEALTH,
                    officialUrl = officialUrl,
                    temporaryChat = temporary,
                    hasNetwork = WatchDesk.hasNetwork(ctx),
                )
                FollowUpModePicker(
                    selectedMode = followUpMode,
                    availability = followUpAvail,
                ) { nextMode ->
                    scope.launch {
                        if (WatchDesk.setFollowUpMode(ctx, note.watchId, nextMode)) {
                            updateMsg(note.copy(followUpMode = nextMode))
                        }
                    }
                }
                OutlineButton("Change settings", Modifier.fillMaxWidth(), spoken = "Change settings for $title") { editing = true }
                ButtonPair {
                    OutlineButton("Not now", spoken = "Not now, $title") {
                        scope.launch {
                            WatchDesk.delete(ctx, note.watchId)
                            ActionsStore.bump()
                            updateMsg(note.copy(state = "cancelled"))
                        }
                    }
                    PrimaryButton("Start watching", spoken = "Start watching $title") {
                        scope.launch {
                            val ok = WatchDesk.startDraft(ctx, note.watchId)
                            if (ok) {
                                updateMsg(note.copy(state = "watching"))
                                ActionsStore.bump()
                                app.caboose.agent.ContextEngine.scope.launch(Dispatchers.IO) {
                                    runCatching { WatchDesk.checkNow(ctx, note.watchId) }
                                }
                            } else {
                                snack?.showSnackbar("You already have ${WatchLimits.MAX_ACTIVE_NON_PRICE} active watches.")
                            }
                        }
                    }
                }
            }
        }
        if (effectiveState == WatchState.DRAFT) {
            Text(
                WatchUiRules.disclosure(officialUrl, extOn, kind == WatchType.TOPIC || kind == WatchType.ENTITY),
                style = T.small,
                color = C.text2,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }

    if (editing) {
        val currentWatch = liveWatch ?: WatchRow(
            id = note.watchId, title = title, goal = goal, kind = kind, state = WatchState.DRAFT,
            notifyPolicy = notifyPolicy, followUpMode = followUpMode, externalEnabled = extOn,
            createdAt = note.at, updatedAt = note.at,
        )
        WatchSettingsSheet(
            watch = currentWatch,
            sources = liveSources,
            onDismiss = { editing = false },
            onSaved = { updatedUrl, updatedExt, updatedQuery, updatedGoal, updatedTitle, updatedPolicy, updatedFollowUp ->
                editing = false
                updateMsg(
                    note.copy(
                        title = updatedTitle,
                        goal = updatedGoal,
                        officialUrl = updatedUrl,
                        externalEnabled = updatedExt,
                        query = updatedQuery,
                        notifyPolicy = updatedPolicy,
                        followUpMode = updatedFollowUp,
                    )
                )
            },
        )
    }
}

/**
 * Dedicated client-owned WATCH UPDATE card in chat (never `ui_show`).
 * Header tap opens Watch detail; max 2 side-by-side buttons (Done left, Open page right; stacked at 200%).
 */
@Composable
fun WatchUpdateCardRow(m: Message, snack: SnackbarHostState? = null) {
    val note = remember(m.content) { WatchUpdateNote.of(m.content) } ?: return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val dao = remember { WatchDesk.dao(ctx) }
    val liveWatch by remember(note.watchId) { dao.watchFlow(note.watchId) }.collectAsStateWithLifecycle(null)
    val liveEvents by remember(note.watchId) { dao.eventsOfFlow(note.watchId) }.collectAsStateWithLifecycle(emptyList())
    val folderId = liveWatch?.folderId ?: 0L
    val folderState by produceState<Pair<Long, Folder?>?>(null, folderId) {
        value = if (folderId > 0L) folderId to withContext(Dispatchers.IO) { FolderDesk.dao(ctx).one(folderId) } else 0L to null
    }
    val folderLoaded = folderState?.first == folderId
    val folder = folderState?.second?.takeIf { folderLoaded }
    val healthLocked = AppLockUi.hides((folderId > 0L && !folderLoaded) || folder?.kind == Folder.HEALTH)
    if (healthLocked) {
        Column(
            Modifier.testTag("card-watch-update").fillMaxWidth().padding(start = gutter()).clip(CardShape).background(C.surface).border(2.dp, C.line, CardShape).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            WatchLampPill(WatchState.ON, "LOCKED")
            Text(HealthWords.lockedTitle(folder?.shown.orEmpty().ifBlank { "Your health" }), style = T.bold, color = C.text)
            OutlineButton(HealthWords.UNLOCK, Modifier.fillMaxWidth()) { AppLockUi.unlocked(ctx, true) {} }
        }
        return
    }

    val liveEv = liveEvents.firstOrNull { it.id == note.eventId && note.eventId > 0L }
    val isDone = note.done || (liveEv?.doneAt ?: 0L) > 0L
    val isPaused = liveWatch?.state == WatchState.PAUSED
    val resolvedKind = note.watchKind.ifBlank { liveWatch?.kind.orEmpty() }
    val isEntity = resolvedKind == WatchType.ENTITY
    val effectiveTerminal = if (note.kind == WatchEventKind.ENDED) {
        note.terminalState.ifBlank { if (isEntity) liveWatch?.terminalState.orEmpty() else "" }
    } else ""
    val shownEntityFacts = remember(isEntity, note.entityFacts, liveEv?.entityFactsJson) {
        if (!isEntity) emptyList()
        else WatchEntityFacts.sanitize(
            note.entityFacts.ifEmpty { liveEv?.entityFactsJson?.let(WatchEntityFacts::of).orEmpty() }
        )
    }
    val lampState = when (note.kind) {
        WatchEventKind.ACTION -> if (isDone) WatchState.ON else WatchState.NEEDS_YOU
        WatchEventKind.FYI -> WatchState.NEW
        WatchEventKind.BLOCKED -> WatchState.BLOCKED
        WatchEventKind.FAILED -> WatchState.FAILED
        WatchEventKind.ENDED -> WatchState.ENDED
        else -> WatchState.ON
    }
    val statusWord = when {
        note.kind == WatchEventKind.ACTION && isDone -> "DONE"
        note.kind == WatchEventKind.ACTION -> "ACTION"
        note.kind == WatchEventKind.FYI -> "NEW"
        note.kind == WatchEventKind.BLOCKED -> "BLOCKED"
        note.kind == WatchEventKind.FAILED -> "FAILED"
        note.kind == WatchEventKind.ENDED -> WatchUiRules.endedLampWord(effectiveTerminal)
        else -> "NEW"
    }
    val url = WatchUiRules.openableUrl(note.url)
    val proseOnly = WatchUiRules.isProseFallback(note)
    val isEndedCard = note.kind == WatchEventKind.ENDED
    val cardFill = if (isEndedCard) C.surface2 else C.surface
    val cardBorder = if (isEndedCard) C.edge else C.line
    val resolvedHost = note.host.ifBlank { WatchPrompt.hostOf(note.url) }
    val meta = listOfNotNull(
        if (isEntity) WatchUiRules.entitySourceLine(note.sourceKind, resolvedHost) else WatchUiRules.sourceTag(note.sourceKind),
        if (!isEntity) resolvedHost.ifBlank { null } else null,
        if (note.checkedAt > 0L) WatchUiRules.checkedLabel(note.checkedAt, System.currentTimeMillis()) else null,
    ).joinToString(" · ")

    // Calm prose fallback when quote and verified entity facts are absent (C5).
    if (proseOnly && note.kind == WatchEventKind.FYI && shownEntityFacts.isEmpty()) {
        Column(
            Modifier.testTag("card-watch-prose").fillMaxWidth().padding(start = gutter()).clip(CardShape).background(C.surface).border(1.dp, C.line, CardShape).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            WatchLampPill(lampState, statusWord)
            Text("${note.watchTitle}: ${note.title}", style = T.body, color = C.text)
            if (meta.isNotEmpty()) Text(meta, style = T.small, color = C.text2)
            OutlineButton("Open watch", Modifier.fillMaxWidth(), spoken = "Open watch ${note.watchTitle}") {
                WatchDesk.openWatch.value = note.watchId
            }
        }
        return
    }

    Column(
        Modifier.testTag("card-watch-update").fillMaxWidth().padding(start = gutter()).clip(CardShape).background(cardFill).border(2.dp, cardBorder, CardShape).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = "Open watch details") {
                WatchDesk.openWatch.value = note.watchId
            }.semantics(mergeDescendants = true) {},
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WatchLampPill(lampState, statusWord, Modifier.weight(1f))
                Text("Details", style = T.small.copy(fontWeight = FontWeight.SemiBold), color = C.text2)
            }
            Text("${note.watchTitle} · ${note.title}", style = T.bold.copy(fontSize = 18.sp, lineHeight = 24.sp), color = C.text)
        }
        if (shownEntityFacts.isNotEmpty()) {
            EntityFactGrid(shownEntityFacts, onEndedGround = isEndedCard)
        }
        if (note.quote.isNotBlank()) {
            Text("\"${note.quote}\"", style = T.body, color = C.text)
        }
        if (meta.isNotEmpty()) Text(meta, style = T.small, color = C.text2)
        if (isEntity && (isEndedCard || shownEntityFacts.isNotEmpty())) {
            Text(
                if (isEndedCard) "No live gate or belt alerts." else WatchEntity.promiseDisclaimer(isIos = false),
                style = T.small,
                color = C.text2,
            )
        }
        if (note.externalNote.isNotBlank()) Text(note.externalNote, style = T.small, color = C.text2)
        val liveFollowUp = remember(liveEv?.followUpJson, note.followUp) {
            liveEv?.followUpJson?.let(WatchFollowUp::of) ?: note.followUp
        }
        if (liveFollowUp != null) {
            WatchFollowUpCard(
                followUp = liveFollowUp,
                watchTitle = note.watchTitle,
                eventTitle = note.title,
                snack = snack,
                showDueDay = liveFollowUp.dueDay.isNotBlank() && !isDone,
                onRemind = { dueDay ->
                    val remindAt = WatchUiRules.remindAtMillis(dueDay) ?: return@WatchFollowUpCard
                    scope.launch {
                        Reminders.add(ctx, PlainReminder(text = "${note.watchTitle}: ${note.title}", at = remindAt))
                        snack?.showSnackbar("Reminder set.")
                    }
                },
            )
        }

        when {
            note.kind == WatchEventKind.ACTION && !isDone -> ButtonPair {
                OutlineButton("Done", spoken = "Mark done: ${note.watchTitle}") {
                    scope.launch {
                        val undo = if (note.eventId > 0L) WatchDesk.markEventDoneAndRecalc(ctx, note.eventId) else null
                        AppDb.get(ctx).dao().update(m.copy(content = note.copy(done = true).encode()))
                        if (undo != null && snack?.offerUndo(ctx, "Marked done") == true) {
                            undo()
                            AppDb.get(ctx).dao().update(m.copy(content = note.copy(done = false).encode()))
                        }
                    }
                }
                if (url.isNotEmpty()) {
                    PrimaryButton("Open page", spoken = "Open page for ${note.watchTitle}") {
                        if (!openExternalUrl(ctx, url)) scope.launch { snack?.showSnackbar("Could not open that page.") }
                    }
                } else {
                    PrimaryButton("Open watch", spoken = "Open watch ${note.watchTitle}") {
                        WatchDesk.openWatch.value = note.watchId
                    }
                }
            }
            note.kind == WatchEventKind.FYI -> ButtonPair {
                OutlineButton(if (isPaused) "Resume" else "Pause", spoken = "${if (isPaused) "Resume" else "Pause"} ${note.watchTitle}") {
                    scope.launch {
                        if (isPaused) WatchDesk.resume(ctx, note.watchId) else WatchDesk.pause(ctx, note.watchId)
                        ActionsStore.bump()
                    }
                }
                if (url.isNotEmpty()) {
                    PrimaryButton("Open page", spoken = "Open page for ${note.watchTitle}") {
                        if (!openExternalUrl(ctx, url)) scope.launch { snack?.showSnackbar("Could not open that page.") }
                    }
                } else {
                    OutlineButton("Open watch", spoken = "Open watch ${note.watchTitle}") {
                        WatchDesk.openWatch.value = note.watchId
                    }
                }
            }
            note.kind == WatchEventKind.BLOCKED -> ButtonPair {
                OutlineButton("Open watch") { WatchDesk.openWatch.value = note.watchId }
                if (url.isNotEmpty()) {
                    PrimaryButton("Open page") {
                        if (!openExternalUrl(ctx, url)) scope.launch { snack?.showSnackbar("Could not open that page.") }
                    }
                } else {
                    PrimaryButton("Pause") { scope.launch { WatchDesk.pause(ctx, note.watchId); ActionsStore.bump() } }
                }
            }
            note.kind == WatchEventKind.FAILED -> ButtonPair {
                OutlineButton(if (isPaused) "Resume" else "Pause") {
                    scope.launch {
                        if (isPaused) WatchDesk.resume(ctx, note.watchId) else WatchDesk.pause(ctx, note.watchId)
                        ActionsStore.bump()
                    }
                }
                PrimaryButton("Check now") { scope.launch { WatchDesk.checkNow(ctx, note.watchId) } }
            }
            else -> OutlineButton("Open watch", Modifier.fillMaxWidth()) { WatchDesk.openWatch.value = note.watchId }
        }
    }
}

/**
 * Adaptive link share chip under the composer.
 * - `Watch this page` appears universally on every shared/pasted link (including blogs and articles).
 * - `Watch its price` and `Check this listing` appear only for shop/listing URLs.
 */
@Composable
fun SharedLinkRow(
    link: String,
    canCheck: Boolean,
    onWatchPage: () -> Unit,
    onWatchPrice: () -> Unit,
    onCheckListing: () -> Unit,
) {
    val isShop = remember(link) { WatchUiRules.isShopOrListing(link) }
    val host = remember(link) { ShopText.shopName(app.caboose.shop.Closed.hostOf(link)) }
    Column(
        Modifier.testTag("shared-link-row").fillMaxWidth().clip(CardShape).background(C.surface).border(2.dp, C.line, CardShape).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Stencil("Shared", C.text2)
        Text("A link from $host", style = T.small, color = C.text2, maxLines = upTo(1), overflow = TextOverflow.Ellipsis)
        if (isShop) {
            PrimaryButton("Watch its price", Modifier.fillMaxWidth(), onClick = onWatchPrice)
            OutlineButton("Watch this page", Modifier.fillMaxWidth(), onClick = onWatchPage)
            if (canCheck) OutlineButton("Check this listing", Modifier.fillMaxWidth(), onClick = onCheckListing)
        } else {
            PrimaryButton("Watch this page", Modifier.fillMaxWidth(), onClick = onWatchPage)
        }
    }
}
