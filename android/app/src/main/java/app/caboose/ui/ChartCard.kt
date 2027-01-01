package app.caboose.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.caboose.agent.ChartData
import app.caboose.agent.ChartNumbers
import app.caboose.agent.ChartScale
import app.caboose.agent.UiShow
import app.caboose.share.ChatText
import app.caboose.share.ShareFiles
import java.io.File

// The charts of docs/architecture/generative-ui.md. Names go down the side with their value beside them, time goes from left to right.

private const val ROWS = 8

/** How one person looks at one chart. It outlives a scroll and a turn of the phone, and is not saved with the chat. */
@Stable
private class ChartState(table: Boolean, by: String, down: Boolean, hidden: Set<Int>, sel: Int) {
    var table by mutableStateOf(table); var by by mutableStateOf(by); var down by mutableStateOf(down)
    var hidden by mutableStateOf(hidden); var sel by mutableIntStateOf(sel)
    /** The same way twice turns the order round. */
    fun sort(way: String) { if (by == way) down = !down else { by = way; down = way == "value" } }
    companion object {
        val Saver = androidx.compose.runtime.saveable.listSaver<ChartState, Any>({ listOf(it.table, it.by, it.down, it.hidden.joinToString(","), it.sel) },
            { ChartState(it[0] as Boolean, it[1] as String, it[2] as Boolean, (it[3] as String).split(',').mapNotNull(String::toIntOrNull).toSet(), it[4] as Int) })
    }
}

/** [files] is where a picture of it goes on its way to another app: the folder of a temporary chat, or null for the usual one. */
@Composable
internal fun ChartView(c: UiShow.Chart, files: () -> File? = { null }, source: String? = "From the assistant") {
    val st = rememberSaveable(c, saver = ChartState.Saver) { ChartState(false, "", false, emptySet(), -1) }
    var large by rememberSaveable { mutableStateOf(false) }
    CardFrame(c, emptyList(), actions = {
        TextAction(if (st.table) "Chart" else "Table", C.text, if (st.table) "Show as a chart" else "Show as a table") { st.table = !st.table }
        TextAction("Large", C.text, "Show the chart large") { large = true }
    }, source = source) { ChartBody(c, st, whole = false); SortChips(c, st) }
    if (large) Large(c, st, files) { large = false }
}

/** Opens the chart full screen over Live, reusing the chat's viewer. */
@Composable
internal fun ChartLarge(c: UiShow.Chart, files: () -> File? = { null }, onClose: () -> Unit) {
    val st = rememberSaveable(c, saver = ChartState.Saver) { ChartState(false, "", false, emptySet(), -1) }
    Large(c, st, files, onClose)
}

@Composable
private fun Large(c: UiShow.Chart, st: ChartState, files: () -> File?, onClose: () -> Unit) = FullScreenDialog(C.bg, onClose) {
    val ctx = LocalContext.current
    val sheet = rememberOneSheet()
    val layer = rememberGraphicsLayer()
    val bg = C.bg
    Column(Modifier.fillMaxSize().background(bg).safeDrawingPadding()) {
        FlowBar {
            TextAction(if (st.table) "Chart" else "Table", C.text, if (st.table) "Show as a chart" else "Show as a table") { st.table = !st.table }
            TextAction("Share") { sheet.open { sharePicture(ctx, layer.toImageBitmap().asAndroidBitmap(), c, files()) } }
            IconBtn(Ic.Close, "Close", onClick = onClose)
        }
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
            // What is shared is what is seen, with its title.
            Column(Modifier.fillMaxWidth().drawWithContent { layer.record { drawRect(bg); this@drawWithContent.drawContent() }; drawLayer(layer) }.padding(16.dp, 8.dp, 16.dp, 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (c.title.isNotBlank()) Text(c.title, style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text, modifier = Modifier.semantics { heading() })
                ChartBody(c, st, whole = true)
            }
            Box(Modifier.padding(horizontal = 16.dp)) { SortChips(c, st) }
        }
    }
}

@Composable private fun FlowBar(content: @Composable () -> Unit) = Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) { content() }

/** True when the share sheet came. */
internal suspend fun sharePicture(ctx: Context, hard: Bitmap, c: UiShow.Chart, dir: File?): Boolean {
    if (dir != null) app.caboose.agent.TempResidue.recordExport(app.caboose.agent.TempResidue.ExportKind.SHARE, true)
    val sent = ShareFiles.hand(ctx, make = {
        val b = hard.copy(Bitmap.Config.ARGB_8888, false)
        ShareFiles.pass(ctx, ShareFiles.folder(ctx, dir), ChatText.fileName(c.title.ifBlank { "Chart" }), ShareFiles.PNG) { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    })
    if (sent != ShareFiles.Sent.DONE) ShareFiles.tell(ctx, sent.why)
    return sent == ShareFiles.Sent.DONE
}

/** The names go down the side, so they can be sorted. */
private fun down(c: UiShow.Chart) = c.kind == "pie" || c.kind == "range" || (c.kind == "bar" && !ChartData.ordered(c.x))

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChartBody(c: UiShow.Chart, st: ChartState, whole: Boolean) {
    if (st.table) { val (cols, rows) = remember(c) { ChartData.table(c) }; TableBody(cols, rows, "", whole, pick = false); return }
    if (c.series.size > 1 && c.kind != "range") FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        c.series.indices.forEach { i -> SeriesName(c, i, i !in st.hidden) { on -> val h = if (on) st.hidden - i else st.hidden + i; if (h.size < c.series.size) st.hidden = h } }
    }
    // Large text leaves no room for names under the bars, so they stand above them.
    if (down(c) || c.kind == "bar" && bigText()) SideBars(c, st, whole) else Plot(c, st, whole)
}

/** Its mark looks like its bars or its line, so the names can be told apart without colour. A tap hides it. */
@Composable
private fun SeriesName(c: UiShow.Chart, i: Int, on: Boolean, onChange: (Boolean) -> Unit) {
    val ink = if (on) inks()[i] else C.edge
    Row(Modifier.heightIn(min = 48.dp).focusRing().toggleable(on, role = Role.Switch, onValueChange = onChange).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Canvas(Modifier.size(22.dp, 12.dp)) { if (c.kind == "line") drawLine(ink, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 3.dp.toPx(), pathEffect = dash(i)) else if (c.kind == "point") mark(i, ink, center) else bar(i, ink, Offset.Zero, size) }
        Text(ChartData.name(c, i), style = T.small.copy(textDecoration = if (on) null else androidx.compose.ui.text.style.TextDecoration.LineThrough), color = if (on) C.text else C.text3)
    }
}

/** Red first, then neutral: a chart is no place for the colours of the lamps. */
@Composable private fun inks() = listOf(C.accent, C.text, C.text2)
private fun DrawScope.dash(i: Int) = when (i) { 1 -> PathEffect.dashPathEffect(floatArrayOf(9.dp.toPx(), 5.dp.toPx())); 2 -> PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 4.dp.toPx())); else -> null }
private fun DrawScope.bar(i: Int, ink: Color, at: Offset, size: Size, alpha: Float = 1f) {
    if (i < 2) { drawRect(ink, at, size, alpha); return }
    // The third one is an outline.
    val w = 2.dp.toPx()
    drawRect(ink, Offset(at.x + w / 2, at.y + w / 2), Size((size.width - w).coerceAtLeast(1f), (size.height - w).coerceAtLeast(1f)), alpha, style = Stroke(w))
}
private fun DrawScope.mark(i: Int, ink: Color, at: Offset, big: Boolean = false) {
    val r = (if (big) 7 else 4).dp.toPx()
    when (i) { 0 -> drawCircle(ink, r, at); 1 -> drawRect(ink, Offset(at.x - r, at.y - r), Size(r * 2, r * 2)); else -> drawCircle(ink, r, at, style = Stroke(2.dp.toPx())) }
}

// ---- names down the side ---------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SideBars(c: UiShow.Chart, st: ChartState, whole: Boolean) {
    var all by rememberSaveable { mutableStateOf(false) }
    val shown = c.series.indices.filter { it !in st.hidden }
    val order = remember(c, st.by, st.down, st.hidden) { ChartData.order(c, st.by, st.down, st.hidden) }
    val scale = remember(c, st.hidden) { if (c.kind == "pie") ChartScale(0.0, c.series[0].y.filterNotNull().sum(), emptyList()) else shown.flatMap { c.series[it].y.filterNotNull() }.let { v ->
            // The longest bar fills the line: each has its value beside it, so there are no steps to round to.
            if (c.kind == "bar" && v.any { it != 0.0 }) ChartScale(minOf(0.0, v.min()), maxOf(0.0, v.max()), emptyList()) else ChartScale.of(v, base = c.kind == "bar")
        } }
    val inks = inks(); val ground = C.surface2
    val decimals = remember(c) { ChartNumbers.decimals(c.series.flatMap { it.y.filterNotNull() }) }
    Column {
        order.take(if (whole || all) order.size else ROWS).forEach { i ->
            val on = st.sel == i
            val more = if (on) shown.map { s -> ChartData.against(c, i, s).let { a -> if (a.isEmpty() || shown.size == 1) a else ChartData.name(c, s) + ": " + a } }.filter { it.isNotEmpty() } else emptyList()
            val said = if (c.kind == "range" || c.kind == "pie") ChartData.value(c, i, 0) else shown.joinToString(", ") { s -> (if (c.series.size > 1) ChartData.name(c, s) + " " else "") + ChartData.value(c, i, s) }
            Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(CardShape).clickable(onClickLabel = if (c.kind == "bar") "Compare" else null) { st.sel = if (on) -1 else i }
                .clearAndSetSemantics { contentDescription = "${c.x[i]}, $said" + more.joinToString("") { ". $it" }; role = Role.Button; if (on) selected = true; onClick { st.sel = if (on) -1 else i; true } }
                .padding(vertical = 7.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                val one = c.series.size == 1 || c.kind == "range"
                // Only the bars step back, the numbers stay readable.
                val line = Modifier.fillMaxWidth().height(10.dp).alpha(if (st.sel >= 0 && !on) 0.45f else 1f)
                Pair(one, c.x[i], if (one) said else "")
                if (c.kind == "range") {
                    val a = c.series[0].y[i]; val b = c.series[1].y[i]
                    Canvas(line) {
                        drawRect(ground)
                        if (a != null && b != null) { val x = scale.at(a) * size.width; drawRect(inks[0], Offset(x, 0f), Size((scale.at(b) * size.width - x).coerceAtLeast(3.dp.toPx()), size.height)) }
                        else (a ?: b)?.let { drawRect(inks[0], Offset(scale.at(it) * size.width, 0f), Size(3.dp.toPx(), size.height)) }
                    }
                } else shown.forEach { s ->
                    val v = c.series[s].y[i]
                    if (!one) Text(ChartData.value(c, i, s), style = T.mono, color = C.text2)
                    Canvas(line) {
                        if (c.kind == "pie") drawRect(ground)
                        if (v != null) { val zero = scale.at(0.0) * size.width; val x = scale.at(v) * size.width
                            bar(s, inks[s], Offset(minOf(zero, x), 0f), Size(kotlin.math.abs(x - zero).coerceAtLeast(if (v == 0.0) 1f else 2.dp.toPx()), size.height)) }
                    }
                }
                more.forEach { Text(it, style = T.small, color = C.text2) }
            }
        }
    }
    // A bar from 10 to 20 says nothing without the ends of what it lies on.
    if (c.kind == "range") Row { listOf(scale.lo, scale.hi).forEachIndexed { k, v -> Text(ChartNumbers.with(ChartNumbers.text(v, decimals.coerceAtMost(if (v % 1.0 == 0.0) 0 else 2)), c.unit), style = T.mono.copy(fontSize = 12.sp), color = C.text3, modifier = if (k == 0) Modifier.weight(1f) else Modifier) } }
    if (!whole && !all && order.size > ROWS) TextAction("Show all ${order.size}") { all = true }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SortChips(c: UiShow.Chart, st: ChartState) {
    if (st.table || !down(c)) return
    if (c.x.size > 2) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("value" to "By value", "name" to "By name").forEach { (way, label) ->
            val on = st.by == way
            Chip(label + if (!on) "" else if (st.down) " ↓" else " ↑", on, Modifier.semantics { stateDescription = if (!on) "Not sorted" else if (way == "value") (if (st.down) "Highest first" else "Lowest first") else if (st.down) "Z to A" else "A to Z" }) { st.sort(way) }
        }
    }
}

/** Name and value on one line. Large text gets a line for each. */
@Composable
private fun Pair(one: Boolean, name: String, value: String) {
    if (one && LocalDensity.current.fontScale <= 1.3f && value.length <= 18) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(name, style = T.small, color = C.text, modifier = Modifier.weight(1f)); Text(value, style = T.monoB, color = C.text)
    } else { Text(name, style = T.small, color = C.text); if (value.isNotEmpty()) Text(value, style = T.monoB, color = C.text) }
}

// ---- from left to right ----------------------------------------------------------------------------

/** How high the large view draws: what the window leaves beside the title and the bar, but not so high that a narrow window gets a tower. */
internal fun largeChartDp(win: Win) = minOf(win.heightDp - 370, win.widthDp * 2 / 3).coerceAtLeast(360)

@Composable
private fun Plot(c: UiShow.Chart, st: ChartState, whole: Boolean) {
    val shown = c.series.indices.filter { it !in st.hidden }
    val n = c.x.size
    val points = c.kind == "point"
    val xs = remember(c) { if (points) c.x.map { ChartNumbers.one(it) ?: 0.0 } else emptyList() }
    val along = remember(c) { if (points) ChartScale.of(xs, base = false) else null }
    val scale = remember(c, st.hidden) { ChartScale.of(shown.flatMap { c.series[it].y.filterNotNull() }, base = c.kind == "bar") }
    val d = remember(scale) { ChartNumbers.decimals(scale.steps) }
    val read = st.sel.takeIf { it in 0 until n }?.let { i -> c.x[i] + ": " + shown.joinToString(", ") { s -> (if (c.series.size > 1) ChartData.name(c, s) + " " else "") + ChartData.value(c, i, s) } }
    // It has its place before anything is picked, so the chart does not move under the finger.
    Text(read ?: "Tap or drag to read a value.", style = if (read == null) T.small else T.monoB, color = if (read == null) C.text3 else C.text, minLines = if (c.series.size > 1) 2 else 1, modifier = Modifier.semantics { if (read != null) liveRegion = LiveRegionMode.Polite })
    val inks = inks(); val line = C.line; val strong = C.text3; val tint = C.surface2; val amber = C.amber
    val m = rememberTextMeasurer()
    val small = T.mono.copy(fontSize = 12.sp, lineHeight = 14.sp, color = C.text2)
    val sp = LocalDensity.current
    val side = with(sp) { remember(scale, sp.fontScale) { scale.steps.maxOf { m.measure(ChartNumbers.text(it, d), small).size.width }.toFloat() + 8.dp.toPx() } }
    val foot = with(sp) { m.measure("0", small).size.height + 8.dp.toPx() }
    val win = rememberWin()
    val high = if (whole) largeChartDp(win).dp else 200.dp
    fun place(i: Int, w: Float) = if (along != null) side + (w - side) * along.at(xs[i]) else side + (w - side) * (i + 0.5f) / n
    fun pick(x: Float, w: Float) { st.sel = (0 until n).minBy { kotlin.math.abs(place(it, w) - x) } }
    Canvas(Modifier.fillMaxWidth().height(high + with(sp) { foot.toDp() })
        .focusRing(CardShape)
        .onKeyEvent { e -> if (e.type != KeyEventType.KeyDown) false else when (e.key) { Key.DirectionLeft -> { st.sel = (st.sel - 1).coerceAtLeast(0); true }; Key.DirectionRight -> { st.sel = (st.sel + 1).coerceAtMost(n - 1); true }; else -> false } }
        .focusable()
        .pointerInput(c, side) { detectTapGestures { pick(it.x, size.width.toFloat()) } }
        // Sideways only, so the thread still scrolls under a finger that goes up.
        .pointerInput(c, side) { detectHorizontalDragGestures { e, _ -> e.consume(); pick(e.position.x, size.width.toFloat()) } }
        // A screen reader steps through the values as through a slider.
        .semantics {
            contentDescription = UiShow.summary(c); stateDescription = read ?: "No value picked"
            progressBarRangeInfo = ProgressBarRangeInfo(st.sel.coerceAtLeast(0).toFloat(), 0f..(n - 1).toFloat(), (n - 2).coerceAtLeast(0))
            setProgress { v -> Math.round(v).coerceIn(0, n - 1).let { i -> (i != st.sel).also { st.sel = i } } }
        }) {
        val w = size.width; val h = size.height - foot
        val top = 8.dp.toPx()
        fun y(v: Double) = h - scale.at(v) * (h - top)
        scale.steps.forEach { v ->
            drawLine(if (v == 0.0 || v == scale.steps.first()) strong else line, Offset(side, y(v)), Offset(w, y(v)), if (v == 0.0) 2.dp.toPx() else 1.dp.toPx())
            val t = m.measure(ChartNumbers.text(v, d), small)
            drawText(t, topLeft = Offset(side - 8.dp.toPx() - t.size.width, (y(v) - t.size.height / 2f).coerceAtLeast(0f)))
        }
        st.sel.takeIf { it in 0 until n }?.let { i -> if (c.kind == "bar") drawRect(tint, Offset(side + (w - side) * i / n, top), Size((w - side) / n, h - top)) else drawLine(strong, Offset(place(i, w), top), Offset(place(i, w), h), 2.dp.toPx()) }
        // As many names as fit without touching.
        val names = (0 until if (along != null) along.steps.size else n).map { i ->
            val label = if (along != null) ChartNumbers.text(along.steps[i], ChartNumbers.decimals(along.steps)) else c.x[i]
            val full = m.measure(label, small, maxLines = 1)
            val most = ((w - side) * 0.9f).toInt().coerceAtLeast(1)
            if (full.size.width <= most) full else m.measure(label, small, overflow = TextOverflow.Ellipsis, maxLines = 1, constraints = Constraints(maxWidth = most))
        }
        val wide = names.maxOf { it.size.width } + 8.dp.toPx()
        val every = kotlin.math.ceil(wide / ((w - side) / names.size)).toInt().coerceAtLeast(1)
        names.forEachIndexed { i, t -> if (i % every == 0) { val x = if (along != null) side + (w - side) * along.at(along.steps[i]) else place(i, w); drawText(t, topLeft = Offset((x - t.size.width / 2f).coerceIn(0f, w - t.size.width), h + 6.dp.toPx())) } }
        c.ref?.let { ref ->
            val yRef = y(ref)
            if (yRef in top..h) drawLine(amber, Offset(side, yRef), Offset(w, yRef), 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))
        }
        when (c.kind) {
            "bar" -> {
                val band = (w - side) / n; val thick = band * 0.72f / shown.size
                shown.forEachIndexed { k, s -> c.series[s].y.forEachIndexed { i, v -> if (v != null) {
                    val a = y(maxOf(0.0, v)); val b = y(minOf(0.0, v))
                    bar(s, inks[s], Offset(side + band * i + band * 0.14f + thick * k, a), Size((thick - if (shown.size > 1) 1.dp.toPx() else 0f).coerceAtLeast(1f), (b - a).coerceAtLeast(1f)))
                } } }
            }
            "point" -> shown.forEach { s -> c.series[s].y.forEachIndexed { i, v -> if (v != null) mark(s, inks[s], Offset(place(i, w), y(v)), i == st.sel) } }
            else -> shown.forEach { s ->
                var prev: Offset? = null
                c.series[s].y.forEachIndexed { i, v ->
                    if (v == null) { prev = null; return@forEachIndexed }
                    val o = Offset(place(i, w), y(v)); prev?.let { drawLine(inks[s], it, o, 3.dp.toPx(), pathEffect = dash(s)) }
                    if (n <= 16 || i == st.sel) mark(s, inks[s], o, i == st.sel); prev = o
                }
            }
        }
    }
    if (c.unit.isNotBlank() || !scale.zero) Text(listOfNotNull(c.unit.takeIf { it.isNotBlank() }?.let { "In $it." }, if (scale.zero) null else "The scale starts at ${ChartNumbers.text(scale.lo, d)}, not at 0.").joinToString(" "), style = T.small, color = C.text3)
}
