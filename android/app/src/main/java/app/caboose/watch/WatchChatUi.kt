package app.caboose.watch

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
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
        Text(label, style = T.mono.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = textColor, softWrap = false)
    }
}

internal fun openExternalUrl(ctx: Context, url: String): Boolean {
    val safe = WatchUiRules.openableUrl(url)
    if (safe.isEmpty()) return false
    return runCatching {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(safe)))
    }.isSuccess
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
        note.kind == WatchEventKind.ENDED -> "ENDED"
        else -> "NEW"
    }
    val url = WatchUiRules.openableUrl(note.url)
    val proseOnly = WatchUiRules.isProseFallback(note)
    val meta = listOfNotNull(
        WatchUiRules.sourceTag(note.sourceKind),
        note.host.ifBlank { WatchPrompt.hostOf(note.url) }.ifBlank { null },
        if (note.checkedAt > 0L) WatchUiRules.checkedLabel(note.checkedAt, System.currentTimeMillis()) else null,
    ).joinToString(" · ")

    // Calm prose fallback when quote is absent (C5).
    if (proseOnly && note.kind == WatchEventKind.FYI) {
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
        Modifier.testTag("card-watch-update").fillMaxWidth().padding(start = gutter()).clip(CardShape).background(C.surface).border(2.dp, C.line, CardShape).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = "Open watch details") {
                WatchDesk.openWatch.value = note.watchId
            }.semantics(mergeDescendants = true) {},
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WatchLampPill(lampState, statusWord)
                Spacer(Modifier.weight(1f))
                Text("Details", style = T.small.copy(fontWeight = FontWeight.SemiBold), color = C.text2)
            }
            Text("${note.watchTitle} · ${note.title}", style = T.bold.copy(fontSize = 18.sp, lineHeight = 24.sp), color = C.text)
        }
        if (note.quote.isNotBlank()) {
            Text("\"${note.quote}\"", style = T.body, color = C.text)
        }
        if (meta.isNotEmpty()) Text(meta, style = T.small, color = C.text2)
        if (note.externalNote.isNotBlank()) Text(note.externalNote, style = T.small, color = C.text2)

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
