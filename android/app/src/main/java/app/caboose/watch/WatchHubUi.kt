package app.caboose.watch

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.actions.ActionsStore
import app.caboose.data.Prefs
import app.caboose.remind.PlainReminder
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.HealthWords
import app.caboose.remind.Reminders
import app.caboose.shop.GiftLook
import app.caboose.shop.OneFieldSheet
import app.caboose.shop.PriceWatches
import app.caboose.shop.ShopAlert
import app.caboose.shop.ShopDesk
import app.caboose.shop.ShopGift
import app.caboose.shop.ShopWatch
import app.caboose.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

internal data class UnifiedPriceState(
    val items: List<WatchUiRules.PriceItemInput> = emptyList(),
    val giftWatchCount: Int = 0,
    val paused: Boolean = false,
)

/** Projects existing PriceWatch rows into unified Watching views with zero duplicate DB or engine. */
@OptIn(ExperimentalCoroutinesApi::class)
@Composable
internal fun rememberUnifiedPriceItems(): UnifiedPriceState {
    val ctx = LocalContext.current
    val dao = remember { ShopDesk.dao(ctx) }
    val todayStart = remember { LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() }
    val shoppingPaused by remember {
        dao.shoppingFlow().flatMapLatest { f ->
            if (f == null || f.state != Folder.KEPT) flowOf(false)
            else dao.pageFlow(f.id).flatMapLatest { p -> flowOf(p?.paused == true) }
        }
    }.collectAsStateWithLifecycle(false)
    val priceStates by remember {
        combine(
            dao.priceWatchesFlow(),
            dao.allWatchesFlow(),
            dao.latestPricesFlow(),
            dao.dealsSinceFlow(todayStart),
        ) { ws, pages, prices, deals ->
            val by = pages.groupBy { it.groupId }
            val latest = prices.associateBy { it.watchId }
            val drops = deals.associateBy { it.watchId }
            ws.map { PriceWatches.State(it, by[it.id].orEmpty(), latest, drops) }
        }
    }.collectAsStateWithLifecycle(emptyList())
    val alerts by remember { dao.allAlertsFlow() }.collectAsStateWithLifecycle(emptyList())
    val gifts by remember { dao.allGiftsFlow() }.collectAsStateWithLifecycle(emptyList())
    return remember(priceStates, alerts, gifts, shoppingPaused) {
        val giftWatchIds = gifts.filter { it.state == ShopGift.IDEA && GiftLook.of(it.look).own }.map { it.watchId }.toSet()
        val items = priceStates.map { s ->
            val w = s.watch
            val cheaper = s.on.count { it.id in s.drops }
            val hasAlert = s.on.any { p -> alerts.any { it.watchId == p.id && it.state == ShopAlert.ASKED } }
            val lastChecked = s.on.maxOfOrNull { it.checkedAt } ?: 0L
            WatchUiRules.PriceItemInput(
                id = w.id,
                title = w.name,
                state = w.state,
                line = s.row,
                cheaperCount = cheaper,
                hasAlert = hasAlert,
                pausedAll = w.state == ShopWatch.ON && shoppingPaused,
                lastCheckedAt = lastChecked,
                createdAt = w.createdAt,
                isGiftIdea = w.id in giftWatchIds,
            )
        }
        UnifiedPriceState(items, giftWatchIds.count { gid -> priceStates.any { it.watch.id == gid && it.watch.state == ShopWatch.ON } }, shoppingPaused)
    }
}

/** Global overlay host for All watches, Watch detail, and Add a watch sheet. */
@Composable
fun WatchHost(onOpenChat: (String) -> Unit, onOpenShop: () -> Unit) {
    val openHub by WatchDesk.openHub.collectAsStateWithLifecycle()
    val openWatch by WatchDesk.openWatch.collectAsStateWithLifecycle()
    val openAdd by WatchDesk.openAdd.collectAsStateWithLifecycle()
    val shopWatchOpen by ShopDesk.watchOpen.collectAsStateWithLifecycle()
    val shopDealOpen by ShopDesk.dealOpen.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val snack = remember { SnackbarHostState() }

    // Yield FullScreenDialog when a PriceWatch detail screen opens so Back returns right to All watches.
    if (openHub && openWatch == null && shopWatchOpen == null && shopDealOpen == null) {
        AllWatchesScreen(
            snack = snack,
            onClose = {
                WatchDesk.hubFilter.value = WatchUiRules.Filter.ALL
                WatchDesk.openHub.value = false
            },
            onOpenWatch = { WatchDesk.openWatch.value = it },
            onOpenPrice = { priceId -> ShopDesk.watchOpen.value = priceId },
            onOpenShop = {
                WatchDesk.hubFilter.value = WatchUiRules.Filter.ALL
                WatchDesk.openHub.value = false
                onOpenShop()
            },
        )
    }
    openWatch?.let { id ->
        key(id) {
            WatchDetailScreen(
                id = id,
                onClose = { WatchDesk.openWatch.value = null },
                onOpenChat = { chatId ->
                    WatchDesk.openWatch.value = null
                    WatchDesk.openHub.value = false
                    onOpenChat(chatId)
                },
            )
        }
    }
    if (openAdd) {
        AddWatchSheet(
            onDismiss = { WatchDesk.openAdd.value = false },
            onCreated = { id, _ ->
                WatchDesk.openAdd.value = false
                WatchDesk.begun.value = id
                WatchDesk.openWatch.value = id
                app.caboose.agent.ContextEngine.scope.launch(Dispatchers.IO) {
                    runCatching { WatchDesk.checkNow(ctx, id) }
                }
            },
        )
    }
}

/**
 * Compact Watching strip rendered inside Timetable between Your turn and Runs.
 * - Hidden completely when 0 watches exist.
 * - Never duplicates ACTION / BLOCKED / FAILED rows already shown in Your turn above.
 */
@Composable
fun WatchingTimetableSection(
    onAdd: () -> Unit,
    onAll: () -> Unit,
    onOpenWatch: (Long) -> Unit,
) {
    val ctx = LocalContext.current
    val dao = remember { WatchDesk.dao(ctx) }
    val allWatches by remember { dao.watchesFlow() }.collectAsStateWithLifecycle(emptyList())
    val watches = remember(allWatches) { allWatches.filter { it.state != WatchState.DRAFT } }
    val priceState = rememberUnifiedPriceItems()
    val settings by Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    val folders by remember { FolderDesk.dao(ctx).shelf() }.collectAsStateWithLifecycle(emptyList())
    val summaries = remember(watches) { watches.map { it.toSummary() } }
    val unified = remember(summaries, priceState.items) { WatchUiRules.unifiedItems(summaries, priceState.items) }
    if (unified.isEmpty()) return

    val healthFolderIds = remember(folders) { folders.filter { it.kind == Folder.HEALTH }.map { it.id }.toSet() }
    val healthLocked = AppLockUi.hides(watches.any { it.folderId in healthFolderIds })
    val unreadFyi = remember(watches) { watches.filter { it.state == WatchState.NEW } }
    val summaryText = remember(unified) { WatchUiRules.stripSummaryItems(unified) }
    val big = bigText()

    Column(
        Modifier.testTag("timetable-watching").fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (big) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    if (unreadFyi.isNotEmpty()) "Watching · ${unreadFyi.size} new" else "Watching",
                    style = T.label,
                    color = C.text2,
                    modifier = Modifier.semantics { heading() },
                )
                OutlineButton("Add a watch", Modifier.fillMaxWidth(), onClick = onAdd)
                OutlineButton("All ${unified.size} watches", Modifier.fillMaxWidth(), onClick = onAll)
            }
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (unreadFyi.isNotEmpty()) "Watching · ${unreadFyi.size} new" else "Watching",
                    style = T.label,
                    color = C.text2,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                TextAction("Add a watch", C.text, onClick = onAdd)
                TextAction("All ${unified.size}", C.text2, onClick = onAll)
            }
        }
        Panel {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (settings.watchAllPaused && watches.isNotEmpty()) {
                    Text("All watches are paused.", style = T.small, color = C.text2)
                }
                unreadFyi.take(2).forEach { w ->
                    val hidden = healthLocked && w.folderId in healthFolderIds
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = "Open watch") {
                            onOpenWatch(w.id)
                        }.semantics(mergeDescendants = true) {}.padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        WatchLampPill(WatchState.NEW, "NEW")
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                if (hidden) HealthWords.lockedTitle("Your health") else w.title,
                                style = T.bold,
                                color = C.text,
                                maxLines = upTo(1),
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                if (hidden) "Unlock to view" else WatchType.label(w.kind),
                                style = T.small,
                                color = C.text2,
                            )
                        }
                    }
                    Rule()
                }
                Text(summaryText, style = T.small, color = C.text2)
            }
        }
    }
}

/** Pushed All watches screen with normal-case ScreenBar, adaptive filter chips, and urgency groups. */
@Composable
fun AllWatchesScreen(
    snack: SnackbarHostState,
    onClose: () -> Unit,
    onOpenWatch: (Long) -> Unit,
    onOpenShop: () -> Unit,
    onOpenPrice: (Long) -> Unit = { ShopDesk.watchOpen.value = it },
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val dao = remember { WatchDesk.dao(ctx) }
    val allWatches by remember { dao.watchesFlow() }.collectAsStateWithLifecycle(emptyList())
    val watches = remember(allWatches) { allWatches.filter { it.state != WatchState.DRAFT } }
    val priceState = rememberUnifiedPriceItems()
    val folders by remember { FolderDesk.dao(ctx).shelf() }.collectAsStateWithLifecycle(emptyList())
    val settings by Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    val healthFolderIds = remember(folders) { folders.filter { it.kind == Folder.HEALTH }.map { it.id }.toSet() }
    val healthLocked = AppLockUi.hides(watches.any { it.folderId in healthFolderIds })
    val requestedFilter by WatchDesk.hubFilter.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableStateOf(requestedFilter) }
    LaunchedEffect(requestedFilter) { filter = requestedFilter }
    var showPast by rememberSaveable { mutableStateOf(false) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }

    val summaries = remember(watches) { watches.map { it.toSummary() } }
    val unified = remember(summaries, priceState.items) { WatchUiRules.unifiedItems(summaries, priceState.items) }
    val showChips = remember(unified) { WatchUiRules.showFilterChips(unified.map { it.summary }) }
    val effectiveFilter = if (showChips) filter else WatchUiRules.Filter.ALL
    val filtered = remember(unified, effectiveFilter) {
        unified.filter { WatchUiRules.matchesFilter(it.summary, effectiveFilter) }
    }
    val groups = remember(filtered) { WatchUiRules.groupedItems(filtered) }

    LaunchedEffect(Unit) {
        ShopDesk.ended.collect { did ->
            if (did != null) {
                ShopDesk.ended.value = null
                if (did.fresh) scope.launch { if (snack.offerUndo(ctx, did.said)) did.undo() }
            }
        }
    }

    FullScreenDialog(C.bg, onClose) {
        Box(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) {
            Column(Modifier.fillMaxSize()) {
                ScreenBar(
                    "All watches",
                    calm = true,
                    leading = { IconBtn(Ic.Back, "Back", onClick = onClose) },
                    actions = {
                        if (watches.isNotEmpty()) {
                            Box {
                                IconBtn(Ic.More, "More options", C.text) { menuOpen = true }
                                DropdownMenu(menuOpen, { menuOpen = false }, containerColor = C.surface) {
                                    val nextPause = !settings.watchAllPaused
                                    DropdownMenuItem(
                                        { Text(if (nextPause) "Pause all" else "Resume all", style = T.body, color = C.text) },
                                        {
                                            menuOpen = false
                                            scope.launch {
                                                WatchDesk.pauseAll(ctx, nextPause)
                                                if (snack.offerUndo(ctx, if (nextPause) "All watches paused." else "All watches resumed.")) {
                                                    WatchDesk.pauseAll(ctx, !nextPause)
                                                }
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    },
                )
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (unified.isEmpty()) {
                        EmptyAddWatch(
                            onCreated = { id ->
                                WatchDesk.begun.value = id
                                onOpenWatch(id)
                                app.caboose.agent.ContextEngine.scope.launch(Dispatchers.IO) {
                                    runCatching { WatchDesk.checkNow(ctx, id) }
                                }
                            },
                        )
                    } else {
                        if (settings.watchAllPaused && watches.isNotEmpty()) {
                            Notice(C.surface2, C.edge, { Text("All watches are paused. No background checks run.", style = T.small, color = C.text) }) {
                                TextAction("Resume all", C.text) { scope.launch { WatchDesk.pauseAll(ctx, false) } }
                            }
                        }
                        if (showChips) {
                            @OptIn(ExperimentalLayoutApi::class)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                WatchUiRules.Filter.entries.forEach { f ->
                                    val active = effectiveFilter == f
                                    Box(
                                        Modifier
                                            .heightIn(min = 48.dp)
                                            .clip(PillShape)
                                            .background(if (active) C.inv else C.surface)
                                            .border(2.dp, if (active) C.inv else C.edge, PillShape)
                                            .clickable(role = Role.RadioButton) {
                                                filter = f
                                                WatchDesk.hubFilter.value = f
                                            }
                                            .semantics { selected = active }
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(f.label, style = T.small.copy(fontWeight = FontWeight.SemiBold), color = if (active) C.onInv else C.text)
                                    }
                                }
                            }
                        }
                        if (groups.isEmpty()) {
                            Empty("Nothing in this view", "Switch filters or add a new watch.")
                        } else {
                            val hasActive = groups.any { it.first != WatchUiRules.Group.PAST }
                            groups.forEach { (group, items) ->
                                val isPast = group == WatchUiRules.Group.PAST
                                val collapsed = isPast && hasActive && !showPast
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = if (isPast && hasActive) 48.dp else 0.dp)
                                            .then(if (isPast && hasActive) Modifier.clickable(role = Role.Button) { showPast = !showPast } else Modifier)
                                            .semantics { heading() },
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Stencil("${group.title} · ${items.size}", C.text2, Modifier.weight(1f))
                                        if (isPast && hasActive) {
                                            Text(if (showPast) "Hide" else "Show", style = T.small.copy(fontWeight = FontWeight.SemiBold), color = C.text2)
                                        }
                                    }
                                    if (!collapsed) {
                                        Panel {
                                            items.forEachIndexed { idx, item ->
                                                if (idx > 0) Rule()
                                                when (item) {
                                                    is WatchUiRules.DisplayItem.Standing -> WatchListRow(
                                                        w = item.summary,
                                                        locked = healthLocked && item.summary.folderId in healthFolderIds,
                                                        onClick = { onOpenWatch(item.summary.id) },
                                                    )
                                                    is WatchUiRules.DisplayItem.Price -> WatchListRow(
                                                        w = item.summary,
                                                        locked = false,
                                                        lineOverride = item.line,
                                                        onClick = { onOpenPrice(item.priceId) },
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if (effectiveFilter == WatchUiRules.Filter.PRICES) {
                            Panel {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (priceState.giftWatchCount > 0) {
                                        Text("Gift idea watches stay in your gift lists.", style = T.small, color = C.text2)
                                    }
                                    OutlineButton("Add a price watch", Modifier.fillMaxWidth()) { ShopDesk.addWatch.value = true }
                                    OutlineButton("Open Your shopping", Modifier.fillMaxWidth(), onClick = onOpenShop)
                                }
                            }
                        }
                        PrimaryButton("Add a watch", Modifier.fillMaxWidth()) { adding = true }
                    }
                    Spacer(Modifier.height(if (snack.currentSnackbarData != null) 72.dp else 8.dp))
                }
            }
            PassingMessage(snack, Modifier.align(Alignment.BottomCenter).fillMaxWidth())
        }
    }

    if (adding) {
        AddWatchSheet(
            onDismiss = { adding = false },
            onCreated = { id, _ ->
                adding = false
                WatchDesk.begun.value = id
                onOpenWatch(id)
                app.caboose.agent.ContextEngine.scope.launch(Dispatchers.IO) {
                    runCatching { WatchDesk.checkNow(ctx, id) }
                }
            },
        )
    }
}

@Composable
private fun WatchListRow(
    w: WatchSummary,
    locked: Boolean,
    lineOverride: String? = null,
    onClick: () -> Unit,
) {
    val big = bigText()
    val line = if (locked) "Locked with Your health" else lineOverride ?: WatchUiRules.statusLine(w)
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clickable(role = Role.Button, onClickLabel = "Open watch", onClick = onClick)
            .semantics(mergeDescendants = true) {}
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (big) {
            WatchLampPill(if (locked) WatchState.ON else w.state, if (locked) "LOCKED" else WatchState.lampWord(w.state))
            Text(if (locked) "Your health watch" else w.title, style = T.bold, color = C.text)
            Text(WatchType.label(w.kind), style = T.small, color = C.text2)
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (locked) "Your health watch" else w.title, style = T.bold, color = C.text, maxLines = upTo(1), overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                WatchLampPill(if (locked) WatchState.ON else w.state, if (locked) "LOCKED" else WatchState.lampWord(w.state))
            }
            Text("${WatchType.label(w.kind)} · $line", style = T.small, color = C.text2, maxLines = upTo(2), overflow = TextOverflow.Ellipsis)
        }
        if (big) Text(line, style = T.small, color = C.text2)
    }
}

/** Empty state with headhouse arch and Slice 1 single-field Add a watch entry. */
@Composable
private fun EmptyAddWatch(onCreated: (Long) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var input by rememberSaveable { mutableStateOf("") }
    var err by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxWidth().padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(width = 72.dp, height = 56.dp).clip(ArchShape).background(C.surface2).border(2.dp, C.line, ArchShape),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(10.dp).border(2.dp, C.edge, CircleShape))
        }
        Text("No watches yet", style = T.bold.copy(fontSize = 20.sp), color = C.text)
        Text(
            "Paste a link, or type a topic, flight, or game. Caboose stays quiet until something changes.",
            style = T.body,
            color = C.text2,
        )
        Field(
            value = input,
            hint = "URL, topic, flight, or game",
            label = "What to watch",
            onChange = { input = it; err = "" },
        )
        if (err.isNotEmpty()) Text(err, style = T.small, color = C.accentText)
        PrimaryButton("Start watching", Modifier.fillMaxWidth(), enabled = input.isNotBlank() && !busy) {
            busy = true
            scope.launch {
                val parsed = WatchUiRules.parseSingleField(input)
                if (parsed == null) { err = "Enter a link, topic, flight, or game."; busy = false; return@launch }
                val activeCount = withContext(Dispatchers.IO) { WatchDesk.dao(ctx).activeNonPriceCount() }
                val plan = WatchStart.plan(
                    WatchStart.Request(
                        title = parsed.title,
                        goal = parsed.goal,
                        url = parsed.url,
                        query = parsed.query,
                        isEntity = parsed.isEntity,
                        origin = WatchStart.Origin.HUB_ADD,
                        activeNonPriceCount = activeCount,
                    )
                )
                when (plan) {
                    is WatchStart.Plan.Ready -> {
                        val id = WatchDesk.create(ctx, parsed.title, parsed.goal, plan)
                        busy = false
                        if (id != null) onCreated(id) else err = "You already have ${WatchLimits.MAX_ACTIVE_NON_PRICE} active watches."
                    }
                    is WatchStart.Plan.CapReached -> { busy = false; err = "You already have ${plan.limit} active watches." }
                    is WatchStart.Plan.BlockedByCapability -> { busy = false; err = plan.blocker }
                    is WatchStart.Plan.LinkExistingTracker -> { busy = false; err = plan.message }
                    is WatchStart.Plan.TempChatProse -> { busy = false; err = plan.message }
                }
            }
        }
    }
}

/** Pushed Watch detail screen with status, sources, timeline, dueDay reminder chip, and controls. */
@Composable
fun WatchDetailScreen(id: Long, onClose: () -> Unit, onOpenChat: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val dao = remember { WatchDesk.dao(ctx) }
    val watch by remember(id) { dao.watchFlow(id) }.collectAsStateWithLifecycle(null)
    val sources by remember(id) { dao.sourcesOfFlow(id) }.collectAsStateWithLifecycle(emptyList())
    val events by remember(id) { dao.eventsOfFlow(id) }.collectAsStateWithLifecycle(emptyList())
    val snack = remember { SnackbarHostState() }
    val w = watch ?: return
    val folderState by produceState<Pair<Long, Folder?>?>(null, w.folderId) {
        value = if (w.folderId > 0L) w.folderId to withContext(Dispatchers.IO) { FolderDesk.dao(ctx).one(w.folderId) } else 0L to null
    }
    val folderLoaded = folderState?.first == w.folderId
    val folder = folderState?.second?.takeIf { folderLoaded }
    val healthLocked = AppLockUi.hides((w.folderId > 0L && !folderLoaded) || folder?.kind == Folder.HEALTH)
    var checking by remember { mutableStateOf(false) }
    var editing by rememberSaveable(id) { mutableStateOf(false) }
    var snoozeMenu by remember { mutableStateOf(false) }
    var replacing by rememberSaveable(id) { mutableStateOf(false) }

    LaunchedEffect(id) {
        if (WatchDesk.begun.value == id) {
            WatchDesk.begun.value = null
            if (snack.offerUndo(ctx, "Watching ${w.title}")) {
                WatchDesk.stop(ctx, id)
                ActionsStore.bump()
                onClose()
            }
        }
    }
    LaunchedEffect(id, w.state) {
        if (w.state == WatchState.NEW) WatchDesk.markReadAndRecalc(ctx, id)
    }

    FullScreenDialog(C.bg, onClose) {
        Box(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) {
            Column(Modifier.fillMaxSize()) {
                ScreenBar(
                    if (healthLocked) "Your health watch" else w.title,
                    calm = true,
                    leading = { IconBtn(Ic.Back, "Back", onClick = onClose) },
                )
                if (healthLocked) {
                    Column(Modifier.weight(1f).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        WatchLampPill(WatchState.ON, "LOCKED")
                        Text(HealthWords.lockedTitle(folder?.shown.orEmpty().ifBlank { "Your health" }), style = T.bold, color = C.text)
                        PrimaryButton(HealthWords.UNLOCK, Modifier.fillMaxWidth()) { AppLockUi.unlocked(ctx, true) {} }
                    }
                } else {
                    val summary = remember(w) { w.toSummary() }
                    val eventSummaries = remember(events) { events.map { it.toSummary() } }
                    val srcSummaries = remember(sources) { sources.map { it.toSummary() } }
                    val official = sources.firstOrNull { it.slot == WatchSourceSlot.OFFICIAL }
                    val external = sources.firstOrNull { it.slot == WatchSourceSlot.EXTERNAL }
                    val partialFailure = w.kind == WatchType.COMPOUND &&
                        official?.state in setOf(WatchSourceState.BLOCKED, WatchSourceState.ON_OPEN, WatchSourceState.ENDED) &&
                        external?.state == WatchSourceState.ON
                    val isPaused = w.state == WatchState.PAUSED
                    val isSnoozed = w.state == WatchState.SNOOZED
                    val isResumable = isPaused || isSnoozed
                    val isEnded = w.state in WatchState.terminalStates
                    val entityStatus = remember(summary, eventSummaries) {
                        WatchUiRules.latestEntityStatus(summary, eventSummaries)
                    }
                    val entitySourceEv = remember(eventSummaries, entityStatus) {
                        if (entityStatus == null) null
                        else eventSummaries.firstOrNull { it.entityFacts.isNotEmpty() && it.checkedAt == entityStatus.checkedAt }
                            ?: eventSummaries.firstOrNull { it.entityFacts.isNotEmpty() }
                    }

                    Column(
                        Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        if (w.kind == WatchType.ENTITY && entityStatus != null && entityStatus.facts.isNotEmpty()) {
                            val heroLabel = if (isEnded) WatchUiRules.endedLampWord(w.terminalState) else WatchState.lampWord(w.state)
                            val heroSource = entitySourceEv?.let {
                                WatchUiRules.entitySourceLine(it.sourceKind, it.host.ifBlank { WatchPrompt.hostOf(it.url) })
                            }.orEmpty()
                            val footer = when {
                                w.state == WatchState.ENDED && w.terminalState in WatchTerminal.entityEnded ->
                                    "No more checks. Moves to Past in 7 days."
                                w.state in setOf(
                                    WatchState.PAUSED,
                                    WatchState.SNOOZED,
                                    WatchState.BLOCKED,
                                    WatchState.FAILED,
                                    WatchState.ON_OPEN,
                                    WatchState.ARCHIVED,
                                ) -> WatchUiRules.statusLine(summary, srcSummaries)
                                else -> ""
                            }
                            EntityStatusCard(
                                facts = entityStatus.facts,
                                checkedAt = if (entityStatus.checkedAt > 0L) entityStatus.checkedAt else w.lastCheckedAt,
                                state = w.state,
                                label = heroLabel,
                                title = entitySourceEv?.title?.takeIf { it.isNotBlank() && it != w.title }.orEmpty(),
                                sourceLine = heroSource,
                                quote = entitySourceEv?.quote.orEmpty(),
                                disclaimer = if (isEnded) "No live gate or belt alerts." else WatchEntity.promiseDisclaimer(isIos = false),
                                footerNote = footer,
                            )
                            if (!isEnded) {
                                Panel {
                                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(
                                            "${WatchUiRules.cadenceLine(summary)} · ${WatchUiRules.notifyLabel(w.notifyPolicy)} · ${WatchUiRules.followUpLabel(w.followUpMode)}",
                                            style = T.small,
                                            color = C.text2,
                                        )
                                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Text("Event-day checks (every ${WatchLimits.EVENT_DAY_INTERVAL_HOURS}h)", style = T.body, color = C.text, modifier = Modifier.weight(1f))
                                            Switch(w.eventDayChecks, onCheckedChange = { on -> scope.launch { WatchDesk.setEventDayChecks(ctx, id, on) } })
                                        }
                                    }
                                }
                            }
                        } else {
                            Panel {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        WatchLampPill(
                                            w.state,
                                            if (isEnded && w.kind == WatchType.ENTITY) WatchUiRules.endedLampWord(w.terminalState) else WatchState.lampWord(w.state),
                                        )
                                        Text(WatchType.label(w.kind), style = T.small, color = C.text2)
                                    }
                                    Text(WatchUiRules.statusLine(summary, srcSummaries), style = T.body, color = C.text)
                                    Text(WatchUiRules.checkedLabel(w.lastCheckedAt, System.currentTimeMillis()), style = T.small, color = C.text2)
                                    Text(
                                        "${WatchUiRules.cadenceLine(summary)} · ${WatchUiRules.notifyLabel(w.notifyPolicy)} · ${WatchUiRules.followUpLabel(w.followUpMode)}",
                                        style = T.small,
                                        color = C.text2,
                                    )
                                    if (w.kind == WatchType.ENTITY) {
                                        Text(WatchEntity.promiseDisclaimer(isIos = false), style = T.small, color = C.text2)
                                        if (!isEnded) {
                                            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Text("Event-day checks (every ${WatchLimits.EVENT_DAY_INTERVAL_HOURS}h)", style = T.body, color = C.text, modifier = Modifier.weight(1f))
                                                Switch(w.eventDayChecks, onCheckedChange = { on -> scope.launch { WatchDesk.setEventDayChecks(ctx, id, on) } })
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        if (partialFailure) {
                            Panel(border = C.amber, fill = C.amberBg) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("Official page unavailable", style = T.bold, color = C.text)
                                    Text("External search is still active. Choose how to continue.", style = T.small, color = C.text2)
                                    ButtonPair {
                                        OutlineButton("Keep search only") { scope.launch { WatchDesk.keepSearchOnly(ctx, id) } }
                                        PrimaryButton("Replace link") { replacing = true }
                                    }
                                }
                            }
                        }

                        val checkIn = remember(summary, eventSummaries) {
                            WatchStillRules.evaluate(listOf(summary), eventSummaries, LocalDate.now())
                        }
                        val openCheckInEventId = remember(events) {
                            events.firstOrNull { it.kind == WatchEventKind.CHECK_IN && it.doneAt == 0L }?.id ?: 0L
                        }
                        if (checkIn != null) {
                            Panel(Modifier.testTag("watch-check-in-panel")) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    WatchLampPill(WatchState.ON, "CHECK IN")
                                    Text(checkIn.title, style = T.bold, color = C.text)
                                    Text(WatchStillRules.explanation(checkIn.why), style = T.small, color = C.text2)
                                    PrimaryButton("Keep watching", Modifier.fillMaxWidth()) {
                                        scope.launch {
                                            val undo = WatchDesk.keepStillWatching(ctx, id, openCheckInEventId)
                                            if (undo != null && snack.offerUndo(ctx, "Still watching")) undo()
                                        }
                                    }
                                    ButtonPair {
                                        OutlineButton("Pause") {
                                            scope.launch {
                                                val undo = WatchDesk.pauseStillWatching(ctx, id, openCheckInEventId)
                                                if (undo != null && snack.offerUndo(ctx, "Watch paused")) undo()
                                            }
                                        }
                                        OutlineButton("Stop", color = C.accentText) {
                                            scope.launch {
                                                val undo = WatchDesk.stopStillWatching(ctx, id, openCheckInEventId)
                                                if (undo != null && snack.offerUndo(ctx, "Stopped ${w.title}")) undo()
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        if (!isEnded) {
                            val followUpAvail = WatchFollowUpRules.availability(
                                isHealthLocked = folder?.kind == Folder.HEALTH,
                                officialUrl = official?.url.orEmpty(),
                                temporaryChat = false,
                                hasNetwork = WatchDesk.hasNetwork(ctx),
                            )
                            FollowUpModePicker(
                                selectedMode = w.followUpMode,
                                availability = followUpAvail,
                            ) { nextMode ->
                                scope.launch { WatchDesk.setFollowUpMode(ctx, id, nextMode) }
                            }
                        }

                        if (w.goal.isNotBlank()) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Stencil("Goal", C.text2)
                                Text(w.goal, style = T.body, color = C.text)
                            }
                        }

                        if (sources.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Stencil("Sources", C.text2)
                                Panel {
                                    sources.forEachIndexed { idx, s ->
                                        if (idx > 0) Rule()
                                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Stencil(if (s.slot == WatchSourceSlot.EXTERNAL) "External" else "Official", C.text2)
                                                WatchLampPill(
                                                    when (s.state) {
                                                        WatchSourceState.BLOCKED -> WatchState.BLOCKED
                                                        WatchSourceState.ON_OPEN -> WatchState.ON_OPEN
                                                        WatchSourceState.FAILED -> WatchState.FAILED
                                                        WatchSourceState.ENDED -> WatchState.ENDED
                                                        else -> WatchState.ON
                                                    }
                                                )
                                            }
                                            if (s.url.isNotBlank()) Text(s.url, style = T.mono.copy(fontSize = 13.sp), color = C.text)
                                            if (s.query.isNotBlank()) Text("Search: \"${s.query}\"", style = T.body, color = C.text)
                                            if (s.discoveredFeedUrl.isNotBlank()) Text("Feed: ${s.discoveredFeedUrl}", style = T.small, color = C.text2)
                                            if (s.discoveredIndexUrl.isNotBlank()) Text("Log index: ${s.discoveredIndexUrl}", style = T.small, color = C.text2)
                                        }
                                    }
                                }
                            }
                        }

                        // Action controls (48dp touch targets)
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (isEnded) {
                                ButtonPair {
                                    OutlineButton("Replace link") { replacing = true }
                                    PrimaryButton("Watch again") {
                                        scope.launch {
                                            if (WatchDesk.watchAgain(ctx, id)) {
                                                ActionsStore.bump()
                                            } else {
                                                snack.showSnackbar("You already have ${WatchLimits.MAX_ACTIVE_NON_PRICE} active watches.")
                                            }
                                        }
                                    }
                                }
                            } else {
                                PrimaryButton(if (checking) "Checking..." else "Check now", Modifier.fillMaxWidth(), enabled = !checking && !isResumable) {
                                    if (isResumable) return@PrimaryButton
                                    checking = true
                                    scope.launch {
                                        try { WatchDesk.checkNow(ctx, id) } finally { checking = false }
                                    }
                                }
                                ButtonPair {
                                    OutlineButton(if (isResumable) "Resume" else "Pause") {
                                        scope.launch {
                                            if (isResumable) {
                                                if (WatchDesk.resume(ctx, id)) {
                                                    ActionsStore.bump()
                                                } else {
                                                    snack.showSnackbar("You already have ${WatchLimits.MAX_ACTIVE_NON_PRICE} active watches.")
                                                }
                                            } else {
                                                WatchDesk.pause(ctx, id)
                                                ActionsStore.bump()
                                            }
                                        }
                                    }
                                    Box {
                                        OutlineButton("Snooze", Modifier.fillMaxWidth()) { snoozeMenu = true }
                                        DropdownMenu(snoozeMenu, { snoozeMenu = false }, containerColor = C.surface) {
                                            DropdownMenuItem({ Text("1 day", style = T.body, color = C.text) }, {
                                                snoozeMenu = false
                                                scope.launch {
                                                    WatchDesk.snooze(ctx, id, System.currentTimeMillis() + 86_400_000L)
                                                    ActionsStore.bump()
                                                    snack.showSnackbar("Snoozed for 1 day. No checks run until then.")
                                                }
                                            })
                                            DropdownMenuItem({ Text("1 week", style = T.body, color = C.text) }, {
                                                snoozeMenu = false
                                                scope.launch {
                                                    WatchDesk.snooze(ctx, id, System.currentTimeMillis() + 7L * 86_400_000L)
                                                    ActionsStore.bump()
                                                    snack.showSnackbar("Snoozed for 1 week. No checks run until then.")
                                                }
                                            })
                                        }
                                    }
                                }
                            }
                            ButtonPair {
                                OutlineButton("Change settings") { editing = true }
                                OutlineButton("Ask about this") {
                                    scope.launch {
                                        val chatId = WatchChatLinks.askAbout(ctx, id)
                                        if (chatId != null) onOpenChat(chatId)
                                    }
                                }
                            }
                            if (!isEnded) {
                                OutlineButton("Stop watching", Modifier.fillMaxWidth(), color = C.accentText) {
                                    scope.launch {
                                        WatchDesk.stop(ctx, id)
                                        ActionsStore.bump()
                                        if (snack.offerUndo(ctx, "Stopped ${w.title}")) {
                                            WatchDesk.undoStop(ctx, id)
                                            ActionsStore.bump()
                                        }
                                    }
                                }
                            }
                        }

                        // Timeline
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Stencil("Timeline", C.text2, Modifier.semantics { heading() })
                            if (events.isEmpty()) {
                                Text("No checks recorded yet.", style = T.small, color = C.text2)
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    events.forEach { ev ->
                                        WatchTimelineRow(
                                            ev = ev,
                                            watchTitle = w.title,
                                            watchKind = w.kind,
                                            watchTerminalState = w.terminalState,
                                            snack = snack,
                                            onDone = {
                                                scope.launch {
                                                    val undo = WatchDesk.markEventDoneAndRecalc(ctx, ev.id)
                                                    if (undo != null && snack.offerUndo(ctx, "Marked done")) undo()
                                                }
                                            },
                                            onRemind = { dueDay ->
                                                val remindAt = WatchUiRules.remindAtMillis(dueDay) ?: return@WatchTimelineRow
                                                scope.launch {
                                                    Reminders.add(ctx, PlainReminder(text = "${w.title}: ${ev.title}", at = remindAt))
                                                    snack.showSnackbar("Reminder set.")
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(if (snack.currentSnackbarData != null) 72.dp else 8.dp))
                    }
                }
            }
            PassingMessage(snack, Modifier.align(Alignment.BottomCenter).fillMaxWidth())
        }
    }

    if (editing) {
        WatchSettingsSheet(
            watch = w,
            sources = sources,
            onDismiss = { editing = false },
            onSaved = { _, _, _, _, _, _, _ -> editing = false },
        )
    }
    if (replacing) {
        OneFieldSheet(
            title = "Replace official link",
            label = "New link",
            hint = "https://kestrel.example/log",
            note = "Caboose resets the baseline on the new page without losing past updates.",
            start = sources.firstOrNull { it.slot == WatchSourceSlot.OFFICIAL }?.url.orEmpty(),
            main = "Save link",
            onClose = { replacing = false },
            fault = { if (WatchUiRules.openableUrl(it).isEmpty()) "Enter a link starting with https://." else null },
        ) { newUrl ->
            replacing = false
            scope.launch {
                WatchDesk.replaceOfficialUrl(ctx, id, newUrl)
                app.caboose.agent.ContextEngine.scope.launch(Dispatchers.IO) { runCatching { WatchDesk.checkNow(ctx, id) } }
            }
        }
    }
}

@Composable
private fun WatchTimelineRow(
    ev: WatchEventRow,
    watchTitle: String,
    watchKind: String,
    watchTerminalState: String,
    snack: SnackbarHostState,
    onDone: () -> Unit,
    onRemind: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = when (ev.kind) {
        WatchEventKind.ACTION -> if (ev.doneAt > 0L) WatchState.ON else WatchState.NEEDS_YOU
        WatchEventKind.FYI -> WatchState.NEW
        WatchEventKind.BLOCKED -> WatchState.BLOCKED
        WatchEventKind.FAILED -> WatchState.FAILED
        WatchEventKind.ENDED -> WatchState.ENDED
        else -> WatchState.ON
    }
    val endTerminal = if (ev.kind == WatchEventKind.ENDED) {
        ev.dedupKey.substringAfterLast(':', "").takeIf { it in WatchTerminal.entityEnded }
            ?: if (watchKind == WatchType.ENTITY) watchTerminalState else ""
    } else ""
    val word = when {
        ev.kind == WatchEventKind.BASELINE -> "BASELINE"
        ev.kind == WatchEventKind.CHECK_IN && ev.doneAt > 0L -> "DONE"
        ev.kind == WatchEventKind.CHECK_IN -> "CHECK IN"
        ev.kind == WatchEventKind.ACTION && ev.doneAt > 0L -> "DONE"
        ev.kind == WatchEventKind.ACTION -> "ACTION"
        ev.kind == WatchEventKind.FYI -> "NEW"
        ev.kind == WatchEventKind.BLOCKED -> "BLOCKED"
        ev.kind == WatchEventKind.FAILED -> "FAILED"
        ev.kind == WatchEventKind.ENDED -> WatchUiRules.endedLampWord(endTerminal)
        else -> "ON"
    }
    val evFacts = remember(watchKind, ev.entityFactsJson) {
        if (watchKind == WatchType.ENTITY) WatchEntityFacts.of(ev.entityFactsJson) else emptyList()
    }
    val isEnded = ev.kind == WatchEventKind.ENDED
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(top = 6.dp)) {
            Box(Modifier.size(10.dp).border(2.dp, C.edge, CircleShape))
            Box(Modifier.width(2.dp).height(44.dp).background(C.line))
        }
        Panel(
            Modifier.weight(1f),
            border = if (isEnded) C.edge else C.line,
            fill = if (isEnded) C.surface2 else C.surface,
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    WatchLampPill(state, word)
                    Text(WatchUiRules.sourceTag(ev.sourceKind), style = T.small, color = C.text2)
                }
                Text(ev.title, style = T.bold, color = C.text)
                if (evFacts.isNotEmpty()) EntityFactGrid(evFacts, onEndedGround = isEnded)
                if (ev.quote.isNotBlank()) Text("\"${ev.quote}\"", style = T.body, color = C.text)
                Text(
                    listOfNotNull(
                        ev.host.ifBlank { WatchPrompt.hostOf(ev.url) }.ifBlank { null },
                        WatchUiRules.checkedLabel(ev.checkedAt, System.currentTimeMillis()),
                    ).joinToString(" · "),
                    style = T.small,
                    color = C.text2,
                )
                if (ev.kind == WatchEventKind.ACTION && ev.doneAt == 0L) {
                    val url = WatchUiRules.openableUrl(ev.url)
                    ButtonPair {
                        OutlineButton("Done", spoken = "Done: $watchTitle", onClick = onDone)
                        if (url.isNotEmpty()) {
                            PrimaryButton("Open page") {
                                if (!openExternalUrl(ctx, url)) scope.launch { snack.showSnackbar("Could not open that page.") }
                            }
                        }
                    }
                    val remind = WatchUiRules.remindLabel(ev.dueDay)
                    if (remind.isNotEmpty()) {
                        OutlineButton(remind, Modifier.fillMaxWidth()) { onRemind(ev.dueDay) }
                    }
                } else if (WatchUiRules.openableUrl(ev.url).isNotEmpty() && ev.kind != WatchEventKind.BASELINE && ev.kind != WatchEventKind.CHECK_IN) {
                    OutlineButton("Open page", Modifier.fillMaxWidth()) {
                        if (!openExternalUrl(ctx, ev.url)) scope.launch { snack.showSnackbar("Could not open that page.") }
                    }
                }
                val followUp = remember(ev.followUpJson) { WatchFollowUp.of(ev.followUpJson) }
                if (followUp != null) {
                    WatchFollowUpCard(
                        followUp = followUp,
                        watchTitle = watchTitle,
                        eventTitle = ev.title,
                        snack = snack,
                        showDueDay = followUp.dueDay.isNotBlank() && followUp.dueDay != ev.dueDay,
                        onRemind = onRemind,
                    )
                }
            }
        }
    }
}

/** 1-field Add a watch sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddWatchSheet(onDismiss: () -> Unit, onCreated: (Long, String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var input by rememberSaveable { mutableStateOf("") }
    var err by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = wholeSheet(),
        containerColor = C.bg,
        contentColor = C.text,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
    ) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Display("Add a watch", 28)
            Text("Paste a link or enter a topic, flight, or game. Caboose checks quietly and tells you only when something matters.", style = T.small, color = C.text2)
            Field(input, "URL, topic, flight, or game", label = "What to watch") { input = it; err = "" }
            if (err.isNotEmpty()) Text(err, style = T.small, color = C.accentText)
            ButtonPair {
                OutlineButton("Cancel", onClick = onDismiss)
                PrimaryButton("Start watching", enabled = input.isNotBlank() && !busy) {
                    busy = true
                    scope.launch {
                        val parsed = WatchUiRules.parseSingleField(input)
                        if (parsed == null) { err = "Enter a link, topic, flight, or game."; busy = false; return@launch }
                        val activeCount = withContext(Dispatchers.IO) { WatchDesk.dao(ctx).activeNonPriceCount() }
                        val plan = WatchStart.plan(
                            WatchStart.Request(
                                title = parsed.title,
                                goal = parsed.goal,
                                url = parsed.url,
                                query = parsed.query,
                                isEntity = parsed.isEntity,
                                origin = WatchStart.Origin.HUB_ADD,
                                activeNonPriceCount = activeCount,
                            )
                        )
                        when (plan) {
                            is WatchStart.Plan.Ready -> {
                                val id = WatchDesk.create(ctx, parsed.title, parsed.goal, plan)
                                busy = false
                                if (id != null) onCreated(id, parsed.title)
                                else err = "You already have ${WatchLimits.MAX_ACTIVE_NON_PRICE} active watches."
                            }
                            is WatchStart.Plan.CapReached -> { busy = false; err = "You already have ${plan.limit} active watches." }
                            is WatchStart.Plan.BlockedByCapability -> { busy = false; err = plan.blocker }
                            is WatchStart.Plan.LinkExistingTracker -> { busy = false; err = plan.message }
                            is WatchStart.Plan.TempChatProse -> { busy = false; err = plan.message }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Customize / Change settings sheet: edits What to watch, Goal, External search toggle + query,
 * notification policy pill, and follow-up mode. No standalone Private watch lock toggle.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WatchSettingsSheet(
    watch: WatchRow,
    sources: List<WatchSourceRow>,
    onDismiss: () -> Unit,
    onSaved: (url: String, externalEnabled: Boolean, query: String, goal: String, title: String, policy: String, followUp: String) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val official = sources.firstOrNull { it.slot == WatchSourceSlot.OFFICIAL }
    val external = sources.firstOrNull { it.slot == WatchSourceSlot.EXTERNAL }
    var title by rememberSaveable(watch.id) { mutableStateOf(watch.title) }
    var officialUrl by rememberSaveable(watch.id) { mutableStateOf(official?.url.orEmpty()) }
    var goal by rememberSaveable(watch.id) { mutableStateOf(watch.goal) }
    var extEnabled by rememberSaveable(watch.id) { mutableStateOf(watch.externalEnabled || (official == null && !external?.query.isNullOrBlank())) }
    var query by rememberSaveable(watch.id) { mutableStateOf(external?.query.orEmpty()) }
    var policy by rememberSaveable(watch.id) { mutableStateOf(watch.notifyPolicy) }
    var followUp by rememberSaveable(watch.id) { mutableStateOf(watch.followUpMode) }
    var eventDayChecks by rememberSaveable(watch.id) { mutableStateOf(watch.eventDayChecks) }
    val isHealthFolder by produceState(false, watch.folderId) {
        value = watch.folderId > 0L && withContext(Dispatchers.IO) { FolderDesk.dao(ctx).one(watch.folderId)?.kind == Folder.HEALTH }
    }
    val followUpAvail = WatchFollowUpRules.availability(
        isHealthLocked = isHealthFolder,
        officialUrl = officialUrl,
        temporaryChat = false,
        hasNetwork = WatchDesk.hasNetwork(ctx),
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = wholeSheet(),
        containerColor = C.bg,
        contentColor = C.text,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
    ) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().imePadding(),
        ) {
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Display("Watch settings", 28)
                Field(title, "Watch name", label = "Name") { title = it }
                Field(officialUrl, "https://kestrel.example/log", label = "Official page (optional)") { officialUrl = it }
                Field(goal, "What changes matter to you", label = "Goal", singleLine = false) { goal = it }
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("External search", style = T.bold, color = C.text)
                        Text("Off by default for link-only watches.", style = T.small, color = C.text2)
                    }
                    Switch(extEnabled || officialUrl.isBlank(), onCheckedChange = { extEnabled = it }, enabled = officialUrl.isNotBlank() && watch.kind != WatchType.ENTITY)
                }
                if (extEnabled || officialUrl.isBlank() || watch.kind == WatchType.ENTITY) {
                    Field(query, "Search words", label = "Search query") { query = it }
                }
                if (watch.kind == WatchType.ENTITY) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Event-day checks (every ${WatchLimits.EVENT_DAY_INTERVAL_HOURS}h)", style = T.body, color = C.text, modifier = Modifier.weight(1f))
                        Switch(eventDayChecks, onCheckedChange = { eventDayChecks = it })
                    }
                }
                Stencil("Notices", C.text2)
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        WatchNotifyPolicy.ESSENTIAL to "Essential updates",
                        WatchNotifyPolicy.ACTION_ONLY to "Action needed only",
                        WatchNotifyPolicy.QUIET to "Quiet",
                    ).forEach { (key, label) ->
                        val active = policy == key
                        Box(
                            Modifier
                                .heightIn(min = 48.dp)
                                .clip(PillShape)
                                .background(if (active) C.inv else C.surface)
                                .border(2.dp, if (active) C.inv else C.edge, PillShape)
                                .clickable(role = Role.RadioButton) { policy = key }
                                .semantics { selected = active }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(label, style = T.small.copy(fontWeight = FontWeight.SemiBold), color = if (active) C.onInv else C.text)
                        }
                    }
                }
                FollowUpModePicker(
                    selectedMode = followUp,
                    availability = followUpAvail,
                    onSelect = { followUp = it },
                )
                Text(
                    WatchUiRules.disclosure(officialUrl, extEnabled, officialUrl.isBlank()),
                    style = T.small,
                    color = C.text2,
                )
            }
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                ButtonPair {
                    OutlineButton("Cancel", onClick = onDismiss)
                    PrimaryButton("Save") {
                        scope.launch {
                            val ext = if (officialUrl.isBlank() || watch.kind == WatchType.ENTITY) true else extEnabled
                            val effectiveFollowUp = WatchFollowUpRules.effectiveMode(followUp, followUpAvail)
                            WatchDesk.updateSettings(
                                ctx = ctx,
                                id = watch.id,
                                title = title,
                                goal = goal,
                                officialUrl = officialUrl,
                                externalEnabled = ext,
                                query = query,
                                notifyPolicy = policy,
                                followUpMode = effectiveFollowUp,
                                eventDayChecks = eventDayChecks,
                            )
                            val savedFollowUp = withContext(Dispatchers.IO) { WatchDesk.dao(ctx).watch(watch.id)?.followUpMode } ?: effectiveFollowUp
                            onSaved(officialUrl.trim(), ext && officialUrl.isNotBlank(), query.trim(), goal.trim(), title.trim().ifBlank { watch.title }, policy, savedFollowUp)
                        }
                    }
                }
            }
        }
    }
}
