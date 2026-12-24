package app.caboose.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.caboose.folders.AgreementTerms
import app.caboose.folders.SourceLabel
import app.caboose.folders.TermFact
import app.caboose.folders.TermsView
import app.caboose.folders.TicketCancel
import java.time.LocalDate

@Composable
private fun TermStencil(text: String, color: Color) {
    val scale = androidx.compose.ui.platform.LocalConfiguration.current.fontScale
    Text(text.uppercase(), style = T.label.copy(fontSize = Adaptive.headingSp(12, scale).sp, letterSpacing = if (scale > 1.3f) 0.4.sp else 1.3.sp), color = color, modifier = Modifier.semantics { heading() })
}

/** The compact terms summary of one agreement: title, identifier, deadline strip, key rows and the two footer actions. */
@Composable
internal fun TermsCardView(card: TermsView.Card, onRow: (TermsView.Row) -> Unit, onAll: () -> Unit, onAsk: (() -> Unit)?, onStands: (() -> Unit)? = null, onSource: ((Long) -> Unit)? = null) {
    if (card.count == 0) return
    Panel {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (bigText()) Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    TermStencil(card.title, C.text2)
                    if (card.id.isNotBlank()) Text(card.id, style = T.mono, color = C.text2)
                } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                    TermStencil(card.title, C.text2)
                    if (card.id.isNotBlank()) Text(card.id, style = T.mono, color = C.text2)
                }
                if (card.trip.isNotEmpty()) Text(card.trip, style = T.bold, color = C.text)
            }
            card.agreement.mark?.let { m ->
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    val open = if (onSource == null) Modifier else Modifier.clickable(onClickLabel = if (m.mail.paper) "open its paper" else "open its mail", role = Role.Button) { onSource(m.mail.id) }
                    Column(Modifier.fillMaxWidth().then(open).heightIn(min = 48.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Cancelled", style = T.bold, color = C.amberText)
                        Text(TicketCancel.why(m), style = T.small, color = C.text2)
                    }
                    if (onStands != null) Box(Modifier.offset(x = (-8).dp)) { TextAction("Undo", C.text, "Undo, ${card.trip.ifEmpty { card.title }} ${card.id} is not cancelled", onStands) }
                }
            }
            if (card.ended) {
                OutlineButton("All terms (${card.count})", Modifier.fillMaxWidth()) { onAll() }
            } else {
                card.deadline?.let { DeadlineStrip(it) }
                if (card.rows.isNotEmpty()) Column {
                    card.rows.forEachIndexed { i, row ->
                        if (i > 0) Rule()
                        FactRow(row, card.agreement.kind, onRow = { onRow(row) })
                    }
                }
                if (!bigText() && card.rows.isNotEmpty()) Text("Tap any line for its paper and quote.", style = T.small, color = C.text2)
                if (bigText()) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlineButton("All terms (${card.count})", Modifier.fillMaxWidth()) { onAll() }
                    if (onAsk != null) OutlineButton("Ask about this", Modifier.fillMaxWidth()) { onAsk() }
                } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlineButton("All terms (${card.count})", Modifier.weight(1f)) { onAll() }
                    if (onAsk != null) OutlineButton("Ask about this", Modifier.weight(1f)) { onAsk() }
                }
            }
        }
    }
}

@Composable
private fun DeadlineStrip(d: TermsView.Deadline) {
    val fill = when (d.level) { "urgent" -> C.amberBg; else -> C.surface2 }
    val edge = when (d.level) { "urgent" -> C.amber; else -> C.line }
    val ink = if (d.level == "passed") C.text2 else C.text
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(fill).border(2.dp, edge, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (d.level == "urgent") Lamp(C.amber) else if (d.level != "passed") Lamp(C.line)
            Text(d.days, style = T.bold.copy(fontWeight = FontWeight.ExtraBold), color = ink)
        }
        Text(d.main, style = if (bigText()) T.bold.copy(fontSize = 22.sp, lineHeight = 28.sp) else T.bold, color = ink)
    }
}

@Composable
private fun FactRow(row: TermsView.Row, kind: String, onRow: () -> Unit) {
    val conflict = row.conflict
    val label = if (conflict != null) "Compare: ${row.label}" else row.label
    val value = if (conflict != null) "${conflict.first.fact.summary} vs ${conflict.second.fact.summary}" else row.value
    val spoken = buildString {
        append(label).append(", ").append(value)
        if (row.before.isNotBlank()) append(", Before: ").append(row.before)
        if (conflict != null) append(", Compare") else append(", from ").append(row.line.source.name).append(", ").append(row.line.source.date)
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onRow).semantics(mergeDescendants = true) { contentDescription = spoken }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (bigText()) Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (conflict != null) Lamp(C.amber)
                Text(label, style = T.small.copy(fontWeight = FontWeight.Bold), color = C.text2)
            }
            Text(value, style = T.bold.copy(fontSize = 22.sp, lineHeight = 28.sp), color = C.text)
            if (row.before.isNotBlank()) Text("Before: ${row.before}", style = T.small, color = C.text2)
        } else Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.widthIn(max = 140.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (conflict != null) Lamp(C.amber)
                Text(label, style = T.small.copy(fontWeight = FontWeight.Bold), color = C.text2)
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(value, style = T.bold, color = C.text)
                if (row.before.isNotBlank()) Text("Before: ${row.before}", style = T.small, color = C.text2)
            }
        }
        Text("›", style = T.bold, color = C.text2, modifier = Modifier.semantics { contentDescription = "Opens its source" })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TermsAllSheet(
    agreement: AgreementTerms.Agreement, kind: String, today: LocalDate,
    onClose: () -> Unit, onRow: (TermsView.Row) -> Unit, onCompare: (AgreementTerms.TermConflict) -> Unit,
    onAsk: (() -> Unit)?, onRetry: ((Long) -> Unit)? = null,
) {
    val card = TermsView.card(agreement, kind, today, trip = null)
    val deadlineLines = agreement.effective.mapNotNull { line ->
        val date = TermsView.dateOf(line.fact) ?: return@mapNotNull null
        if (!isDeadline(line.fact.topic)) return@mapNotNull null
        line to date
    }.sortedWith(compareBy({ if (it.second < today) 1 else 0 }, { it.second }, { it.first.entry.at }))
    val keyRows = card.rows.filter { it.conflict == null }
    val used = (keyRows.map { it.line.entry.id } + deadlineLines.map { it.first.entry.id } + agreement.conflicts.flatMap { listOf(it.first.entry.id, it.second.entry.id) }).toSet()
    val moreRows = agreement.effective.filter { it.entry.id !in used }.map { TermsView.Row(it.fact.plainLabel, TermsView.factValue(it.fact), it) }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconBtn(Ic.Back, "Close", onClick = onClose)
                Text("All terms (${card.count})", style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text, modifier = Modifier.weight(1f).semantics { heading() })
            }
            val sub = listOf(agreement.parties, agreement.id).filter { it.isNotBlank() }.joinToString(", ")
            if (sub.isNotBlank()) Text(sub, style = T.small, color = C.text2)
            val needs = agreement.conflicts.isNotEmpty() || agreement.asks.isNotEmpty() || agreement.failedReads.isNotEmpty()
            if (needs) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Lamp(C.amber); TermStencil("Needs checking", C.text) }
                agreement.conflicts.forEach { c ->
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(C.amberBg).border(2.dp, C.amber, RoundedCornerShape(12.dp)).clickable(role = Role.Button) { onCompare(c) }.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Lamp(C.amber); Text("Compare: ${c.first.fact.plainLabel}", style = T.bold, color = C.text) }
                        Text("${c.first.fact.summary} vs ${c.second.fact.summary}", style = T.body, color = C.text)
                        Text("${c.first.source.name}, ${c.first.source.date} and ${c.second.source.name}, ${c.second.source.date}", style = T.small, color = C.text2)
                    }
                }
                agreement.asks.forEach { line ->
                    Panel(fill = C.surface2) { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("Asks: ${line.fact.plainLabel}", style = T.bold, color = C.text)
                        Text(line.fact.summary, style = T.body, color = C.text)
                        Text("${line.source.name}, ${line.source.date}", style = T.small, color = C.text2)
                    } }
                }
                agreement.failedReads.forEach { f ->
                    Panel(fill = C.surface2) { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Could not read ${f.name}, ${f.date}", style = T.bold, color = C.text)
                        Text(f.reason, style = T.small, color = C.text2)
                        if (onRetry != null) OutlineButton("Try reading it again", spoken = "Try reading ${f.name} again") { onRetry(f.id) }
                    } }
                }
            }
            if (deadlineLines.isNotEmpty()) {
                TermStencil("Deadlines", C.text)
                Panel { Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                    deadlineLines.forEachIndexed { i, (line, date) ->
                        if (i > 0) Rule()
                        val row = TermsView.Row(line.fact.plainLabel, "${TermsView.shortWhen(line.fact, date)} (${TermsView.daysText(date, today)})", line)
                        AllTermsRow(row, kind, onRow)
                    }
                } }
            }
            if (keyRows.isNotEmpty()) {
                TermStencil("Key terms", C.text)
                Panel { Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                    keyRows.forEachIndexed { i, row -> if (i > 0) Rule(); AllTermsRow(row, kind, onRow) }
                } }
            }
            if (moreRows.isNotEmpty()) {
                TermStencil("More terms", C.text)
                Panel { Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                    moreRows.forEachIndexed { i, row -> if (i > 0) Rule(); AllTermsRow(row, kind, onRow) }
                } }
            }
            if (agreement.sources.isNotEmpty()) {
                TermStencil("Sources checked (${agreement.sources.size})", C.text)
                Panel { Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                    agreement.sources.forEachIndexed { i, s ->
                        if (i > 0) Rule()
                        Column(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(s.name, style = T.body.copy(fontWeight = FontWeight.Bold), color = C.text)
                            Text(s.fullDate, style = T.small, color = C.text2)
                        }
                    }
                } }
            }
            if (agreement.termsLink.isNotBlank()) {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(C.surface).border(2.dp, C.line, RoundedCornerShape(12.dp)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("More rules on ${SourceLabel.host(agreement.termsLink)}", style = T.body, color = C.text)
                }
            }
            if (onAsk != null) PrimaryButton("Ask about this", Modifier.fillMaxWidth()) { onAsk() }
        }
    }
}

private fun isDeadline(topic: String) =
    topic.startsWith("deadlines") || topic == "rights.cancel_free" || topic == "rights.withdrawal" || topic == "rights.return" ||
        topic == "notice_cancel.cancel_by" || topic == "notice_cancel.notice"

@Composable
private fun AllTermsRow(row: TermsView.Row, kind: String, onRow: (TermsView.Row) -> Unit) {
    val spoken = "${row.label}, ${row.value}, from ${row.line.source.name}, ${row.line.source.date}"
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { onRow(row) }.semantics(mergeDescendants = true) { contentDescription = spoken }.padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(row.label, style = T.small.copy(fontWeight = FontWeight.Bold), color = C.text2)
            Text(row.value, style = T.bold, color = C.text)
            if (row.before.isNotBlank()) Text("Before: ${row.before}", style = T.small, color = C.text2)
            Text("${row.line.source.name}, ${row.line.source.fullDate}", style = T.small, color = C.text2)
        }
        Text("›", style = T.bold, color = C.text2, modifier = Modifier.semantics { contentDescription = "Opens its source" })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TermsSourceSheet(row: TermsView.Row, kind: String, openLabel: String?, onClose: () -> Unit, onOpen: (() -> Unit)?) {
    val line = row.line; val f = line.fact
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.surface, contentColor = C.text, shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(row.label, style = if (bigText()) T.bold.copy(fontSize = 22.sp, lineHeight = 28.sp) else T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text, modifier = Modifier.semantics { heading() })
            Text(row.value, style = if (bigText()) T.bold.copy(fontSize = 24.sp, lineHeight = 30.sp) else T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text)
            if (row.before.isNotBlank()) Text("Before: ${row.before}", style = T.body, color = C.text2)
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Rule()
                MetaLine("Source", line.source.name)
                MetaLine("Date", line.source.fullDate)
                TermsView.scopeText(f, kind).takeIf { it.isNotBlank() }?.let { MetaLine("Scope", it) }
                Rule()
            }
            TermStencil("In the paper", C.text)
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(RoundedCornerShape(4.dp, 10.dp, 10.dp, 4.dp)).background(C.amberBg)) {
                Box(Modifier.width(4.dp).fillMaxHeight().background(C.amber))
                Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("\"${f.quote}\"", style = if (bigText()) T.body.copy(fontSize = 22.sp, lineHeight = 28.sp) else T.body, color = C.text)
                    Text("${line.source.name}, ${line.source.fullDate}", style = T.small.copy(fontWeight = FontWeight.SemiBold), color = C.text2)
                }
            }
            val note = f.detail["language_note"].orEmpty()
            if (note.isNotBlank()) Text(note, style = T.small, color = C.text2)
            if (bigText()) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onOpen != null) PrimaryButton(openLabel ?: "Open the paper", Modifier.fillMaxWidth()) { onOpen() }
                OutlineButton("Close", Modifier.fillMaxWidth(), onClick = onClose)
            } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlineButton("Close", Modifier.weight(1f), onClick = onClose)
                if (onOpen != null) PrimaryButton(openLabel ?: "Open the paper", Modifier.weight(1f)) { onOpen() }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun MetaLine(k: String, v: String) {
    if (bigText()) Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(k, style = T.small.copy(fontWeight = FontWeight.SemiBold), color = C.text2)
        Text(v, style = T.bold, color = C.text)
    } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
        Text(k, style = T.small.copy(fontWeight = FontWeight.SemiBold), color = C.text2)
        Text(v, style = T.bold, color = C.text, modifier = Modifier.weight(1f).padding(start = 12.dp), textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TermsCompareSheet(conflict: AgreementTerms.TermConflict, onClose: () -> Unit, onUse: (AgreementTerms.TermLine) -> Unit, onKeepBoth: () -> Unit) {
    val label = conflict.first.fact.plainLabel
    val second = conflict.second
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.surface, contentColor = C.text, shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Lamp(C.amber); Text("Compare: $label", style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text, modifier = Modifier.semantics { heading() }) }
            val boxes: @Composable () -> Unit = {
                QuoteCompare(conflict.first)
                QuoteCompare(second)
            }
            if (bigText()) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) { boxes() }
            else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.weight(1f)) { QuoteCompare(conflict.first) }
                Box(Modifier.weight(1f)) { QuoteCompare(second) }
            }
            if (bigText()) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("Use ${second.fact.summary}", Modifier.fillMaxWidth()) { onUse(second) }
                OutlineButton("Keep both", Modifier.fillMaxWidth(), onClick = onKeepBoth)
            } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlineButton("Keep both", Modifier.weight(1f), onClick = onKeepBoth)
                PrimaryButton("Use ${second.fact.summary}", Modifier.weight(1f)) { onUse(second) }
            }
        }
    }
}

@Composable
private fun QuoteCompare(line: AgreementTerms.TermLine) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(line.fact.summary, style = T.bold, color = C.text)
        Text("${line.source.name}, ${line.source.fullDate}", style = T.small, color = C.text2)
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(RoundedCornerShape(4.dp, 10.dp, 10.dp, 4.dp)).background(C.amberBg)) {
            Box(Modifier.width(4.dp).fillMaxHeight().background(C.amber))
            Text("\"${line.fact.quote}\"", style = T.body, color = C.text, modifier = Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 8.dp))
        }
    }
}
