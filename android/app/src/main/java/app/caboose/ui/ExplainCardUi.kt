package app.caboose.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.caboose.agent.ExplainInfo
import app.caboose.folders.ExplainParse
import app.caboose.folders.FolderMail
import app.caboose.folders.HealthHub
import app.caboose.folders.HealthWords

private val COLLAPSED_KEYS = setOf("next_steps", "what_it_says", "words_explained", "questions", "reading_notes")

/**
 * Summary-first Explain this report card anchored to the first assistant message of an Explain chat.
 * Falls back gracefully to calm Markdown when canonical v2 headings are absent (legacy chats, plain answers).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExplainReportCard(
    messageKey: String,
    rawText: String,
    info: ExplainInfo?,
    paper: FolderMail?,
    region: String,
    streaming: Boolean = false,
    savedToPaper: Boolean = false,
    onCall: (String) -> Unit,
    onOpenReport: (() -> Unit)?,
    onCopy: (String) -> Unit,
    onSaveToPaper: (() -> Unit)? = null,
) {
    val parsed = remember(rawText, streaming) { ExplainParse.parse(rawText, streaming = streaming) }
    val headerLabel = remember(info, paper) {
        if (info != null) HealthHub.paperHeaderLabel(info, paper) else "Report"
    }
    var fullOpen by rememberSaveable(messageKey) { mutableStateOf(false) }
    var openKeysRaw by rememberSaveable(messageKey) { mutableStateOf("") }
    val openKeys = remember(openKeysRaw) {
        openKeysRaw.split(',').filter { it.isNotBlank() }.toSet()
    }
    fun toggleKey(key: String) {
        val next = if (key in openKeys) openKeys - key else openKeys + key
        openKeysRaw = next.joinToString(",")
    }
    fun ensureOpen(key: String) {
        if (key !in openKeys) openKeysRaw = (openKeys + key).joinToString(",")
    }

    if (fullOpen) {
        ExplainFullSheet(
            headerLabel = headerLabel,
            parsed = parsed,
            onClose = { fullOpen = false },
            onCopyAll = { onCopy(rawText) },
            onOpenReport = onOpenReport,
        )
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Urgent strip sits above Bottom line only when model line 1 starts with Urgent:.
        parsed.urgent?.let { reason ->
            UrgentCallStrip(reason = reason, region = region, onCall = onCall, onOpenReport = onOpenReport)
        }

        if (!parsed.structured) {
            Panel(border = C.edge, fill = C.surface) {
                Column(Modifier.fillMaxWidth()) {
                    ExplainCardHeader(headerLabel = headerLabel, onOpenPaper = onOpenReport)
                    Rule()
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        val fallback = parsed.fallbackText.ifBlank { if (streaming) rawText else "" }
                        if (fallback.isNotBlank()) {
                            Markdown(fallback, written = streaming, ended = !streaming)
                        }
                        if (streaming) {
                            Text(HealthWords.EXPLAIN_ADDING_SECTIONS, style = T.small, color = C.text3)
                        }
                    }
                    if (!streaming && info?.leads == true && onSaveToPaper != null) {
                        Rule()
                        FlowRow(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            TextAction(HealthWords.EXPLAIN_COPY_SUMMARY, C.text) { onCopy(parsed.fallbackText.ifBlank { rawText }) }
                            TextAction(
                                if (savedToPaper) HealthWords.EXPLAIN_SAVED_PAPER else HealthWords.EXPLAIN_SAVE_PAPER,
                                if (savedToPaper) C.text2 else C.text,
                            ) { if (!savedToPaper) onSaveToPaper() }
                        }
                    }
                }
            }
        } else {
            Panel(border = C.edge, fill = C.surface) {
                Column(Modifier.fillMaxWidth()) {
                    ExplainCardHeader(headerLabel = headerLabel, onOpenPaper = onOpenReport)
                    Rule()
                    ExplainSummaryBlock(
                        parsed = parsed,
                        onViewNotes = { ensureOpen("reading_notes") },
                    )
                    if (streaming) {
                        Text(
                            HealthWords.EXPLAIN_ADDING_SECTIONS,
                            style = T.small,
                            color = C.text3,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        )
                    }
                    parsed.sections.filter { it.key in COLLAPSED_KEYS }.forEach { sec ->
                        Rule()
                        val isOpen = sec.key in openKeys
                        val trailing: (@Composable () -> Unit)? = if (sec.key == "questions" && sec.items.isNotEmpty()) {
                            {
                                TextAction(
                                    HealthWords.COPY,
                                    C.text,
                                    spoken = "Copy questions for your doctor",
                                ) { onCopy(parsed.questionsText) }
                            }
                        } else null
                        ExplainDisclosureRow(
                            title = sec.heading,
                            count = sec.count,
                            preview = sec.preview,
                            open = isOpen,
                            onToggle = { toggleKey(sec.key) },
                            trailing = trailing,
                        ) {
                            val cleanBody = if (sec.key == "what_it_says") HealthHub.stripParagraphRefs(sec.body) else sec.body
                            Markdown(cleanBody, color = C.text)
                        }
                    }
                    if (!streaming) {
                        Rule()
                        FlowRow(
                            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            TextAction(HealthWords.EXPLAIN_COPY_SUMMARY, C.text) {
                                onCopy(parsed.plainSummary.ifBlank { parsed.bottomLine?.body.orEmpty() })
                            }
                            TextAction(HealthWords.EXPLAIN_FULL_ANSWER, C.text) { fullOpen = true }
                            if (info?.leads == true && onSaveToPaper != null) {
                                TextAction(
                                    if (savedToPaper) HealthWords.EXPLAIN_SAVED_PAPER else HealthWords.EXPLAIN_SAVE_PAPER,
                                    if (savedToPaper) C.text2 else C.text,
                                ) { if (!savedToPaper) onSaveToPaper() }
                            }
                        }
                    }
                }
            }
        }

        // Fixed regional Whom to call card below non-urgent explanations (never model text, never duplicated when Urgent strip is on top).
        if (!streaming && parsed.urgent == null) {
            ExplainCard(info, region, onCall = onCall, onOpenReport = onOpenReport)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExplainCardHeader(headerLabel: String, onOpenPaper: (() -> Unit)?) {
    if (bigText()) {
        Column(
            Modifier.fillMaxWidth().background(C.surface2).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Stencil(headerLabel, color = C.text2)
            if (onOpenPaper != null) {
                Box(Modifier.offset(x = (-8).dp)) {
                    TextAction(HealthWords.EXPLAIN_PAPER_CHIP, C.text, spoken = HealthWords.OPEN_THE_REPORT, onClick = onOpenPaper)
                }
            }
        }
    } else {
        FlowRow(
            Modifier.fillMaxWidth().background(C.surface2).padding(start = 14.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(2.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Stencil(headerLabel, color = C.text2, modifier = Modifier.padding(vertical = 8.dp, horizontal = 0.dp))
            if (onOpenPaper != null) {
                TextAction(HealthWords.EXPLAIN_PAPER_CHIP, C.text, spoken = HealthWords.OPEN_THE_REPORT, onClick = onOpenPaper)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExplainSummaryBlock(parsed: ExplainParse.Parsed, onViewNotes: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        parsed.bottomLine?.let { bl ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(bl.heading, style = T.bold, color = C.text, modifier = Modifier.semantics { heading() })
                Markdown(HealthHub.stripParagraphRefs(bl.body), color = C.text)
            }
        }

        parsed.checkBanner?.let { banner ->
            Panel(border = C.amber, fill = C.amberBg) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Image(rememberVectorPainter(Ic.Warn), null, colorFilter = ColorFilter.tint(C.amberText), modifier = Modifier.size(16.dp))
                        Text(HealthWords.EXPLAIN_CHECK_PAPER, style = T.small.copy(fontWeight = FontWeight.Bold), color = C.amberText)
                    }
                    Text(banner.replaceFirst(Regex("(?i)^check on the paper:\\s*"), ""), style = T.small, color = C.text)
                    Box(Modifier.offset(x = (-8).dp)) {
                        TextAction(HealthWords.EXPLAIN_VIEW, C.amberText, spoken = "View reading notes", onClick = onViewNotes)
                    }
                }
            }
        }

        parsed.atAGlance?.let { glance ->
            val split = remember(glance.body) { HealthHub.splitAtAGlance(glance) }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Stencil(glance.heading, color = C.text3)
                if (split.standsOut.isNotEmpty() || split.notSeen.isNotEmpty()) {
                    split.standsOut.forEach { item ->
                        Text(
                            "\u2022 ${HealthWords.EXPLAIN_STANDS_OUT}: $item",
                            style = T.small,
                            color = C.text,
                        )
                    }
                    split.notSeen.forEach { item ->
                        Text(
                            "\u2022 ${HealthWords.EXPLAIN_NOT_SEEN}: $item",
                            style = T.small,
                            color = C.text2,
                        )
                    }
                    split.other.forEach { item ->
                        Text("\u2022 $item", style = T.small, color = C.text)
                    }
                } else {
                    Markdown(HealthHub.stripParagraphRefs(glance.body), color = C.text)
                }
            }
        }
    }
}

@Composable
private fun ExplainDisclosureRow(
    title: String,
    count: Int,
    preview: String,
    open: Boolean,
    onToggle: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val deg by animateFloatAsState(if (open) 90f else 0f, if (reducedMotion()) snap() else tween(160), label = "explainChev")
    val spokenState = if (open) HealthWords.EXPLAIN_EXPANDED else HealthWords.EXPLAIN_COLLAPSED
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(end = if (trailing != null) 6.dp else 14.dp),
            verticalAlignment = if (bigText()) Alignment.Top else Alignment.CenterVertically,
        ) {
            Row(
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .focusRing(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button) { onToggle() }
                    .semantics(mergeDescendants = true) {
                        stateDescription = spokenState
                        contentDescription = "$title, $count ${if (count == 1) "item" else "items"}, $spokenState"
                    }
                    .padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = if (bigText()) Alignment.Top else Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Image(
                    rememberVectorPainter(Ic.Chevron),
                    null,
                    colorFilter = ColorFilter.tint(C.text2),
                    modifier = Modifier.padding(top = if (bigText()) 3.dp else 0.dp).size(16.dp).rotate(deg),
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        if (count > 0) "$title ($count)" else title,
                        style = T.bold.copy(fontSize = 15.sp),
                        color = C.text,
                    )
                    if (!open && preview.isNotBlank()) {
                        Text(preview, style = T.small, color = C.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (trailing != null) {
                trailing()
            }
        }
        if (open) {
            Column(Modifier.fillMaxWidth().padding(start = 38.dp, end = 14.dp, bottom = 12.dp)) {
                content()
            }
        }
    }
}

@Composable
internal fun UrgentCallStrip(
    reason: String,
    region: String,
    onCall: (String) -> Unit,
    onOpenReport: (() -> Unit)? = null,
) {
    val rows = remember(region) { HealthWords.explainCard(region) }
    Panel(border = C.accent, fill = C.redBg) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Image(rememberVectorPainter(Ic.Warn), null, colorFilter = ColorFilter.tint(C.accentText), modifier = Modifier.size(20.dp))
                Stencil(HealthWords.EXPLAIN_URGENT_TITLE, color = C.accentText, modifier = Modifier.semantics { heading() })
            }
            Text(reason, style = T.bold, color = C.text)
            rows.forEach { (label, number) ->
                CallRow(label, number, onCall)
            }
            Text(HealthWords.EXPLAIN_NOTE, style = T.small, color = C.text)
            if (onOpenReport != null) {
                OutlineButton(HealthWords.OPEN_THE_REPORT, Modifier.heightIn(min = 48.dp)) { onOpenReport() }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExplainFullSheet(
    headerLabel: String,
    parsed: ExplainParse.Parsed,
    onClose: () -> Unit,
    onCopyAll: () -> Unit,
    onOpenReport: (() -> Unit)?,
) {
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = wholeSheet(),
        containerColor = C.bg,
        contentColor = C.text,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Stencil(headerLabel, color = C.text2)
                SelectionContainer {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        if (parsed.structured) {
                            parsed.sections.forEach { sec ->
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(sec.heading, style = T.bold.copy(fontSize = 18.sp), color = C.text, modifier = Modifier.semantics { heading() })
                                    val cleanBody = if (sec.key == "what_it_says") HealthHub.stripParagraphRefs(sec.body) else sec.body
                                    Markdown(cleanBody, color = C.text)
                                }
                            }
                        } else {
                            Markdown(parsed.fallbackText, color = C.text)
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
            Rule()
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ButtonPair {
                    OutlineButton(HealthWords.EXPLAIN_COPY_ALL, Modifier.heightIn(min = 48.dp)) { onCopyAll() }
                    if (onOpenReport != null) OutlineButton(HealthWords.OPEN_THE_REPORT, Modifier.heightIn(min = 48.dp)) { onClose(); onOpenReport() }
                    else OutlineButton(HealthWords.CLOSE, Modifier.heightIn(min = 48.dp), onClick = onClose)
                }
            }
        }
    }
}
