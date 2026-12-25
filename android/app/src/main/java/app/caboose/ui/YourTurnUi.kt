package app.caboose.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.caboose.actions.ActionBoard
import app.caboose.actions.ActionGroup
import app.caboose.actions.ActionKind
import app.caboose.actions.ActionRow
import app.caboose.actions.ActionRules
import app.caboose.actions.ActionTarget
import app.caboose.agent.Gates
import app.caboose.agent.OpenGate
import app.caboose.folders.HealthWords
import kotlinx.coroutines.CompletableDeferred

data class StruckAction(
    val row: ActionRow,
    val undo: suspend () -> Unit,
)

@Composable
fun YourTurnSection(
    board: ActionBoard,
    gates: List<OpenGate>,
    struck: Map<String, StruckAction>,
    win: Win,
    onPrimary: (ActionRow) -> Unit,
    onHaveIt: (ActionRow) -> Unit,
    onUndo: (ActionRow) -> Unit,
    onMenu: (ActionRow, String) -> Unit,
    onOpen: (ActionRow) -> Unit,
    onGate: (gateId: String, allow: Boolean, always: Boolean, picksOpen: Boolean, chatId: String?) -> Unit,
) {
    val byId = gates.associateBy { it.id }
    val merged = remember(board, struck) { mergeBoard(board, struck) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Section("Your turn")
        if (merged.empty) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp).semantics(mergeDescendants = true) {},
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Box(Modifier.padding(top = 6.dp)) { Lamp(C.green) }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Nothing for you now.", style = T.bold, color = C.text)
                    Text("Days from your folders, letters and reminders, and what waits for your OK or your answer, come here.", style = T.small, color = C.text2)
                }
            }
        } else {
            val headings = ActionRules.groupHeadings(merged)
            merged.sections.forEach { section ->
                if (headings) GroupHeading(section.group)
                section.rows.forEach { row ->
                    if (row.kind == ActionKind.APPROVAL) {
                        val target = row.input.target as? ActionTarget.ChatGate
                        val open = target?.let { byId[it.gateId] }
                        ApprovalActionRow(
                            row = row,
                            open = open,
                            onAllow = { onGate(target?.gateId.orEmpty(), true, false, open?.gate?.picks?.state?.value?.open?.let { it > 0 } == true, target?.chatId) },
                            onDeny = { onGate(target?.gateId.orEmpty(), false, false, false, target?.chatId) },
                            onAlways = { onGate(target?.gateId.orEmpty(), true, true, false, target?.chatId) },
                            onOpenChat = { onOpen(row) },
                        )
                    } else {
                        val isStruck = row.id in struck
                        ActionItemRow(
                            row = row,
                            struck = isStruck,
                            big = win.bigFont,
                            onPrimary = { if (isStruck) onUndo(row) else onPrimary(row) },
                            onHaveIt = { onHaveIt(row) },
                            onMenu = { choice -> onMenu(row, choice) },
                            onOpen = { onOpen(row) },
                        )
                    }
                    Rule()
                }
            }
        }
    }
}

private fun mergeBoard(board: ActionBoard, struck: Map<String, StruckAction>): ActionBoard {
    if (struck.isEmpty()) return board
    val liveIds = board.rows.map { it.id }.toSet()
    val extra = struck.values.map { it.row }.filter { it.id !in liveIds }
    if (extra.isEmpty()) return board
    val all = (board.rows + extra).groupBy { it.group }
    val sections = ActionGroup.entries.mapNotNull { g ->
        val l = all[g].orEmpty()
        if (l.isEmpty()) null else app.caboose.actions.ActionSection(g, l)
    }
    return ActionBoard(sections, board.count, board.overdueCount)
}

@Composable
private fun GroupHeading(group: ActionGroup) {
    Row(
        Modifier.padding(top = 8.dp, bottom = 2.dp).semantics { heading() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when (group) {
            ActionGroup.OK -> {
                Lamp(C.amber)
                Stencil(group.title, C.amberText)
            }
            ActionGroup.OVERDUE -> {
                Lamp(C.accent)
                Stencil(group.title, C.accentText)
            }
            else -> Stencil(group.title, C.text3)
        }
    }
}

@Composable
private fun ApprovalActionRow(
    row: ActionRow,
    open: OpenGate?,
    onAllow: () -> Unit,
    onDeny: () -> Unit,
    onAlways: () -> Unit,
    onOpenChat: () -> Unit,
) {
    if (AppLockUi.hides(row.input.health.isNotEmpty())) {
        // The chat asks for the lock, and there the question can be read and answered.
        Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            Text(HealthWords.lockedTitle(row.input.health), style = T.bold, color = C.text)
            TextAction("Open the chat", C.text) { onOpenChat() }
        }
        return
    }
    val g = open?.gate
    val req = remember(open, row) {
        GateReq(
            step = g?.step ?: app.caboose.agent.ToolStep(id = row.id, name = row.input.gateTool.ifBlank { "tool" }, args = "", status = "waiting", risk = row.input.gateRisk),
            summary = g?.summary ?: row.input.gateSummary.ifBlank { row.title },
            decide = g?.decide ?: CompletableDeferred(),
            tool = g?.tool ?: row.input.gateTool,
            yes = g?.yes ?: row.input.gateYes,
            picks = g?.picks,
            saves = g?.saves ?: emptyList(),
            own = g?.own.orEmpty(),
        )
    }
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GateCard(req, onAllow = onAllow, onDeny = onDeny, onAlways = onAlways, stealFocus = false)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("From ${row.fromText}", style = T.small, color = C.text2, modifier = Modifier.weight(1f))
            Box {
                IconBtn(Ic.More, "More for ${row.title}", C.text2) { menu = true }
                DropdownMenu(menu, { menu = false }, containerColor = C.surface) {
                    DropdownMenuItem({ Text("Open the chat", style = T.body, color = C.text) }, { menu = false; onOpenChat() })
                }
            }
        }
    }
}

@Composable
private fun ActionItemRow(
    row: ActionRow,
    struck: Boolean,
    big: Boolean,
    onPrimary: () -> Unit,
    onHaveIt: () -> Unit,
    onMenu: (String) -> Unit,
    onOpen: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val btnLabel = if (struck) "Undo" else row.button
    val secondLabel = if (struck) null else ActionRules.secondButton(row.kind)
    val spoken = ActionRules.rowSpoken(row)
    val a11yActions = buildList {
        if (!struck) {
            add(CustomAccessibilityAction(row.button) { onPrimary(); true })
            if (secondLabel != null) add(CustomAccessibilityAction(secondLabel) { onHaveIt(); true })
            row.menu.forEach { m -> add(CustomAccessibilityAction(m) { onMenu(m); true }) }
        } else {
            add(CustomAccessibilityAction("Undo") { onPrimary(); true })
        }
    }

    @Composable
    fun rowLamp() {
        when {
            row.kind == ActionKind.RUN -> Lamp(C.amber)
            row.overdue -> Lamp(C.accent)
            else -> Box(Modifier.size(9.dp).border(2.dp, C.edge, CircleShape))
        }
    }

    @Composable
    fun rowTitle(modifier: Modifier = Modifier) {
        Text(
            row.title,
            modifier,
            style = T.bold.copy(textDecoration = if (struck) TextDecoration.LineThrough else TextDecoration.None),
            color = if (struck) C.text3 else C.text,
        )
    }

    @Composable
    fun rowMeta(modifier: Modifier = Modifier) {
        val whenShown = ActionRules.displayWhen(row, grouped = true)
        val second = row.note.ifBlank { row.fromText }
        val meta = buildAnnotatedString {
            if (whenShown.isNotEmpty()) {
                withStyle(
                    SpanStyle(
                        color = if (row.overdue && !struck) C.accentText else C.text2,
                        fontWeight = if (row.overdue && !struck) FontWeight.Bold else FontWeight.Normal,
                    ),
                ) { append(whenShown) }
                if (second.isNotEmpty()) withStyle(SpanStyle(color = C.text2)) { append(" · ") }
            }
            if (second.isNotEmpty()) {
                withStyle(SpanStyle(color = C.text2)) { append(second) }
            }
        }
        if (meta.isNotEmpty()) Text(meta, modifier, style = T.small)
    }

    @Composable
    fun rowWords(modifier: Modifier = Modifier) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            rowTitle()
            rowMeta()
        }
    }

    @Composable
    fun moreMenu() {
        if (row.menu.isEmpty() || struck) return
        Box {
            IconBtn(Ic.More, "More for ${row.title}", C.text2) { menu = true }
            DropdownMenu(menu, { menu = false }, containerColor = C.surface) {
                row.menu.forEach { choice ->
                    DropdownMenuItem(
                        { Text(choice, style = T.body, color = C.text) },
                        { menu = false; onMenu(choice) },
                    )
                }
            }
        }
    }

    val rowSem = Modifier
        .fillMaxWidth()
        .heightIn(min = 48.dp)
        .clickable(role = Role.Button, onClickLabel = "Open", onClick = onOpen)
        .semantics(mergeDescendants = true) {
            contentDescription = spoken
            customActions = a11yActions
        }
        .padding(vertical = 8.dp)

    val stacked = big || bigText() || Adaptive.bigFont(LocalDensity.current.fontScale)
    @Composable fun mainButton(modifier: Modifier = Modifier) {
        if (row.kind == ActionKind.GIFT) PrimaryButton(btnLabel, modifier, spoken = "$btnLabel: ${row.title}", onClick = onPrimary)
        else OutlineButton(btnLabel, modifier, spoken = "$btnLabel: ${row.title}", onClick = onPrimary)
    }
    if (stacked) {
        Column(rowSem, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                Box(Modifier.padding(top = 6.dp).clearAndSetSemantics {}) { rowLamp() }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Top) {
                        rowTitle(Modifier.weight(1f))
                        moreMenu()
                    }
                    rowMeta()
                }
            }
            mainButton(Modifier.fillMaxWidth())
            if (secondLabel != null) OutlineButton(secondLabel, Modifier.fillMaxWidth(), spoken = "$secondLabel: ${row.title}", onClick = onHaveIt)
        }
    } else if (secondLabel != null) {
        Column(rowSem, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.clearAndSetSemantics {}) { rowLamp() }
                rowWords(Modifier.weight(1f))
                moreMenu()
            }
            ButtonPair {
                OutlineButton(secondLabel, spoken = "$secondLabel: ${row.title}", onClick = onHaveIt)
                mainButton()
            }
        }
    } else {
        Row(rowSem, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.clearAndSetSemantics {}) { rowLamp() }
            rowWords(Modifier.weight(1f))
            OutlineButton(btnLabel, spoken = "$btnLabel: ${row.title}", onClick = onPrimary)
            moreMenu()
        }
    }
}

/** A note in Caboose while the mail app opens, such as a shop that takes no replies. */
@Composable
fun TurnBanner(text: String, close: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(14.dp)).background(C.amberBg).border(2.dp, C.amber, RoundedCornerShape(14.dp))
            .padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.padding(top = 5.dp)) { Lamp(C.amber) }
        Text(text, style = T.small, color = C.text, modifier = Modifier.weight(1f).padding(top = 4.dp))
        IconBtn(Ic.Close, "Dismiss", C.text, close)
    }
}

@Composable
fun YourTurnNudge(count: Int, overdue: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val line = ActionRules.widgetLine(count, overdue)
    if (line.isEmpty()) return
    val spoken = ActionRules.nudgeSpoken(count, overdue)
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .focusRing(shape)
            .clickable(role = Role.Button, onClickLabel = "Open Your turn", onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = spoken },
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            Modifier
                .padding(vertical = 4.dp)
                .heightIn(min = 40.dp)
                .clip(shape)
                .background(C.surface)
                .border(2.dp, C.edge, shape)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.clearAndSetSemantics {}) { Lamp(if (overdue > 0) C.accent else C.amber) }
            Text(line, style = T.small.copy(fontWeight = FontWeight.SemiBold), color = C.text)
        }
    }
}
