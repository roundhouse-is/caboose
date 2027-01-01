package app.caboose.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.agent.*
import app.caboose.data.Address
import app.caboose.data.ModelJob
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.net.PrivacyHeaders
import app.caboose.net.ProxyState
import kotlinx.coroutines.launch

/** In-memory state for a temporary-chat message awaiting redaction review. Never saved to Bundle or disk. */
internal data class PendingTempSend(
    val input: String,
    val attach: List<Attachment>,
    val mode: String,
    val count: Int,
    val about: String,
    val draft: ChatVm.TempRedactionDraft,
)

/** Pages inside the single temporary-chat privacy sheet (progressive disclosure). */
internal enum class TempPrivacyPage {
    Home,
    Switches,
    Search,
    Hidden,
    Proxy,
    Memory,
}

/** Pure formatting and state helpers shared between the temporary privacy UI and unit tests. */
internal object TempPrivacyUiLogic {
    fun pluralFacts(n: Int): String = if (n == 1) "1 saved fact" else "$n saved facts"

    fun switchesSubtitle(sw: TempChatSwitches): String = buildList {
        add(if (sw.localOnly) "Local only" else if (sw.webSearch) "Web on" else "Web off")
        if (!sw.localOnly) add(if (sw.researchAndTools) "Tools on" else "Tools off")
    }.joinToString(" · ")

    fun proxySubtitle(proxy: ProxyState): String =
        if (!proxy.configured) "No proxy · IP visible" else proxy.statusLine

    fun statusIsCalm(sw: TempChatSwitches): Boolean = sw.localOnly || !sw.webSearch

    fun totalFoundItems(draft: ChatVm.TempRedactionDraft): Int =
        draft.text.items.size + draft.attachments.values.sumOf { it.items.size }

    fun totalActiveRedactions(draft: ChatVm.TempRedactionDraft): Int =
        (if (draft.text.enabled) draft.text.count else 0) +
            draft.attachments.values.sumOf { if (it.enabled) it.count else 0 }

    fun totalRemovedItems(draft: ChatVm.TempRedactionDraft): Int =
        (if (draft.text.enabled) draft.text.items.count { it.action == RedactionAction.Remove } else 0) +
            draft.attachments.values.sumOf { p ->
                if (p.enabled) p.items.count { it.action == RedactionAction.Remove } else 0
            }

    fun needsRedactionReview(draft: ChatVm.TempRedactionDraft): Boolean =
        totalFoundItems(draft) > 0 ||
            (draft.text.enabled && draft.text.usedFallback && draft.text.fallbackNote.isNotBlank()) ||
            draft.attachments.values.any { it.enabled && it.usedFallback && it.fallbackNote.isNotBlank() }

    /** Pure preview of the outgoing text without mutating the active [RedactionSession]. */
    fun previewOutgoingText(proposal: RedactionProposal): String = proposal.apply(RedactionMap()).outgoingText

    /** Updates one message-level or attachment-level item inside [draft]. */
    fun updateTextProposal(
        draft: ChatVm.TempRedactionDraft,
        transform: (RedactionProposal) -> RedactionProposal,
    ): ChatVm.TempRedactionDraft = draft.copy(text = transform(draft.text))

    fun updateAttachmentProposal(
        draft: ChatVm.TempRedactionDraft,
        attachmentId: String,
        transform: (RedactionProposal) -> RedactionProposal,
    ): ChatVm.TempRedactionDraft {
        val current = draft.attachments[attachmentId] ?: return draft
        return draft.copy(attachments = draft.attachments + (attachmentId to transform(current)))
    }

    /** Counts distinct active placeholders present in [content]. */
    fun hiddenPlaceholderCount(content: String, map: RedactionMap): Int {
        if (content.isEmpty() || map.isEmpty) return 0
        val keys = map.placeholders().sortedByDescending { it.length }
        if (keys.isEmpty()) return 0
        val pattern = Regex(keys.joinToString("|") { Regex.escape(it) })
        return pattern.findAll(content).map { it.value }.toSet().size
    }

    fun hiddenCountLine(count: Int): String =
        if (count == 1) "1 detail hidden before send" else "$count details hidden before send"

    /** Restores placeholders for local display and flags whether any value changed. */
    fun restoredDisplay(content: String, map: RedactionMap): Pair<String, Boolean> {
        val restored = RedactionEngine.restore(content, map)
        return restored to (restored != content)
    }

    const val RESTORED_REPLY_LINE = "Restored on this phone · Mapping cleared on close"

    fun sendButtonLabel(draft: ChatVm.TempRedactionDraft): String =
        if (totalActiveRedactions(draft) > 0 || totalRemovedItems(draft) > 0) "Send with placeholders"
        else "Send as typed"

    fun copyWarningConfirmLabel(w: TempResidue.CopyShareWarning): String = when {
        w.onConfirm == null -> "OK"
        w.actionLabel != "Continue" -> w.actionLabel
        else -> when (w.kind) {
            TempResidue.ExportKind.COPY -> "Copy text"
            TempResidue.ExportKind.SHARE -> "Share"
            TempResidue.ExportKind.SAVE -> "Save"
        }
    }

    fun memoryResetLine(result: MemoryResetResult): String {
        val deleted = if (result.deletedCount == 1) "1 saved fact" else "${result.deletedCount} saved facts"
        val breakdown = if (result.deletedCount > 0) {
            " (${result.activeDeletedCount} active, ${result.turnedDownDeletedCount} turned down)"
        } else {
            ""
        }
        return "About me is set to Nothing. Deleted $deleted$breakdown. Chats and Nowledge Mem were not changed."
    }

    fun serverSummaryName(settings: Settings): String {
        val sv = settings.of(ModelJob.Chat)
        return sv.name.ifBlank { Address.host(sv.url) }.ifBlank { "Your server" }
    }

    /** Keeps Privacy pill placement identical between empty and active temporary chats for a given window width. */
    fun pillInBar(temporary: Boolean, big: Boolean, widthDp: Int): Boolean =
        temporary && !big && widthDp >= 412

    fun memSwitchAvailable(settings: Settings): Boolean = settings.memUrl.startsWith("http")

    fun pastChatsEnabled(settings: Settings): Boolean = ToolLevels.level(settings, PastChats.NAME) != "off"

    fun withPastChatsEnabled(settings: Settings, on: Boolean): Settings =
        ToolLevels.set(settings, PastChats.NAME, if (on) "ask" else "off")

    fun tempSearchAllowed(temporary: Boolean, sw: TempChatSwitches): Boolean =
        !temporary || sw.effectiveWebSearch

    fun tempToolsAllowed(temporary: Boolean, sw: TempChatSwitches): Boolean =
        !temporary || sw.effectiveTools

    fun searchStatusSummary(snap: TempChatPrivacySnapshot): String = when {
        snap.switches.localOnly -> "Local only is on. Search and network calls are off."
        !snap.switches.webSearch -> "Search is off. Tap Privacy to see what still leaves this phone or change switches."
        else -> "Search: ${snap.searchCard.selected.label}. ${snap.searchCard.ipNote}"
    }
}

/** Header Privacy (i) pill with >=48 dp touch target and full screen-reader label (#478). */
@Composable
internal fun TempPrivacyPill(
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val label = TempChatPrivacy.HEADER_LABEL
    val spoken = TempChatPrivacy.HEADER_A11Y
    Box(
        modifier
            .heightIn(min = 48.dp)
            .testTag("temp-privacy-button")
            .clip(PillShape)
            .focusRing(PillShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = spoken }
            .padding(horizontal = 2.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .heightIn(min = 38.dp)
                .clip(PillShape)
                .background(C.surface)
                .border(1.5.dp, C.text, PillShape)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Image(
                rememberVectorPainter(Ic.Info),
                null,
                colorFilter = ColorFilter.tint(C.text),
                modifier = Modifier.size(minOf(iconSize(18), 24.dp)),
            )
            Text(
                label,
                style = T.small.copy(fontWeight = FontWeight.Bold),
                color = C.text,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** One short live status line directly under the temporary chat header (#478, #479). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TempStatusLine(
    snap: TempChatPrivacySnapshot,
    showPrivacyPill: Boolean = false,
    onOpenPrivacy: () -> Unit,
) {
    val lamp = if (TempPrivacyUiLogic.statusIsCalm(snap.switches)) C.green else C.amber
    Column(
        Modifier
            .fillMaxWidth()
            .background(C.surface2)
            .testTag("temp-status-line")
            .padding(start = 16.dp, end = 16.dp, bottom = if (showPrivacyPill) 6.dp else 0.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .focusRing(RoundedCornerShape(8.dp))
                .clickable(role = Role.Button, onClickLabel = "Open privacy details", onClick = onOpenPrivacy)
                .padding(vertical = 8.dp)
                .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Lamp(lamp, size = 8.dp)
            Text(
                snap.statusLine,
                style = T.small.copy(fontWeight = FontWeight.SemiBold),
                color = C.text,
                modifier = Modifier.weight(1f),
            )
        }
        if (showPrivacyPill) {
            TempPrivacyPill(onClick = onOpenPrivacy)
        }
    }
}

/** Calm empty state for temporary chats (#478, #479, #481, #482). */
@Composable
internal fun TempEmptyState(
    settings: Settings,
    snap: TempChatPrivacySnapshot,
    compact: Boolean,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (!compact) {
            Box(
                Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(C.surface)
                    .border(2.dp, C.text, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    rememberVectorPainter(Ic.ChatTemp),
                    null,
                    colorFilter = ColorFilter.tint(C.text),
                    modifier = Modifier.size(28.dp),
                )
            }
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                "Nothing is saved here.",
                style = T.bold.copy(fontSize = 22.sp, lineHeight = 27.sp),
                color = C.text,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                "Ask your question. Your messages stay in memory only and clear when you close this chat.",
                style = T.small,
                color = C.text2,
            )
        }
        Panel(border = C.line, fill = C.surface) {
            Column(
                Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Stencil("Server & search", C.text2)
                Text(
                    "AI server: ${TempPrivacyUiLogic.serverSummaryName(settings)} (retention set by server)",
                    style = T.small.copy(fontWeight = FontWeight.SemiBold),
                    color = C.text,
                )
                Text(
                    TempPrivacyUiLogic.searchStatusSummary(snap),
                    style = T.small,
                    color = C.text2,
                )
            }
        }
        Panel(border = C.edge, fill = C.surface2) {
            Text(
                "Automatic protection: ${snap.metadataNote} Preview covered when you switch apps.",
                style = T.small,
                color = C.text,
                modifier = Modifier.padding(12.dp),
            )
        }
    }
}

/** Single progressive-disclosure sheet backing Privacy, This chat, Search provider, What is hidden?, Proxy, and Memory summary. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TempPrivacySheet(
    vm: ChatVm,
    app: AppVm,
    snap: TempChatPrivacySnapshot,
    startPage: TempPrivacyPage = TempPrivacyPage.Home,
    onConnections: (String) -> Unit,
    onClose: () -> Unit,
) {
    val s by app.settings.collectAsStateWithLifecycle()
    val memorySummary by vm.memorySummary.collectAsStateWithLifecycle()
    var stack by remember { mutableStateOf(listOf(startPage)) }
    val page = stack.last()
    val scope = rememberCoroutineScope()
    var resetResult by remember { mutableStateOf<MemoryResetResult?>(null) }

    LaunchedEffect(Unit) { vm.refreshMemorySummary() }
    LaunchedEffect(page) { if (page == TempPrivacyPage.Memory) vm.refreshMemorySummary() }

    fun push(next: TempPrivacyPage) { stack = stack + next }
    fun pop() {
        if (page == TempPrivacyPage.Proxy) vm.refreshTempPrivacy()
        if (stack.size > 1) stack = stack.dropLast(1) else onClose()
    }
    val closeSheet: () -> Unit = {
        if (page == TempPrivacyPage.Proxy) vm.refreshTempPrivacy()
        onClose()
    }

    BackHandler(enabled = stack.size > 1) { pop() }

    val sheetTag = when (page) {
        TempPrivacyPage.Home -> "temp-privacy-sheet"
        TempPrivacyPage.Switches -> "temp-switches-sheet"
        TempPrivacyPage.Search -> "temp-search-card"
        TempPrivacyPage.Hidden -> "temp-hidden-explainer"
        TempPrivacyPage.Proxy -> "temp-proxy-section"
        TempPrivacyPage.Memory -> "temp-memory-sheet"
    }

    ModalBottomSheet(
        onDismissRequest = closeSheet,
        sheetState = wholeSheet(),
        containerColor = C.bg,
        contentColor = C.text,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .testTag(sheetTag)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (page) {
                TempPrivacyPage.Home -> PrivacyHomePage(
                    snap = snap,
                    memorySummary = memorySummary,
                    onClose = onClose,
                    onOpenSwitches = { push(TempPrivacyPage.Switches) },
                    onOpenSearch = { push(TempPrivacyPage.Search) },
                    onOpenHidden = { push(TempPrivacyPage.Hidden) },
                    onOpenProxy = { push(TempPrivacyPage.Proxy) },
                    onOpenMemory = { push(TempPrivacyPage.Memory) },
                )
                TempPrivacyPage.Switches -> TempSwitchesPage(
                    snap = snap,
                    onBack = ::pop,
                    onInfo = { push(TempPrivacyPage.Hidden) },
                    onWebSearch = vm::setTempWebSearch,
                    onPageReading = vm::setTempPageReading,
                    onResearchAndTools = vm::setTempResearchAndTools,
                    onLocalOnly = { vm.setTempLocalOnly(it) },
                    onRedact = vm::setTempRedact,
                    onOpenSearch = { push(TempPrivacyPage.Search) },
                    onOpenProxy = { push(TempPrivacyPage.Proxy) },
                    onPrivateMode = vm::applyPrivateMode,
                )
                TempPrivacyPage.Search -> SearchProviderCardPage(
                    settings = s,
                    snap = snap,
                    onBack = ::pop,
                    onInfo = { push(TempPrivacyPage.Proxy) },
                    onSelectRecommended = {
                        val rec = snap.searchCard.recommended
                        if (rec.kind == SearchKind.Searxng && s.searchLogin(rec.kind).url.isNotBlank()) {
                            app.prefs.update { it.copy(searchBy = rec.kind.id) }
                            SearchHub.reset()
                            vm.refreshTempPrivacy()
                        } else {
                            onClose()
                            onConnections("search")
                        }
                    },
                    onChangeProvider = {
                        onClose()
                        onConnections("search")
                    },
                    onReaderFallbacks = vm::setTempReaderFallbacks,
                    onOpenProxy = { push(TempPrivacyPage.Proxy) },
                )
                TempPrivacyPage.Hidden -> WhatIsHiddenPage(
                    onBack = ::pop,
                    onClose = onClose,
                )
                TempPrivacyPage.Proxy -> NetworkProxyPage(
                    proxy = snap.proxy,
                    currentUrl = s.tempProxyUrl,
                    onBack = ::pop,
                    onSave = { url -> vm.setTempProxyUrl(url) },
                )
                TempPrivacyPage.Memory -> MemorySummaryContent(
                    summary = memorySummary,
                    settings = s,
                    prefs = app.prefs,
                    resetResult = resetResult,
                    showBack = true,
                    onBack = ::pop,
                    onClose = onClose,
                    onReset = {
                        scope.launch {
                            resetResult = vm.resetOrdinaryMemory()
                        }
                    },
                    onPrefsChanged = {
                        vm.refreshMemorySummary()
                        vm.refreshTempPrivacy()
                    },
                )
            }
        }
    }
}

@Composable
private fun SheetHeaderRow(
    title: String,
    subtitle: String,
    onBack: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (onBack != null) {
            IconBtn(Ic.Back, "Back", C.text, onClick = onBack)
        }
        Column(
            Modifier
                .weight(1f)
                .padding(top = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                title,
                style = T.bold.copy(fontSize = 20.sp, lineHeight = 25.sp),
                color = C.text,
                modifier = Modifier.semantics { heading() },
            )
            if (subtitle.isNotBlank()) {
                Text(subtitle, style = T.small, color = C.text2)
            }
        }
        if (trailing != null) trailing()
    }
}

@Composable
private fun PrivacyGroupCard(
    title: String,
    items: List<String>,
    lamp: Color,
    border: Color,
    fill: Color,
) {
    Panel(border = border, fill = fill) {
        Column(
            Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Lamp(lamp, size = 8.dp)
                Stencil(title, C.text)
            }
            items.forEach { line ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Text("·", style = T.small.copy(fontWeight = FontWeight.Bold), color = C.text)
                    Text(line, style = T.small, color = C.text, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun DisclosureRow(
    title: String,
    subtitle: String = "",
    tag: String = "",
    onClick: () -> Unit,
) {
    Panel(border = C.line, fill = C.surface) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .focusRing(CardShape)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = T.bold.copy(fontSize = 15.sp), color = C.text)
                if (subtitle.isNotBlank()) {
                    Text(subtitle, style = T.small, color = C.text2)
                }
            }
            if (tag.isNotEmpty()) {
                StatusTag(tag, C.line, C.surface2)
            }
            Image(
                rememberVectorPainter(Ic.Chevron),
                null,
                colorFilter = ColorFilter.tint(C.text2),
                modifier = Modifier.size(minOf(iconSize(18), 24.dp)),
            )
        }
    }
}

@Composable
private fun StatusTag(text: String, border: Color, fill: Color) {
    Box(
        Modifier
            .clip(PillShape)
            .background(fill)
            .border(1.5.dp, border, PillShape)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text,
            style = T.small.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
            color = C.text,
            maxLines = 1,
        )
    }
}

@Composable
private fun PrivacyHomePage(
    snap: TempChatPrivacySnapshot,
    memorySummary: MemorySummary?,
    onClose: () -> Unit,
    onOpenSwitches: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenHidden: () -> Unit,
    onOpenProxy: () -> Unit,
    onOpenMemory: () -> Unit,
) {
    SheetHeaderRow(
        title = "Temporary chat privacy",
        subtitle = "Read in 10 seconds. No hidden history on this phone.",
        trailing = { IconBtn(Ic.Close, "Close", C.text, onClick = onClose) },
    )
    PrivacyGroupCard(
        title = "Stays on this phone",
        items = snap.staysOnPhone + snap.metadataNote,
        lamp = C.green,
        border = C.green,
        fill = C.greenBg,
    )
    PrivacyGroupCard(
        title = "Can leave this phone",
        items = snap.canLeavePhone,
        lamp = C.amber,
        border = C.amber,
        fill = C.amberBg,
    )
    PrivacyGroupCard(
        title = "Still limited",
        items = snap.stillLimited + "Copy or share sends text outside this chat.",
        lamp = C.text2,
        border = C.line,
        fill = C.surface,
    )
    DisclosureRow(
        title = "Switches for this chat",
        subtitle = TempPrivacyUiLogic.switchesSubtitle(snap.switches),
        onClick = onOpenSwitches,
    )
    if (snap.searchCard.visible) {
        DisclosureRow(
            title = "Search provider",
            subtitle = "${snap.searchCard.selected.label} · ${if (snap.searchCard.freePageReadersOff) "Readers off" else "Readers on"}",
            onClick = onOpenSearch,
        )
    }
    DisclosureRow(
        title = "What is hidden?",
        subtitle = "Hidden first vs still leaves",
        onClick = onOpenHidden,
    )
    DisclosureRow(
        title = "Network & proxy",
        subtitle = TempPrivacyUiLogic.proxySubtitle(snap.proxy),
        onClick = onOpenProxy,
    )
    DisclosureRow(
        title = "Memory summary & reset",
        subtitle = memorySummary?.let { TempPrivacyUiLogic.pluralFacts(it.aboutFactCount) } ?: "Ordinary chats only",
        onClick = onOpenMemory,
    )
}

@Composable
private fun TempSwitchesPage(
    snap: TempChatPrivacySnapshot,
    onBack: () -> Unit,
    onInfo: () -> Unit,
    onWebSearch: (Boolean) -> Unit,
    onPageReading: (Boolean) -> Unit,
    onResearchAndTools: (Boolean) -> Unit,
    onLocalOnly: (Boolean) -> Unit,
    onRedact: (Boolean) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenProxy: () -> Unit,
    onPrivateMode: () -> Unit,
) {
    val sw = snap.switches
    SheetHeaderRow(
        title = "This chat",
        subtitle = "Changes apply here only.",
        onBack = onBack,
        trailing = { IconBtn(Ic.Info, "How these switches work", C.text, onClick = onInfo) },
    )
    Panel(border = C.line, fill = C.surface) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
            SwitchRow(
                title = "Web search",
                checked = sw.webSearch,
                detail = "Starts on. Remembers your last choice.",
                enabled = !sw.localOnly,
                onChange = onWebSearch,
            )
            Rule()
            SwitchRow(
                title = "Page reading",
                checked = sw.pageReading,
                detail = "Reads web pages. Free readers stay off unless enabled.",
                enabled = !sw.localOnly,
                onChange = onPageReading,
            )
            Rule()
            SwitchRow(
                title = "Research and tools",
                checked = sw.researchAndTools,
                detail = "Blocks browser, mail, images, and phone actions when off.",
                enabled = !sw.localOnly,
                onChange = onResearchAndTools,
            )
            if (sw.localOnlyAvailable) {
                Rule()
                SwitchRow(
                    title = "Local only",
                    checked = sw.localOnly,
                    detail = "On-device model ready. Nothing leaves this phone.",
                    onChange = onLocalOnly,
                )
            }
            Rule()
            SwitchRow(
                title = "Hide personal details",
                checked = sw.redact,
                detail = "Review names, emails, and IDs before send.",
                onChange = onRedact,
            )
        }
    }
    if (snap.searchCard.visible) {
        DisclosureRow(
            title = "Search provider",
            subtitle = "${snap.searchCard.selected.label} · ${snap.searchCard.ipNote}",
            onClick = onOpenSearch,
        )
    }
    DisclosureRow(
        title = "Network & proxy",
        subtitle = TempPrivacyUiLogic.proxySubtitle(snap.proxy),
        onClick = onOpenProxy,
    )
    Panel(border = C.line, fill = C.surface) {
        Column(
            Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Stencil("For ordinary chats too", C.text2)
            Text(
                "Apply these same safe defaults to new ordinary chats. Existing chats stay unchanged.",
                style = T.small,
                color = C.text2,
            )
            if (snap.privateModeActive) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Lamp(C.green, size = 8.dp)
                    Text("Private mode is active for new ordinary chats.", style = T.small.copy(fontWeight = FontWeight.Bold), color = C.text)
                }
            }
            OutlineButton(
                text = if (snap.privateModeActive) "Apply Private mode again" else "Use Private mode",
                modifier = Modifier.fillMaxWidth(),
                onClick = onPrivateMode,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchProviderCardPage(
    settings: Settings,
    snap: TempChatPrivacySnapshot,
    onBack: () -> Unit,
    onInfo: () -> Unit,
    onSelectRecommended: () -> Unit,
    onChangeProvider: () -> Unit,
    onReaderFallbacks: (Boolean) -> Unit,
    onOpenProxy: () -> Unit,
) {
    val card = snap.searchCard
    val rec = card.recommended
    val sel = card.selected
    val recSelected = sel.kind == rec.kind

    SheetHeaderRow(
        title = "Search provider",
        subtitle = "Your search words leave this phone. Pick who sees them.",
        onBack = onBack,
        trailing = { IconBtn(Ic.Info, "Search and IP details", C.text, onClick = onInfo) },
    )
    Column(
        Modifier
            .fillMaxWidth()
            .selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ProviderOptionCard(
            title = "Own ${rec.label}",
            badge = "Recommended",
            lines = listOf(rec.retentionLine, rec.trainingLine, rec.termsNote),
            selected = recSelected,
            onClick = onSelectRecommended,
        )
        if (!recSelected) {
            ProviderOptionCard(
                title = sel.label,
                badge = if (sel.isPrivate) "Private" else "",
                lines = listOf(sel.retentionLine, sel.trainingLine, sel.termsNote),
                selected = true,
                onClick = onChangeProvider,
            )
        }
    }
    Panel(border = C.line, fill = C.surface) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
            SwitchRow(
                title = "Free page readers",
                checked = !card.freePageReadersOff,
                detail = buildString {
                    append(card.freePageReaderNames.joinToString(", "))
                    append(". Keep off to limit who sees URLs.")
                    if (!snap.switches.pageReading) append(" Only used when Page reading is on.")
                },
                onChange = onReaderFallbacks,
            )
        }
    }
    Panel(border = C.amber, fill = C.amberBg) {
        Column(
            Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Lamp(C.amber, size = 8.dp)
                Stencil("IP address", C.text)
            }
            Text(card.ipNote, style = T.small, color = C.text)
            Text(card.ephemeralHeadersNote, style = T.small, color = C.text)
        }
    }
    DisclosureRow(
        title = "Proxy or relay (optional)",
        subtitle = snap.proxy.statusLine,
        onClick = onOpenProxy,
    )
    val urlSet = settings.searchLogin(rec.kind).url.isNotBlank()
    OutlineButton(
        text = if (recSelected || urlSet) "Manage search providers" else "Set up own ${rec.label}",
        modifier = Modifier.fillMaxWidth(),
        onClick = onChangeProvider,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProviderOptionCard(
    title: String,
    badge: String,
    lines: List<String>,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Panel(
        border = if (selected) C.green else C.line,
        fill = if (selected) C.greenBg else C.surface,
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .focusRing(CardShape)
                .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
                .padding(14.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .padding(top = 2.dp)
                    .size(20.dp)
                    .clip(CircleShape)
                    .border(2.dp, if (selected) C.green else C.edge, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Box(
                        Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(C.green),
                    )
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(title, style = T.bold.copy(fontSize = 15.sp), color = C.text)
                    if (badge.isNotEmpty()) StatusTag(badge, C.green, C.surface)
                }
                lines.distinct().filter { it.isNotBlank() }.forEach { line ->
                    Text(line, style = T.small, color = if (selected) C.text else C.text2)
                }
            }
        }
    }
}

@Composable
private fun WhatIsHiddenPage(
    onBack: () -> Unit,
    onClose: (() -> Unit)? = null,
) {
    SheetHeaderRow(
        title = "What is hidden?",
        subtitle = "Check the preview before sending. Automatic detection can miss unusual formats.",
        onBack = onBack,
        trailing = if (onClose != null) ({ IconBtn(Ic.Close, "Close", C.text, onClick = onClose) }) else null,
    )
    HiddenExplainerGrid()
    Panel(border = C.line, fill = C.surface) {
        Column(
            Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(RedactionEngine.MAPPING_NOTE, style = T.small.copy(fontWeight = FontWeight.Bold), color = C.text)
            Text(RedactionEngine.ATTACHMENT_IMAGE_NOTE, style = T.small, color = C.text2)
            Text(RedactionEngine.ATTACHMENT_PDF_NOTE, style = T.small, color = C.text2)
        }
    }
}

/** Two-column explainer that stacks vertically at large text so zero words clip. */
@Composable
internal fun HiddenExplainerGrid() {
    val big = bigText()
    if (big) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            HiddenColumnCard("Hidden first", RedactionEngine.hiddenFirstItems, C.green, C.greenBg, Modifier.fillMaxWidth())
            HiddenColumnCard("Still leaves", RedactionEngine.stillLeavesItems, C.amber, C.amberBg, Modifier.fillMaxWidth())
        }
    } else {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HiddenColumnCard("Hidden first", RedactionEngine.hiddenFirstItems, C.green, C.greenBg, Modifier.weight(1f))
            HiddenColumnCard("Still leaves", RedactionEngine.stillLeavesItems, C.amber, C.amberBg, Modifier.weight(1f))
        }
    }
}

@Composable
private fun HiddenColumnCard(
    title: String,
    items: List<String>,
    border: Color,
    fill: Color,
    modifier: Modifier = Modifier,
) {
    Panel(modifier = modifier, border = border, fill = fill) {
        Column(
            Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(title, style = T.small.copy(fontWeight = FontWeight.Bold), color = C.text)
            items.forEach { item ->
                Text("· $item", style = T.small, color = C.text)
            }
        }
    }
}

@Composable
private fun NetworkProxyPage(
    proxy: ProxyState,
    currentUrl: String,
    onBack: () -> Unit,
    onSave: (String) -> ProxyState,
) {
    var draft by rememberSaveable { mutableStateOf(currentUrl) }
    var feedback by remember { mutableStateOf(proxy) }
    var savedNote by remember { mutableStateOf("") }
    SheetHeaderRow(
        title = "Network & proxy",
        subtitle = "Optional user-controlled HTTP or SOCKS5 proxy for temporary chats.",
        onBack = onBack,
    )
    Panel(border = C.amber, fill = C.amberBg) {
        Column(
            Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(feedback.ipNote, style = T.small.copy(fontWeight = FontWeight.Bold), color = C.text)
            Text(PrivacyHeaders.NOTE, style = T.small, color = C.text)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Proxy address", style = T.small.copy(fontWeight = FontWeight.Bold), color = C.text)
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(C.surface)
                .border(2.dp, if (feedback.error.isNotEmpty()) C.accent else C.edge, RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 12.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (draft.isEmpty()) {
                Text("http://127.0.0.1:8080", style = T.mono, color = C.text3)
            }
            BasicTextField(
                value = draft,
                onValueChange = { draft = it },
                textStyle = T.mono.copy(color = C.text),
                cursorBrush = SolidColor(C.accent),
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = "Proxy address" },
            )
        }
        if (feedback.error.isNotEmpty()) {
            Text(feedback.error, style = T.small, color = C.accentText)
        } else if (savedNote.isNotEmpty()) {
            Text(savedNote, style = T.small.copy(fontWeight = FontWeight.SemiBold), color = C.text)
        }
    }
    ButtonPair {
        OutlineButton("Clear") {
            draft = ""
            feedback = onSave("")
            savedNote = "Proxy cleared."
        }
        PrimaryButton("Save proxy") {
            val res = onSave(draft)
            feedback = res
            savedNote = if (res.error.isEmpty()) if (res.configured) "Proxy saved." else "Proxy cleared." else ""
        }
    }
}

/** Standalone sheet for About me -> Memory summary & reset (#484). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MemorySummarySheet(
    prefs: Prefs,
    onClose: () -> Unit,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val desk = remember { MemorySummaryDesk(ctx) }
    val s by prefs.flow.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var summary by remember { mutableStateOf<MemorySummary?>(null) }
    var resetResult by remember { mutableStateOf<MemoryResetResult?>(null) }
    var rev by remember { mutableIntStateOf(0) }

    LaunchedEffect(rev) {
        summary = desk.summary()
    }

    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = wholeSheet(),
        containerColor = C.bg,
        contentColor = C.text,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .testTag("temp-memory-sheet")
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            MemorySummaryContent(
                summary = summary,
                settings = s,
                prefs = prefs,
                resetResult = resetResult,
                showBack = false,
                onBack = onClose,
                onClose = onClose,
                onReset = {
                    scope.launch {
                        val res = desk.reset()
                        resetResult = res
                        summary = res.summary
                    }
                },
                onPrefsChanged = { rev++ },
            )
        }
    }
}

@Composable
internal fun MemorySummaryContent(
    summary: MemorySummary?,
    settings: Settings,
    prefs: Prefs,
    resetResult: MemoryResetResult?,
    showBack: Boolean,
    onBack: () -> Unit,
    onClose: () -> Unit,
    onReset: () -> Unit,
    onPrefsChanged: () -> Unit,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var confirmReset by remember { mutableStateOf(false) }
    var showHelp by remember { mutableStateOf(false) }
    var showAdvanced by rememberSaveable { mutableStateOf(false) }

    SheetHeaderRow(
        title = "Memory summary",
        subtitle = summary?.tempChatIsolationNote ?: MemorySummaryDesk.TEMP_ISOLATION_NOTE,
        onBack = if (showBack) onBack else null,
        trailing = {
            Row {
                IconBtn(Ic.Info, "How memory works", C.text) { showHelp = !showHelp }
                if (!showBack) IconBtn(Ic.Close, "Close", C.text, onClick = onClose)
            }
        },
    )
    if (showHelp) {
        Panel(border = C.line, fill = C.surface2) {
            Text(
                "These items only affect ordinary chats. Temporary chats do not read or write them.",
                style = T.small,
                color = C.text,
                modifier = Modifier.padding(12.dp),
            )
        }
    }
    if (summary != null) {
        Panel(border = C.line, fill = C.surface) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                MemoryStatusRow(
                    title = "About me (ordinary chats)",
                    detail = "${summary.aboutStateLabel} · ${TempPrivacyUiLogic.pluralFacts(summary.aboutFactCount)}",
                    on = summary.aboutEnabled,
                    highlight = summary.aboutEnabled,
                )
                Rule()
                MemoryStatusRow(
                    title = "Nowledge Mem",
                    detail = summary.memStateLabel,
                    on = summary.memEnabled,
                    highlight = false,
                )
                Rule()
                MemoryStatusRow(
                    title = "Past-chat search",
                    detail = summary.pastChatsStateLabel,
                    on = summary.pastChatsEnabled,
                    highlight = false,
                )
            }
        }
    }
    if (resetResult != null) {
        Panel(border = C.green, fill = C.greenBg) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Lamp(C.green, size = 8.dp)
                    Stencil("Memory reset", C.text)
                }
                Text(TempPrivacyUiLogic.memoryResetLine(resetResult), style = T.small, color = C.text)
            }
        }
    }
    Panel(border = C.line, fill = C.surface) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Stencil("One-tap reset", C.text2)
            Text(
                MemorySummaryDesk.resetDetailLine(summary?.aboutFactCount ?: 0),
                style = T.small,
                color = C.text,
            )
            PrimaryButton(
                text = "Reset memory",
                modifier = Modifier.fillMaxWidth(),
                onClick = { confirmReset = true },
            )
        }
    }
    Panel(border = C.amber, fill = C.amberBg) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Lamp(C.amber, size = 8.dp)
                Stencil("Earlier chats at your provider", C.text)
            }
            Text(
                summary?.providerLimitNote ?: MemorySummaryDesk.PROVIDER_LIMIT_NOTE,
                style = T.small,
                color = C.text,
            )
        }
    }
    DisclosureRow(
        title = "Individual switches",
        subtitle = if (showAdvanced) "Hide" else "Advanced",
        onClick = { showAdvanced = !showAdvanced },
    )
    if (showAdvanced) {
        Panel(border = C.line, fill = C.surface) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                SwitchRow(
                    title = "About me",
                    checked = !settings.aboutOff,
                    detail = "Use saved facts in ordinary chats.",
                ) { on ->
                    prefs.update { it.copy(aboutOff = !on) }
                    onPrefsChanged()
                }
                Rule()
                SwitchRow(
                    title = "Count trips and bills",
                    checked = settings.aboutCount && !settings.aboutOff,
                    detail = "Count repeated patterns on this phone.",
                    enabled = !settings.aboutOff,
                ) { on ->
                    scope.launch {
                        InsightDesk(ctx).count(on)
                        onPrefsChanged()
                    }
                }
                Rule()
                val memReady = TempPrivacyUiLogic.memSwitchAvailable(settings)
                SwitchRow(
                    title = "Nowledge Mem",
                    checked = memReady && settings.memOn,
                    detail = if (memReady) "Read and save in ordinary chats only." else "Set up a Nowledge Mem server address first.",
                    enabled = memReady,
                ) { on ->
                    prefs.update { it.copy(memOn = on) }
                    onPrefsChanged()
                }
                Rule()
                SwitchRow(
                    title = "Past-chat search",
                    checked = TempPrivacyUiLogic.pastChatsEnabled(settings),
                    detail = "Find ordinary chats only.",
                ) { on ->
                    prefs.update { TempPrivacyUiLogic.withPastChatsEnabled(it, on) }
                    onPrefsChanged()
                }
                Rule()
                SwitchRow(
                    title = "Suggestions",
                    checked = settings.suggestionsOn,
                    detail = "Quiet cards under ordinary chat answers.",
                ) { on ->
                    prefs.update { it.copy(suggestionsOn = on) }
                    onPrefsChanged()
                }
                Rule()
                SwitchRow(
                    title = "Private browser",
                    checked = settings.privateBrowser,
                    detail = "Clear browser data after tasks.",
                ) { on ->
                    prefs.update { it.copy(privateBrowser = on) }
                    onPrefsChanged()
                }
            }
        }
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            containerColor = C.surface,
            title = { Text("Reset memory?", style = T.bold, color = C.text) },
            text = {
                Text(
                    MemorySummaryDesk.resetDetailLine(summary?.aboutFactCount ?: 0) +
                        " " + (summary?.providerLimitNote ?: MemorySummaryDesk.PROVIDER_LIMIT_NOTE),
                    style = T.body,
                    color = C.text,
                )
            },
            dismissButton = { TextAction("Cancel", C.text2) { confirmReset = false } },
            confirmButton = {
                TextAction("Reset memory") {
                    confirmReset = false
                    onReset()
                }
            },
        )
    }
}

@Composable
private fun MemoryStatusRow(
    title: String,
    detail: String,
    on: Boolean,
    highlight: Boolean,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = T.bold.copy(fontSize = 15.sp), color = C.text)
            Text(detail, style = T.small, color = C.text2)
        }
        StatusTag(
            text = if (on) "On" else "Off",
            border = if (highlight) C.amber else C.line,
            fill = if (highlight) C.amberBg else C.surface2,
        )
    }
}

/** Per-attachment opt-in Redact toggle for temporary chat documents (default OFF, #480). */
@Composable
internal fun AttachmentRedactChip(
    name: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .heightIn(min = 48.dp)
            .clip(PillShape)
            .focusRing(PillShape)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .semantics {
                contentDescription = "Redact $name"
                stateDescription = if (checked) "On" else "Off"
            }
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            Modifier
                .clip(PillShape)
                .background(if (checked) C.greenBg else C.surface2)
                .border(1.5.dp, if (checked) C.green else C.edge, PillShape)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Lamp(if (checked) C.green else C.text3, size = 7.dp)
            Text(
                if (checked) "Redact on" else "Redact off",
                style = T.small.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
                color = C.text,
                maxLines = 1,
            )
        }
    }
}

/** Calm pre-send redaction review sheet (#480). Never writes mappings to disk or SavedStateHandle. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun TempRedactionSheet(
    pending: PendingTempSend,
    attachmentNames: Map<String, String>,
    onCancel: () -> Unit,
    onConfirm: (draft: ChatVm.TempRedactionDraft, turnOffForChat: Boolean) -> Unit,
) {
    var draft by remember(pending) { mutableStateOf(pending.draft) }
    var showExplainer by remember { mutableStateOf(false) }
    var turnOffForChat by remember(pending) { mutableStateOf(!pending.draft.text.enabled) }
    var editingKey by remember { mutableStateOf<String?>(null) }
    var editValue by remember { mutableStateOf("") }

    val foundCount = TempPrivacyUiLogic.totalFoundItems(draft)
    val preview = remember(draft.text) { TempPrivacyUiLogic.previewOutgoingText(draft.text) }
    val hasImages = remember(pending.attach) { pending.attach.any { it is Attachment.Image } }
    val hasDocs = remember(pending.attach) { pending.attach.any { it is Attachment.Doc } }
    val attNotice = remember(hasImages, hasDocs) { RedactionEngine.attachmentNotice(hasImages, hasDocs) }

    ModalBottomSheet(
        onDismissRequest = onCancel,
        sheetState = wholeSheet(),
        containerColor = C.bg,
        contentColor = C.text,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .testTag("temp-redaction-sheet")
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SheetHeaderRow(
                title = if (foundCount > 0) RedactionEngine.reviewTitle(foundCount) else "Review before send",
                subtitle = "We send placeholders. We put real values back on this phone.",
                trailing = {
                    IconBtn(Ic.Info, "What is hidden?", C.text) { showExplainer = !showExplainer }
                },
            )
            if (showExplainer) {
                HiddenExplainerGrid()
            }
            val fallbackNotes = buildList {
                if (draft.text.usedFallback && draft.text.fallbackNote.isNotBlank()) add(draft.text.fallbackNote)
                draft.attachments.values.forEach { if (it.usedFallback && it.fallbackNote.isNotBlank()) add(it.fallbackNote) }
            }.distinct()
            if (fallbackNotes.isNotEmpty()) {
                Panel(border = C.amber, fill = C.amberBg) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        fallbackNotes.forEach { Text(it, style = T.small, color = C.text) }
                    }
                }
            }
            if (draft.text.items.isNotEmpty()) {
                Stencil("Message text", C.text2)
                Panel(border = C.line, fill = C.surface) {
                    Column(Modifier.fillMaxWidth()) {
                        draft.text.items.forEachIndexed { idx, item ->
                            if (idx > 0) Rule()
                            val key = "text:${item.id}"
                            RedactionItemRow(
                                item = item,
                                disabled = !draft.text.enabled,
                                editing = editingKey == key,
                                editValue = editValue,
                                onEditStart = {
                                    editingKey = key
                                    editValue = item.placeholder
                                },
                                onEditChange = { editValue = it },
                                onEditCancel = { editingKey = null },
                                onEditSave = {
                                    draft = TempPrivacyUiLogic.updateTextProposal(draft) { it.editPlaceholder(item.id, editValue) }
                                    editingKey = null
                                },
                                onToggleKeep = {
                                    val next = if (item.action == RedactionAction.Keep) RedactionAction.Redact else RedactionAction.Keep
                                    draft = TempPrivacyUiLogic.updateTextProposal(draft) { it.setAction(item.id, next) }
                                },
                                onRemove = {
                                    val next = if (item.action == RedactionAction.Remove) RedactionAction.Redact else RedactionAction.Remove
                                    draft = TempPrivacyUiLogic.updateTextProposal(draft) { it.setAction(item.id, next) }
                                },
                            )
                        }
                    }
                }
            }
            draft.attachments.forEach { (attId, prop) ->
                if (prop.items.isEmpty()) return@forEach
                Stencil(attachmentNames[attId] ?: "Attachment", C.text2)
                Panel(border = C.line, fill = C.surface) {
                    Column(Modifier.fillMaxWidth()) {
                        prop.items.forEachIndexed { idx, item ->
                            if (idx > 0) Rule()
                            val key = "att:$attId:${item.id}"
                            RedactionItemRow(
                                item = item,
                                disabled = false,
                                editing = editingKey == key,
                                editValue = editValue,
                                onEditStart = {
                                    editingKey = key
                                    editValue = item.placeholder
                                },
                                onEditChange = { editValue = it },
                                onEditCancel = { editingKey = null },
                                onEditSave = {
                                    draft = TempPrivacyUiLogic.updateAttachmentProposal(draft, attId) { it.editPlaceholder(item.id, editValue) }
                                    editingKey = null
                                },
                                onToggleKeep = {
                                    val next = if (item.action == RedactionAction.Keep) RedactionAction.Redact else RedactionAction.Keep
                                    draft = TempPrivacyUiLogic.updateAttachmentProposal(draft, attId) { it.setAction(item.id, next) }
                                },
                                onRemove = {
                                    val next = if (item.action == RedactionAction.Remove) RedactionAction.Redact else RedactionAction.Remove
                                    draft = TempPrivacyUiLogic.updateAttachmentProposal(draft, attId) { it.setAction(item.id, next) }
                                },
                            )
                        }
                    }
                }
            }
            if (preview.isNotBlank()) {
                Panel(border = C.line, fill = C.surface2) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Stencil("Preview sent", C.text2)
                        Text(preview, style = T.small, color = C.text)
                    }
                }
            }
            if (draft.text.items.isNotEmpty() || pending.draft.text.enabled) {
                Panel(border = C.line, fill = C.surface) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                        SwitchRow(
                            title = "Turn off for this chat",
                            checked = turnOffForChat,
                            detail = "Sends text as typed.",
                        ) { off ->
                            turnOffForChat = off
                            draft = TempPrivacyUiLogic.updateTextProposal(draft) { it.copy(enabled = !off) }
                        }
                    }
                }
            }
            if (attNotice.isNotBlank()) {
                Text(attNotice, style = T.small, color = C.text2)
            }
            Text(
                RedactionEngine.MAPPING_NOTE,
                style = T.small,
                color = C.text2,
                modifier = Modifier.fillMaxWidth(),
            )
            ButtonPair {
                OutlineButton("Edit message", onClick = onCancel)
                PrimaryButton(TempPrivacyUiLogic.sendButtonLabel(draft)) {
                    onConfirm(draft, turnOffForChat)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RedactionItemRow(
    item: RedactionItem,
    disabled: Boolean,
    editing: Boolean,
    editValue: String,
    onEditStart: () -> Unit,
    onEditChange: (String) -> Unit,
    onEditCancel: () -> Unit,
    onEditSave: () -> Unit,
    onToggleKeep: () -> Unit,
    onRemove: () -> Unit,
) {
    val active = !disabled && item.action == RedactionAction.Redact
    val removed = !disabled && item.action == RedactionAction.Remove
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            item.original,
            style = T.small.copy(
                textDecoration = if (active || removed) TextDecoration.LineThrough else TextDecoration.None,
            ),
            color = if (active || removed) C.text2 else C.text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            when {
                disabled -> StatusTag("Sent as typed", C.line, C.surface2)
                removed -> StatusTag("Removed", C.amber, C.amberBg)
                item.action == RedactionAction.Keep -> StatusTag("Kept", C.line, C.surface2)
                else -> {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(C.greenBg)
                            .border(1.5.dp, C.green, RoundedCornerShape(6.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(item.placeholder, style = T.mono.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = C.text)
                    }
                    Text(item.kind.label, style = T.small.copy(fontWeight = FontWeight.Bold), color = C.text)
                }
            }
        }
        if (editing && !disabled) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(C.bg)
                    .border(2.dp, C.edge, RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                BasicTextField(
                    value = editValue,
                    onValueChange = onEditChange,
                    textStyle = T.mono.copy(color = C.text),
                    cursorBrush = SolidColor(C.accent),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { contentDescription = "Placeholder for ${item.kind.label}" },
                )
            }
            ButtonPair {
                OutlineButton("Cancel", onClick = onEditCancel)
                PrimaryButton("Save", onClick = onEditSave)
            }
        } else if (!disabled) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SmallPillAction("Edit", "Edit placeholder for ${item.kind.label}", onEditStart)
                SmallPillAction(
                    if (item.action == RedactionAction.Keep) "Hide" else "Keep",
                    if (item.action == RedactionAction.Keep) "Hide ${item.kind.label}" else "Keep ${item.kind.label} as typed",
                    onToggleKeep,
                )
                SmallPillAction(
                    if (removed) "Hide" else "Remove",
                    if (removed) "Hide ${item.kind.label} with placeholder" else "Remove ${item.kind.label}",
                    onRemove,
                )
            }
        }
    }
}

@Composable
private fun SmallPillAction(label: String, spoken: String, onClick: () -> Unit) {
    Box(
        Modifier
            .heightIn(min = 48.dp)
            .clip(PillShape)
            .focusRing(PillShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = spoken }
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .heightIn(min = 38.dp)
                .clip(PillShape)
                .background(C.surface2)
                .border(1.5.dp, C.edge, PillShape)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, style = T.small.copy(fontWeight = FontWeight.Bold), color = C.text, maxLines = 1)
        }
    }
}

/** Tracks modal dialog hosts rendering [CopyShareWarningDialog] so the root host does not duplicate it. */
internal object CopyShareWarningHosts {
    var modalCount by mutableIntStateOf(0)
        private set

    fun enterModal() { modalCount++ }
    fun exitModal() { modalCount = (modalCount - 1).coerceAtLeast(0) }
    fun shouldShow(root: Boolean): Boolean = !root || modalCount == 0
    fun resetForTest() { modalCount = 0 }
}

/** Global dialog host for temporary-chat copy/share/save warnings and notices (#482). */
@Composable
internal fun CopyShareWarningDialog(root: Boolean = false) {
    if (!root) {
        DisposableEffect(Unit) {
            CopyShareWarningHosts.enterModal()
            onDispose { CopyShareWarningHosts.exitModal() }
        }
    }
    if (!CopyShareWarningHosts.shouldShow(root)) return
    val state by TempResidue.state.collectAsStateWithLifecycle()
    val warning = state.copyShareWarning ?: return
    val confirmLabel = TempPrivacyUiLogic.copyWarningConfirmLabel(warning)
    AlertDialog(
        onDismissRequest = { TempResidue.dismissCopyShareWarning() },
        containerColor = C.surface,
        modifier = Modifier.testTag("temp-copy-warning"),
        title = { Text(warning.title, style = T.bold, color = C.text) },
        text = { Text(warning.body, style = T.body, color = C.text) },
        dismissButton = if (warning.onConfirm != null) {
            { TextAction(warning.cancelLabel, C.text2) { TempResidue.dismissCopyShareWarning() } }
        } else {
            null
        },
        confirmButton = {
            TextAction(confirmLabel, if (warning.onConfirm != null) C.accentText else C.text) {
                if (warning.onConfirm != null) TempResidue.confirmCopyShareWarning()
                else TempResidue.dismissCopyShareWarning()
            }
        },
    )
}
