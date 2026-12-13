package app.caboose.share

import app.caboose.agent.ChartData
import app.caboose.agent.ChartNumbers
import app.caboose.agent.ChartScale
import app.caboose.agent.UiShow
import kotlin.math.abs
import kotlin.math.ceil

/** The colours of a drawing on paper. A web page gives them names, so that it can follow light and dark. */
internal enum class Ink { Red, Text, Soft, Rule, Ground }

/** One mark of a drawing, in points from its top left corner. [Words] stand on their base line [y] and stay text. */
internal sealed interface Mark {
    data class Box(val x: Float, val y: Float, val w: Float, val h: Float, val ink: Ink, val hollow: Boolean = false) : Mark
    data class Line(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val ink: Ink, val thick: Float, val dash: List<Float> = emptyList()) : Mark
    data class Dot(val x: Float, val y: Float, val r: Float, val ink: Ink, val hollow: Boolean = false) : Mark
    data class Words(val x: Float, val y: Float, val text: String, val size: Float, val bold: Boolean = false, val ink: Ink = Ink.Text) : Mark
}
internal class Drawing(val w: Float, val h: Float, val marks: List<Mark>)

/** A chart for paper and for a web page. The same reading as on the screen, but nobody can tap it, so every value or scale is written. */
internal object ChartPaper {
    private const val TEXT = 10.5f
    private const val SMALL = 9.5f
    private val inks = listOf(Ink.Red, Ink.Text, Ink.Soft)
    private fun dash(i: Int) = when (i) { 1 -> listOf(7f, 4f); 2 -> listOf(1.5f, 3f); else -> emptyList() }

    /** [measure] says how wide words are in a size, bold or not. */
    fun of(c: UiShow.Chart, w: Float, measure: (String, Float, Boolean) -> Float): Drawing {
        val out = mutableListOf<Mark>(); var y = 0f
        fun wrap(s: String, size: Float, bold: Boolean, room: Float): List<String> {
            val lines = mutableListOf(""); for (word in s.split(Regex("\\s+"))) { val t = (lines.last() + " " + word).trim(); if (lines.last().isEmpty() || measure(t, size, bold) <= room) lines[lines.lastIndex] = t else lines += word }
            return lines
        }
        fun say(s: String, size: Float, bold: Boolean = false, ink: Ink = Ink.Text, room: Float = w) = wrap(s, size, bold, room).forEach { y += size * 1.25f; out += Mark.Words(0f, y - size * 0.25f, it, size, bold, ink) }
        if (c.title.isNotBlank()) { say(c.title, 12f, bold = true); y += 5 }
        if (c.series.size > 1 && c.kind != "range") {
            var x = 0f; y += 13
            c.series.indices.forEach { i ->
                val n = ChartData.name(c, i); val need = 24 + measure(n, TEXT, false)
                if (x > 0 && x + need > w) { x = 0f; y += 15 }
                when (c.kind) { "line" -> { out += Mark.Line(x, y - 4, x + 18, y - 4, inks[i], 2.2f, dash(i)); out += point(i, x + 9, y - 4) }; "point" -> out += point(i, x + 9, y - 4); else -> out += bar(i, x, y - 8, 18f, 8f) }
                out += Mark.Words(x + 24, y, n, TEXT); x += need + 16
            }
            y += 8
        }
        if (c.kind == "pie" || c.kind == "range" || c.kind == "bar" && !ChartData.ordered(c.x)) {
            val values = c.series.flatMap { it.y.filterNotNull() }
            val scale = if (c.kind == "pie") ChartScale(0.0, c.series[0].y.filterNotNull().sum().takeIf { it > 0 } ?: 1.0, emptyList()) else if (c.kind == "bar" && values.any { it != 0.0 }) ChartScale(minOf(0.0, values.min()), maxOf(0.0, values.max()), emptyList()) else ChartScale.of(values, base = c.kind == "bar")
            val one = c.series.size == 1 || c.kind == "range"
            for (i in c.x.indices) {
                val v = if (one) ChartData.value(c, i, 0) else ""; val vw = if (v.isEmpty()) 0f else measure(v, TEXT, true) + 12
                y += 4; val top = y
                if (vw < w * 0.6f) { say(c.x[i], TEXT, room = w - vw); if (v.isNotEmpty()) out += Mark.Words(w - vw + 12, top + TEXT, v, TEXT, true) } else { say(c.x[i], TEXT); say(v, TEXT, true) }
                y += 2
                if (c.kind == "range") {
                    val a = c.series[0].y[i]; val b = c.series.getOrNull(1)?.y?.get(i); out += Mark.Box(0f, y, w, 8f, Ink.Ground)
                    val from = (a ?: b)?.let { scale.at(it) * w }; val to = (b ?: a)?.let { scale.at(it) * w }
                    if (from != null && to != null) out += Mark.Box(minOf(from, w - 3), y, (to - from).coerceAtLeast(3f), 8f, Ink.Red)
                    y += 10
                } else c.series.indices.forEach { s ->
                    val n = c.series[s].y[i]
                    // Its own value stands behind each bar where there are several.
                    val words = if (one) "" else ChartData.value(c, i, s); val room = if (one) w else w - c.series.indices.maxOf { measure(ChartData.value(c, i, it), SMALL, false) } - 8
                    if (c.kind == "pie") out += Mark.Box(0f, y, room, 8f, Ink.Ground)
                    if (n != null) { val zero = scale.at(0.0) * room; val x = scale.at(n) * room; out += bar(s, minOf(zero, x), y, abs(x - zero).coerceAtLeast(if (n == 0.0) 0.5f else 1.5f), 8f) }
                    if (words.isNotEmpty()) out += Mark.Words(room + 8, y + 7.5f, words, SMALL)
                    y += if (one) 10f else 11f
                }
            }
            if (c.kind == "range") { val d = ChartNumbers.decimals(listOf(scale.lo, scale.hi)); y += 11; listOf(scale.lo, scale.hi).map { ChartNumbers.with(ChartNumbers.text(it, d), c.unit) }.let { (a, b) -> out += Mark.Words(0f, y, a, SMALL, ink = Ink.Soft); out += Mark.Words(w - measure(b, SMALL, false), y, b, SMALL, ink = Ink.Soft) }; y += 3 }
        } else y = plot(c, w, y, measure, out)
        if (c.more > 0) { y += 2; say("+${c.more} more", SMALL, ink = Ink.Soft) }
        return Drawing(w, y + 4, out)
    }

    private fun bar(i: Int, x: Float, y: Float, w: Float, h: Float): Mark = if (i < 2) Mark.Box(x, y, w, h, inks[i]) else Mark.Box(x + 0.6f, y + 0.6f, (w - 1.2f).coerceAtLeast(0.5f), (h - 1.2f).coerceAtLeast(0.5f), inks[i], hollow = true)
    private fun point(i: Int, x: Float, y: Float): Mark = if (i == 1) Mark.Box(x - 2.6f, y - 2.6f, 5.2f, 5.2f, Ink.Text) else Mark.Dot(x, y, 2.8f, inks[i], hollow = i == 2)

    /** Time or numbers from left to right. Returns where it ends. */
    private fun plot(c: UiShow.Chart, w: Float, from: Float, measure: (String, Float, Boolean) -> Float, out: MutableList<Mark>): Float {
        val n = c.x.size; val points = c.kind == "point"
        val xs = if (points) c.x.map { ChartNumbers.one(it) ?: 0.0 } else emptyList()
        val along = if (points) ChartScale.of(xs, base = false) else null
        val scale = ChartScale.of(c.series.flatMap { it.y.filterNotNull() }, base = c.kind == "bar"); val d = ChartNumbers.decimals(scale.steps)
        val side = scale.steps.maxOf { measure(ChartNumbers.text(it, d), SMALL, false) } + 8; val room = w - side
        val top = from + 8; val low = top + 170
        fun at(v: Double) = low - scale.at(v) * (low - top)
        fun place(i: Int) = if (along != null) side + room * along.at(xs[i]) else side + room * (i + 0.5f) / n
        scale.steps.forEach { v ->
            out += Mark.Line(side, at(v), w, at(v), if (v == 0.0 || v == scale.steps.first()) Ink.Soft else Ink.Rule, if (v == 0.0) 1.2f else 0.6f)
            val t = ChartNumbers.text(v, d); out += Mark.Words(side - 8 - measure(t, SMALL, false), at(v) + SMALL * 0.35f, t, SMALL, ink = Ink.Soft)
        }
        val names = along?.steps?.map { ChartNumbers.text(it, ChartNumbers.decimals(along.steps)) } ?: c.x
        val every = ceil((names.maxOf { measure(it, SMALL, false) } + 8) / (room / names.size)).toInt().coerceIn(1, names.size)
        names.forEachIndexed { i, t -> if (i % every == 0) { val wide = measure(t, SMALL, false); val x = if (along != null) side + room * along.at(along.steps[i]) else place(i); out += Mark.Words((x - wide / 2).coerceIn(0f, maxOf(0f, w - wide)), low + 13, t, SMALL, ink = Ink.Soft) } }
        c.series.indices.forEach { s ->
            val ys = c.series[s].y
            if (c.kind == "bar") { val band = room / n; val thick = band * 0.72f / c.series.size
                ys.forEachIndexed { i, v -> if (v != null) { val a = at(maxOf(0.0, v)); out += bar(s, side + band * i + band * 0.14f + thick * s, a, (thick - 0.6f).coerceAtLeast(0.5f), (at(minOf(0.0, v)) - a).coerceAtLeast(0.5f)) } }
            } else {
                var last: Pair<Float, Float>? = null
                ys.forEachIndexed { i, v -> if (v == null) last = null else { val p = place(i) to at(v); if (!points) last?.let { out += Mark.Line(it.first, it.second, p.first, p.second, inks[s], 2.2f, dash(s)) }; if (points || n <= 16) out += point(s, p.first, p.second); last = p } }
            }
        }
        val note = listOfNotNull(c.unit.takeIf { it.isNotBlank() }?.let { "In $it." }, if (scale.zero) null else "The scale starts at ${ChartNumbers.text(scale.lo, d)}, not at 0.").joinToString(" ")
        if (note.isNotEmpty()) out += Mark.Words(0f, low + 30, note, SMALL, ink = Ink.Soft)
        return low + if (note.isNotEmpty()) 34 else 18
    }
}
