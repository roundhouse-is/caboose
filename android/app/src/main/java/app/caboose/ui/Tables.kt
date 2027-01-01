package app.caboose.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.draw.clipToBounds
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
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.caboose.agent.CardNet
import app.caboose.agent.UiShow

/** Where the pictures of charts in an answer go on their way to another app. Null outside the thread: a table there offers no chart. */
internal val LocalChartFiles = staticCompositionLocalOf<(() -> java.io.File?)?> { null }

/** What is wider than the screen scrolls sideways. The edge it goes on behind fades, and a bar under it says how much there is. The first [pin] stay in place, see [pinned]. */
@Composable
internal fun SideScroll(modifier: Modifier = Modifier, at: ScrollState = rememberScrollState(), pin: Dp = 0.dp, content: @Composable ColumnScope.() -> Unit) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val track = C.line; val thumb = C.text3
    Column(modifier) {
        Column(Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
            drawContent()
            val w = 28.dp.toPx()
            fun fade(right: Boolean) {
                val x = if (right) size.width - w - (if (rtl) pin.toPx() else 0f) else if (rtl) 0f else pin.toPx()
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

/** Stays where it is while the rest of its row scrolls behind it. The row has to clip. */
private fun Modifier.pinned(at: ScrollState, ground: Color, gap: Dp, rtl: Boolean) = zIndex(1f).graphicsLayer { translationX = if (rtl) -at.value.toFloat() else at.value.toFloat() }
    // Higher than any row, which cuts it.
    .drawBehind { val g = gap.toPx() / 2; drawRect(ground, Offset(if (rtl) -g else 0f, -PIN_HIGH), Size(size.width + g, 2 * PIN_HIGH)) }
private const val PIN_HIGH = 10_000f

/** One stop with [said]. Where there are [links], the words stay as they are, so that the links can be opened. */
private fun Modifier.spoken(said: String, links: Boolean) = if (links) semantics(mergeDescendants = true) {} else clearAndSetSemantics { contentDescription = said }

internal fun plain(s: String) = parseInline(s).joinToString("") { it.text }

/** A value with the name of its column, which a screen reader does not see above it. */
internal fun spokenCell(col: String, value: String) = if (col.isBlank() || value.isBlank()) value else "$col: $value"
/** The cells up to the [title] are said without the names of their columns, and a row without a title gets the one [above] it. */
internal fun spokenRow(cols: List<String>, cells: List<String>, title: Int = 0, above: String? = null) = cells.mapIndexed { i, v -> if (i == title && above != null) above else if (i <= title) v else spokenCell(cols[i], v) }.filter { it.isNotBlank() }.joinToString(". ") { it.trimEnd('.') }

private val GAP = 14.dp
/** Between the name of a column and its value, on one line or with large text on two. */
internal fun between(big: Boolean) = if (big) "\n" else "  "

/** The tables that stand as a list now, with the rows that are drawn, so that a copy of a selection is put together as it is seen. */
internal class ListedTables { val tables = HashMap<Block.Table, Drawn>(); data class Drawn(val rows: Int, val head: Boolean, val big: Boolean) }
internal val LocalListed = staticCompositionLocalOf<ListedTables?> { null }
/** The answer is still written. */
internal val LocalWritten = staticCompositionLocalOf { false }

/** One row of a table as it is drawn. [open] is what a tap anywhere on it does in a list. */
private class Line(val cells: List<AnnotatedString>, val said: String, val actions: List<CustomAccessibilityAction>, val links: Boolean, val marked: Boolean, val open: (() -> Unit)?)

/** A table of an answer, see [TableShape]. [line] draws the words of a cell, without its links when it gets false. One of names with numbers can be seen as a chart. */
@Composable
internal fun TableBlock(t: Block.Table, own: String?, onLink: (String) -> Unit, line: @Composable (String, Boolean) -> AnnotatedString) {
    val files = LocalChartFiles.current; val chips = LocalChips.current; val listed = LocalListed.current
    val roles = remember(t) { TableShape.Roles(t.cols, t.rows) }
    val links = remember(t, own) { t.rows.map { TableShape.link(it, own) } }
    val chart = remember(t, files != null) { if (files != null) CardNet.chartOf(t) else null }
    Fitted(t.cols.map { line(it, true) }, t.rows, t.end, roles, framed = true, ground = C.bg, most = null,
        row = { i, list ->
            val r = t.rows[i]; val to = links[i]
            Line(r.map { line(it, !list || to == null) }, spokenRow(t.cols.map(::plain), r.map(::plain), roles.title, roles.above[i].takeIf { list }), chips?.actions(r.flatMap(Chips::of)).orEmpty(),
                links = r.any { c -> (!list || to == null) && parseInline(c, own = own).any { it.url != null } || Chips.of(c).isNotEmpty() }, marked = i in roles.marked, open = to?.let { { onLink(it) } })
        },
        drawn = { listed?.tables?.let { m -> if (it == null) m.remove(t) else m[t] = it } },
        foot = { turn -> if (chart != null) DisableSelection { AsChart(chart, files!!, turn) } else if (turn != null) DisableSelection { turn() } })
}

/** The table of a card or of a chart. Its words are shown as they came. [whole] shows every row, and [pick] lets a list be turned into a table. */
@Composable
internal fun TableBody(cols: List<String>, rows: List<List<UiShow.Cell>>, caption: String, whole: Boolean = false, pick: Boolean = true) {
    val clip = LocalClipboardManager.current
    val texts = remember(rows) { rows.map { r -> r.map { it.text } } }
    val numbers = remember(texts) { numeric(texts) }; val roles = remember(cols, texts) { TableShape.Roles(cols, texts) }
    Fitted(cols.map(::AnnotatedString), texts, numbers + cols.indices.filter { i -> rows.any { it[i].num } }, roles, framed = false, ground = C.surface, most = if (whole) Int.MAX_VALUE else TableShape.FEW,
        row = { i, list -> Line(texts[i].map(::AnnotatedString), spokenRow(cols, texts[i], roles.title, roles.above[i].takeIf { list }), emptyList(), links = false, marked = false, open = null) },
        hold = {
            app.caboose.agent.TempResidue.recordExport(app.caboose.agent.TempResidue.ExportKind.COPY, app.caboose.agent.TempResidue.state.value.temporaryActive)
            clip.setText(AnnotatedString(it))
        }, foot = { turn -> if (pick && turn != null) turn() })
    if (caption.isNotBlank()) Text(caption, style = T.small, color = C.text2)
}

/**
 * Draws a table in the shape that fits, see [TableShape]. [most] cuts the rows of a table too, a list is always cut. [drawn] hears what of a
 * list is shown, null for a table, and [foot] gets the word that turns a list into a table and back, where there is one.
 */
@Composable
private fun Fitted(cols: List<AnnotatedString>, rows: List<List<String>>, end: Set<Int>, roles: TableShape.Roles, framed: Boolean, ground: Color, most: Int?, row: @Composable (Int, Boolean) -> Line,
                   hold: ((String) -> Unit)? = null, drawn: (ListedTables.Drawn?) -> Unit = {}, foot: @Composable (turn: (@Composable () -> Unit)?) -> Unit) {
    val big = bigText(); val density = LocalDensity.current; val written = LocalWritten.current
    var asTable by rememberSaveable { mutableStateOf(false) }
    var all by rememberSaveable { mutableStateOf(false) }
    val head = T.small.copy(fontWeight = FontWeight.Bold)
    val fit = measured(cols, rows, head, { row(it, false).cells })
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = constraints.maxWidth.toFloat()
        val best = fit.shape(wide, big)
        val shape = if (best == TableShape.Shape.List && asTable && !big) TableShape.Shape.Side else best
        val cut = if (all) rows.size else minOf(rows.size, if (shape == TableShape.Shape.List) most ?: TableShape.FEW else most ?: rows.size)
        val state = if (shape == TableShape.Shape.List) ListedTables.Drawn(cut, !big, big) else null
        SideEffect { drawn(state) }
        Column {
            if (shape == TableShape.Shape.List) Column(if (framed) Modifier.cardBox() else Modifier.fillMaxWidth()) {
                val side = if (framed) 14.dp else 0.dp
                val arrows = rows.indices.any { row(it, true).open != null }
                if (!big) ListHead(titled(cols, roles.title, null, C.text2), roles.lead?.let { cols[it] }, side, arrows)
                for (i in 0 until cut) { if (i > 0 || !big) Rule(); row(i, true).let { ListRow(cols, it, titled(it.cells, roles.title, roles.above[i], C.text2), roles.rest(rows[i]), roles.lead, side, arrows, big, hold) } }
            } else {
                val w = with(density) { (if (shape == TableShape.Shape.Table) fit.widths(wide) else fit.scrolled).map { it.toDp() } }
                if (shape == TableShape.Shape.Table) Grid(cols, cut, { row(it, false) }, w, end, head, null, ground, hold)
                else { val at = rememberScrollState(); SideScroll(at = at, pin = w[0]) { Grid(cols, cut, { row(it, false) }, w, end, head, at, ground, hold) } }
            }
            if (cut < rows.size) DisableSelection { TextAction("Show all ${rows.size} rows", C.text) { all = true } }
            foot(if (best != TableShape.Shape.List || big || written) null else ({ TextAction(if (asTable) "Show as a list" else "Show as a table", C.text) { asTable = !asTable } }))
        }
    }
}

/** Measures every cell with the letters it is drawn in. What was measured is kept, as an answer that is written comes back with each word. */
@Composable
private fun measured(cols: List<AnnotatedString>, rows: List<List<String>>, head: TextStyle, cells: @Composable (Int) -> List<AnnotatedString>): TableShape.Fit {
    val density = LocalDensity.current; val measurer = rememberTextMeasurer(0)
    val known = remember(density.density, density.fontScale) { HashMap<Pair<String, Boolean>, TableShape.Cell>() }
    fun cell(raw: String, shown: AnnotatedString, bold: Boolean) = known.getOrPut(raw to bold) {
        val l = measurer.measure(shown, if (bold) head else T.small, softWrap = false)
        TableShape.cell(shown.text) { a, b -> kotlin.math.ceil(kotlin.math.abs(l.getHorizontalPosition(b, true) - l.getHorizontalPosition(a, true))) + 1 }
    }
    val drawn = rows.indices.map { cells(it) }
    return remember(cols, rows, known) {
        TableShape.Fit(cols.map { cell(it.text, it, true) }, rows.mapIndexed { i, r -> r.mapIndexed { n, c -> cell(c, drawn[i][n], false) } }, numeric(rows),
            measurer.measure("0", T.small).size.width.toFloat(), with(density) { GAP.toPx() })
    }
}

private fun Modifier.held(text: String, hold: ((String) -> Unit)?) = if (hold == null) this else pointerInput(text) { detectTapGestures(onLongPress = { hold(text) }) }

/** Rows with columns. [at] is set when they scroll and the first column stays. */
@Composable
private fun Grid(cols: List<AnnotatedString>, count: Int, row: @Composable (Int) -> Line, widths: List<Dp>, end: Set<Int>, head: TextStyle, at: ScrollState?, ground: Color, hold: ((String) -> Unit)?) = Column(Modifier.width(widths.fold(GAP * (widths.size - 1)) { a, w -> a + w })) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    @Composable fun cells(cells: List<AnnotatedString>, top: Boolean, modifier: Modifier) = Row((if (at == null) Modifier else Modifier.clipToBounds()).padding(vertical = 8.dp).then(modifier), horizontalArrangement = Arrangement.spacedBy(GAP)) {
        cells.forEachIndexed { i, c ->
            Words(c, style = if (top) head else T.small, color = C.text, textAlign = if (i in end) TextAlign.End else TextAlign.Start,
                modifier = (if (i == 0 && at != null) Modifier.pinned(at, ground, GAP, rtl) else Modifier).requiredWidth(widths[i]).held(c.text, hold.takeIf { !top }))
        }
    }
    val names = cols.joinToString(", ") { it.text }
    cells(cols, true, Modifier.askable(names).spoken(names, links = false))
    Rule(thick = true)
    for (i in 0 until count) { val l = row(i); cells(l.cells, false, Modifier.askable(l.said, l.actions).spoken(l.said, l.links)); if (i < count - 1) Rule() }
}

/** The title of a row. A rank stands before it, and a title from a row [above] is grey. */
internal fun titled(cells: List<AnnotatedString>, title: Int, above: String?, soft: Color) = buildAnnotatedString {
    val grey = SpanStyle(color = soft, fontWeight = FontWeight.Normal); val own = above == null && cells[title].isNotBlank()
    if (title > 0) withStyle(grey) { append(cells[0].text); if (own || above != null) append("  ") }
    if (above != null) withStyle(grey) { append(above) } else append(cells[title])
}

/** The names of the title and of what stands at its right. A row that opens something ends with an arrow, so the names keep clear of it. */
@Composable
private fun ListHead(title: AnnotatedString, lead: AnnotatedString?, side: Dp, arrows: Boolean) {
    if (title.isBlank() && lead.isNullOrBlank()) return
    Row(Modifier.fillMaxWidth().padding(start = side, end = side + if (arrows) iconSize(18) + 8.dp else 0.dp, top = if (side > 0.dp) 11.dp else 0.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val style = T.small.copy(fontWeight = FontWeight.Bold)
        Words(title, style = style, color = C.text2, modifier = Modifier.weight(1f))
        if (!lead.isNullOrBlank()) Words(lead, style = style, color = C.text2, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
    }
}

/** One row as an entry: the title, the number that leads at its right, and the others follow, each with the name of its column. */
@Composable
private fun ListRow(cols: List<AnnotatedString>, l: Line, title: AnnotatedString, rest: List<Int>, lead: Int?, side: Dp, arrows: Boolean, big: Boolean, hold: ((String) -> Unit)?) {
    val soft = C.text2
    fun named(i: Int) = buildAnnotatedString { if (cols[i].isNotBlank()) { withStyle(SpanStyle(color = soft, fontWeight = FontWeight.Normal)) { append(cols[i].text) }; append(between(big)) }; append(l.cells[i]) }
    val number = lead?.let { l.cells[it] }?.takeIf { it.isNotBlank() }
    val strong = T.body.copy(fontWeight = FontWeight.ExtraBold)
    Row(Modifier.fillMaxWidth().then(if (l.marked) Modifier.background(C.surface2) else Modifier)
        .then(l.open?.let { Modifier.focusRing().clickable(role = Role.Button, onClick = it) } ?: Modifier)
        .askable(l.said, l.actions).spoken(l.said, l.links)
        .heightIn(min = 48.dp).padding(start = side, end = side, top = 11.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            if (big) {
                if (title.isNotBlank()) Words(title, style = strong, color = C.text, modifier = Modifier.held(title.text, hold))
                if (number != null) Words(named(lead), style = strong, color = C.text, modifier = Modifier.held(number.text, hold))
            } else if (title.isNotBlank() || number != null) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (title.isNotBlank()) Words(title, style = strong, color = C.text, modifier = Modifier.weight(1f).held(title.text, hold)) else Spacer(Modifier.weight(1f))
                if (number != null) Words(number, style = strong, color = C.text, textAlign = TextAlign.End, modifier = Modifier.held(number.text, hold))
            }
            rest.forEach { i -> Words(named(i), style = if (big) T.body else T.small, color = C.text, modifier = Modifier.held(l.cells[i].text, hold)) }
        }
        if (l.open != null) androidx.compose.material3.Icon(Ic.Chevron, null, Modifier.size(iconSize(18)), tint = C.text2)
        // The numbers of all rows end at one line.
        else if (arrows && !big) Spacer(Modifier.size(iconSize(18)))
    }
}

/** Under a table that has names and numbers. [turn] is another word that stands beside it. */
@Composable
internal fun AsChart(c: UiShow.Chart, files: () -> java.io.File?, turn: (@Composable () -> Unit)? = null) {
    var open by rememberSaveable(c) { mutableStateOf(false) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { turn?.invoke(); TextAction(if (open) "Hide the chart" else "Show as a chart") { open = !open } }
    if (open) ChartView(c, files)
}
