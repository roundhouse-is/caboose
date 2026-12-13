package app.caboose.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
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

/** Columns are as wide as their longest text, within limits. A table of names with numbers can be seen as a chart. */
@Composable
internal fun TableBlock(t: Block.Table, line: @Composable (String) -> AnnotatedString) {
    val files = LocalChartFiles.current
    val widths = remember(t) { t.cols.indices.map { i -> ((t.rows.map { it[i] } + t.cols[i]).maxOf { c -> c.lines().maxOf { l -> parseInline(l).sumOf { it.text.length } } } * 8 + 22).coerceIn(48, 190) } }
    val scale = LocalDensity.current.fontScale
    Column {
        SideScroll {
            @Composable fun row(cells: List<String>, head: Boolean) = Row(Modifier.padding(vertical = 8.dp)) {
                cells.forEachIndexed { i, c ->
                    Text(line(c), style = if (head) T.small.copy(fontWeight = FontWeight.Bold) else T.small, color = C.text, textAlign = if (i in t.end) TextAlign.End else TextAlign.Start,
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
    Row(Modifier.fillMaxWidth()) {
        Column(if (two) Modifier.weight(1f) else Modifier) {
            Text(cols[0].uppercase(), style = T.label, color = C.text3, modifier = (if (two) Modifier else Modifier.width(first)).height(head).padding(end = 8.dp))
            shown.forEach { r -> Cell(r[0], if (two) Modifier.fillMaxWidth() else Modifier.width(first), clip) }
        }
        SideScroll(if (two) Modifier else Modifier.weight(1f)) {
            Row { cols.drop(1).forEachIndexed { i, c -> Text(c.uppercase(), style = T.label, color = C.text3, textAlign = if (rows.any { it[i + 1].num }) TextAlign.End else TextAlign.Start, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(other).height(head).padding(end = 8.dp)) } }
            shown.forEach { r -> Row { r.drop(1).forEach { Cell(it, Modifier.width(other), clip) } } }
        }
    }
    if (rows.size > TABLE_ROWS && !all) TextAction("Show all ${rows.size} rows") { all = true }
    if (caption.isNotBlank()) Text(caption, style = T.small, color = C.text2)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Cell(c: UiShow.Cell, modifier: Modifier, clip: androidx.compose.ui.platform.ClipboardManager) {
    val high = (44 * LocalDensity.current.fontScale.coerceAtLeast(1f)).dp
    Box(modifier.height(high).combinedClickable(onClick = {}, onLongClick = { clip.setText(AnnotatedString(c.text)) }).padding(end = 8.dp), contentAlignment = if (c.num) Alignment.CenterEnd else Alignment.CenterStart) {
        Text(c.text, style = if (c.num) T.mono else T.small, color = C.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
