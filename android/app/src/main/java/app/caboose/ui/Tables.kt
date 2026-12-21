package app.caboose.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.caboose.agent.CardNet
import app.caboose.agent.UiShow

private const val TABLE_ROWS = 8

/** Where the pictures of charts in an answer go on their way to another app. Null outside the thread: a table there offers no chart. */
internal val LocalChartFiles = staticCompositionLocalOf<(() -> java.io.File?)?> { null }

/** What is wider than the screen scrolls sideways. The edge it goes on behind fades, and a bar under it says how much there is. */
@Composable
internal fun SideScroll(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val at = rememberScrollState()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val track = C.line; val thumb = C.text3
    Column(modifier) {
        Column(Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
            drawContent()
            val w = 28.dp.toPx()
            fun fade(right: Boolean) {
                val x = if (right) size.width - w else 0f
                val c = listOf(Color.Black, Color.Transparent)
                drawRect(Brush.horizontalGradient(if (right) c else c.reversed(), x, x + w), Offset(x, 0f), Size(w, size.height), blendMode = BlendMode.DstIn)
            }
            if (at.canScrollForward) fade(!rtl)
            if (at.canScrollBackward) fade(rtl)
        }.horizontalScroll(at), content = content)
        if (at.maxValue in 1 until Int.MAX_VALUE) Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(3.dp).drawBehind {
            drawRect(track)
            val part = size.width / (size.width + at.maxValue)
            val from = (size.width - size.width * part) * at.value / at.maxValue
            drawRect(thumb, Offset(if (rtl) size.width - size.width * part - from else from, 0f), Size(size.width * part, size.height))
        })
    }
}

/**
 * A table with large text, one row below the other. Columns side by side would hold a few letters each and hide the rest behind a side
 * scroll. The first column names the row, every other value stands with the name of its column.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StackedRows(cols: List<AnnotatedString>, rows: List<List<AnnotatedString>>) = Column {
    rows.forEachIndexed { n, r ->
        val chips = r.flatMap { c -> c.getStringAnnotations(CHIP, 0, c.length).map { it.item } }
        Column(Modifier.fillMaxWidth().padding(vertical = 10.dp).semantics(mergeDescendants = true) {}.askable(spokenRow(cols.map { it.text }, r.map { it.text.replace(CHIP_PAD.toString(), "") }), LocalChips.current?.actions(chips).orEmpty()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Words(r[0], style = T.bold, color = C.text)
            r.drop(1).forEachIndexed { i, v -> if (v.isNotBlank()) FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (cols[i + 1].isNotBlank()) Text(cols[i + 1], style = T.small, color = C.text3)
                Words(v, style = T.small, color = C.text)
            } }
        }
        if (n < rows.lastIndex) Box(Modifier.fillMaxWidth().height(1.dp).background(C.line))
    }
}

/** One stop with [said]. Where there are [links], the words stay as they are, so that the links can be opened. */
private fun Modifier.spoken(said: String, links: Boolean) = if (links) semantics(mergeDescendants = true) {} else clearAndSetSemantics { contentDescription = said }

internal fun plain(s: String) = parseInline(s).joinToString("") { it.text }

/** A value with the name of its column, which a screen reader does not see above it. */
internal fun spokenCell(col: String, value: String) = if (col.isBlank() || value.isBlank()) value else "$col: $value"
internal fun spokenRow(cols: List<String>, cells: List<String>) = cells.mapIndexed { i, v -> if (i == 0) v else spokenCell(cols[i], v) }.filter { it.isNotBlank() }.joinToString(", ")

/** Columns are as wide as their longest text, within limits. A table of names with numbers can be seen as a chart. */
@Composable
internal fun TableBlock(t: Block.Table, line: @Composable (String) -> AnnotatedString) {
    val files = LocalChartFiles.current
    val widths = remember(t) { t.cols.indices.map { i -> ((t.rows.map { it[i] } + t.cols[i]).maxOf { c -> c.lines().maxOf { l -> parseInline(l).sumOf { it.text.length } } } * 8 + 22).coerceIn(48, 190) } }
    val scale = LocalDensity.current.fontScale
    Column {
        if (bigText() && t.cols.size > 1) StackedRows(t.cols.map { line(it) }, t.rows.map { r -> r.map { line(it) } })
        else SideScroll {
            fun said(cells: List<String>, head: Boolean) = if (head) cells.joinToString(", ", transform = ::plain) else spokenRow(t.cols.map(::plain), cells.map(::plain))
            @Composable fun row(cells: List<String>, head: Boolean) = Row(Modifier.padding(vertical = 8.dp).askable(said(cells, head), LocalChips.current?.actions(cells.flatMap(Chips::of)).orEmpty()).spoken(said(cells, head), links = cells.any { c -> parseInline(c).any { it.url != null } || Chips.of(c).isNotEmpty() })) {
                cells.forEachIndexed { i, c ->
                    Words(line(c), style = if (head) T.small.copy(fontWeight = FontWeight.Bold) else T.small, color = C.text, textAlign = if (i in t.end) TextAlign.End else TextAlign.Start,
                        modifier = Modifier.width((widths[i] * scale).dp).padding(end = if (i < cells.lastIndex) 14.dp else 0.dp))
                }
            }
            val full = (widths.sum() * scale).dp
            row(t.cols, true)
            Box(Modifier.width(full).height(2.dp).background(C.text))
            t.rows.forEachIndexed { i, r -> row(r, false); if (i < t.rows.lastIndex) Box(Modifier.width(full).height(1.dp).background(C.line)) }
        }
        if (files != null) remember(t) { CardNet.chartOf(t) }?.let { c -> DisableSelection { AsChart(c, files) } }
    }
}

/** Under a table that has names and numbers. */
@Composable
internal fun AsChart(c: UiShow.Chart, files: () -> java.io.File?) {
    var open by rememberSaveable(c) { mutableStateOf(false) }
    TextAction(if (open) "Hide the chart" else "Show as a chart") { open = !open }
    if (open) ChartView(c, files)
}

/** The table of a card. The first column stays put while the rest scroll sideways. */
@Composable
internal fun TableBody(cols: List<String>, rows: List<List<UiShow.Cell>>, caption: String, whole: Boolean = false) {
    var all by remember { mutableStateOf(whole) }
    val clip = LocalClipboardManager.current
    val shown = if (all) rows else rows.take(TABLE_ROWS)
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val first = (120 * scale).coerceAtMost(150f).dp; val other = (96 * scale).dp; val head = (36 * scale).dp
    // With one more column only, the names get all the room there is.
    val two = cols.size == 2
    if (bigText() && cols.size > 1) StackedRows(cols.map(::AnnotatedString), shown.map { r -> r.map { AnnotatedString(it.text) } })
    else Row(Modifier.fillMaxWidth()) {
        Column(if (two) Modifier.weight(1f) else Modifier) {
            Text(cols[0].uppercase(), style = T.label, color = C.text3, modifier = (if (two) Modifier else Modifier.width(first)).height(head).padding(end = 8.dp))
            shown.forEach { r -> Cell("", r[0], if (two) Modifier.fillMaxWidth() else Modifier.width(first), clip) }
        }
        SideScroll(if (two) Modifier else Modifier.weight(1f)) {
            Row { cols.drop(1).forEachIndexed { i, c -> Text(c.uppercase(), style = T.label, color = C.text3, textAlign = if (rows.any { it[i + 1].num }) TextAlign.End else TextAlign.Start, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(other).height(head).padding(end = 8.dp)) } }
            shown.forEach { r -> Row { r.drop(1).forEachIndexed { i, v -> Cell(cols[i + 1], v, Modifier.width(other), clip) } } }
        }
    }
    if (rows.size > TABLE_ROWS && !all) TextAction("Show all ${rows.size} rows") { all = true }
    if (caption.isNotBlank()) Text(caption, style = T.small, color = C.text2)
}

@Composable
private fun Cell(col: String, c: UiShow.Cell, modifier: Modifier, clip: androidx.compose.ui.platform.ClipboardManager) {
    val high = (44 * LocalDensity.current.fontScale.coerceAtLeast(1f)).dp
    Box(modifier.height(high).pointerInput(c) { detectTapGestures(onLongPress = { clip.setText(AnnotatedString(c.text)) }) }
        .clearAndSetSemantics { contentDescription = spokenCell(col, c.text); onLongClick("copy") { clip.setText(AnnotatedString(c.text)); true } }.padding(end = 8.dp), contentAlignment = if (c.num) Alignment.CenterEnd else Alignment.CenterStart) {
        Text(c.text, style = if (c.num) T.mono else T.small, color = C.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
