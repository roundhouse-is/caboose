package app.caboose.agent

import kotlinx.serialization.json.*
import java.text.DateFormatSymbols
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/** Numbers as people and models write them: "1,200", "1.173,20 €", "~12%", "CHF 1'200". */
object ChartNumbers {
    private val BEFORE = Regex("^(?:[~≈<>≤≥±+]|[$€£¥₹]|US\\$|[A-Z]{3}\\s|ca\\.\\s|\\s)*")
    private val BODY = Regex("^([-−]?\\d[\\d.,'’\\s\\u00A0\\u202F]*)([^\\d]{0,12})$")
    private val AGAIN = Regex("(?<=[^\\s(])\\s*\\([^()]*\\d[^()]*\\)\\z")
    private val GROUPED = Regex("\\d{1,3}([.,]\\d{3})+")

    /** The digits and signs of one number, and what is written around it. Null when the text is not one number. */
    private fun parts(s: String): Pair<String, String>? {
        // "8,849 m (29,032 ft)" is one number and the same once more.
        val t = s.trim().replace('−', '-').replace(AGAIN, "")
        val neg = t.startsWith("-")
        val b = t.removePrefix("-").replace(BEFORE, "")
        val m = BODY.matchEntire(b) ?: return null
        val digits = m.groupValues[1].trim().trimEnd('.', ',').replace(Regex("['’\\s\\u00A0\\u202F]"), "")
        val around = (t.removePrefix("-").removeSuffix(b) + m.groupValues[2]).replace(Regex("[~≈<>≤≥±+\\s]|ca\\."), "").trim('.', ',', ')', '(')
        return (if (neg && !digits.startsWith("-")) "-$digits" else digits) to around
    }

    /** [comma] says which sign comes before the decimals, null when the column does not tell. */
    private fun value(digits: String, comma: Boolean?): Double? {
        val dot = digits.lastIndexOf('.'); val com = digits.lastIndexOf(',')
        val bare = digits.removePrefix("-")
        val t = when {
            dot >= 0 && com >= 0 -> if (com > dot) digits.replace(".", "").replace(',', '.') else digits.replace(",", "")
            com >= 0 -> if (comma != true && GROUPED.matches(bare)) digits.replace(",", "") else if (digits.count { it == ',' } == 1) digits.replace(',', '.') else return null
            dot >= 0 -> if (GROUPED.matches(bare) && (comma == true || digits.count { it == '.' } > 1)) digits.replace(".", "") else digits
            else -> digits
        }
        return t.toDoubleOrNull()?.takeIf { it.isFinite() }
    }

    fun one(s: String): Double? = parts(s)?.let { value(it.first, null) }

    class Column(val values: List<Double?>, /** What stands at every number, such as a currency. Blank when they differ. */ val unit: String, val mixed: Boolean)

    /** A whole column says more than one cell: next to "1.173,20" the point in "1.200" cannot be a decimal one. */
    fun column(cells: List<String>): Column {
        val p = cells.map(::parts)
        fun tells(sign: Char, other: Char) = p.any { it != null && it.first.lastIndexOf(sign).let { i -> i >= 0 && (it.first.lastIndexOf(other) in 0 until i || it.first.length - i != 4) } }
        val money = p.filterNotNull().all { it.second.isNotEmpty() && it.second.none { c -> c == '%' } }
        val comma = when {
            tells(',', '.') -> true
            tells('.', ',') -> false
            // "1.173 €" in every cell: prices have two decimals or none.
            money && p.filterNotNull().let { l -> l.isNotEmpty() && l.all { GROUPED.matches(it.first.removePrefix("-")) && ',' !in it.first } } -> true
            else -> null
        }
        val around = p.filterNotNull().map { it.second }.filter { it.isNotEmpty() }.distinct()
        return Column(p.map { it?.let { (d, _) -> value(d, comma) } }, around.singleOrNull().orEmpty(), around.size > 1)
    }

    /** How many decimals a set of values needs, so that all of them are written alike. */
    fun decimals(values: List<Double>): Int {
        val top = values.maxOfOrNull { abs(it) } ?: return 0
        val most = if (top >= 1) 2 else (ceil(-log10(top.coerceAtLeast(1e-9))).toInt() + 1).coerceIn(2, 6)
        return (0..most).firstOrNull { d -> values.all { v -> val x = v * 10.0.pow(d); abs(x - Math.round(x)) < 1e-6 * maxOf(1.0, abs(x)) } }?.let { if (it == 1 && top >= 100) 2 else it } ?: most
    }
    fun text(v: Double, decimals: Int, locale: Locale = Locale.getDefault()): String =
        NumberFormat.getInstance(locale).apply { minimumFractionDigits = decimals; maximumFractionDigits = decimals }.format(if (v == 0.0) 0.0 else v)
    fun with(number: String, unit: String) = if (unit.isBlank()) number else if (unit == "%" || unit.startsWith("°")) number + unit else "$number $unit"
}

/** The step lines of an axis, at round numbers. [zero] is false when the axis starts above it. */
data class ChartScale(val lo: Double, val hi: Double, val steps: List<Double>) {
    val zero get() = lo <= 0 && hi >= 0
    fun at(v: Double) = ((v - lo) / (hi - lo)).toFloat()
    companion object {
        /** [base] starts the axis at zero: the length of a bar is its value. A line or a point may start higher, which the chart then says. */
        fun of(values: List<Double>, base: Boolean, count: Int = 4): ChartScale {
            var lo = values.minOrNull() ?: 0.0; var hi = values.maxOrNull() ?: 1.0
            // Near zero anyway, so it may as well start there.
            if (base || (lo > 0 && lo < hi * 0.4)) lo = minOf(0.0, lo)
            if (base) hi = maxOf(0.0, hi)
            if (hi == lo) { if (lo == 0.0) hi = 1.0 else { val d = abs(lo) * 0.1; if (base) (if (lo > 0) lo = 0.0 else hi = 0.0) else { lo -= d; hi += d } } }
            val raw = (hi - lo) / count
            val mag = 10.0.pow(floor(log10(raw)))
            val step = listOf(1.0, 2.0, 2.5, 5.0, 10.0).first { it * mag >= raw * 0.999 } * mag
            val from = floor(lo / step + 1e-9) * step; val to = ceil(hi / step - 1e-9) * step
            return ChartScale(from, to, generateSequence(from) { it + step }.takeWhile { it <= to + step * 1e-6 }.take(12).map { if (abs(it) < step * 1e-6) 0.0 else it }.toList())
        }
    }
}

/** Reads the data of a chart out of the shapes that models write, and picks the kind that fits it. */
object ChartData {
    const val MAX_UNIT = 16; const val MAX_NAMES = 24
    /** A course over time is still easy to read with more points, and one that was cut would show another course. */
    const val MAX_POINTS = 60
    const val MAX_SERIES = 3
    val KINDS = listOf("bar", "line", "pie", "point", "range")
    private val kindAlias = mapOf("column" to "bar", "columns" to "bar", "bars" to "bar", "barh" to "bar", "hbar" to "bar", "horizontalbar" to "bar", "horizontal_bar" to "bar", "histogram" to "bar",
        "lines" to "line", "area" to "line", "timeseries" to "line", "donut" to "pie", "doughnut" to "pie", "share" to "pie", "shares" to "pie", "percent" to "pie",
        "scatter" to "point", "points" to "point", "scatterplot" to "point", "dots" to "point", "ranges" to "range", "span" to "range", "minmax" to "range")

    fun kindOf(word: String?): String? = word?.trim()?.lowercase()?.let { w -> if (w in KINDS) w else kindAlias[w] }

    class Raw(val x: List<String>, val series: List<UiShow.Series>, val numericX: Boolean, val range: Boolean, val more: Int, val unit: String)

    private fun JsonObject.a(vararg k: String): JsonArray? = k.firstNotNullOfOrNull { this[it] as? JsonArray }
    private fun JsonObject.s(vararg k: String): String = k.firstNotNullOfOrNull { (this[it] as? JsonPrimitive)?.takeIf { p -> p !is JsonNull }?.content }.orEmpty()
    private fun word(e: JsonElement?): String = (e as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { p -> if (p.isString) p.content else p.doubleOrNull?.let { if (it == floor(it) && abs(it) < 1e15) it.toLong().toString() else it.toString() } ?: p.content }.orEmpty()
    private fun isNum(e: JsonElement?) = (e as? JsonPrimitive)?.let { it !is JsonNull && (if (it.isString) ChartNumbers.one(it.content) != null else it.doubleOrNull != null) } == true

    private class Part(val name: String, val y: List<JsonElement?>)

    private val LISTS = setOf("x", "y", "series", "datasets", "data", "values", "labels", "names", "categories", "rows", "items", "points", "low", "high", "min", "max", "cols", "columns", "headers")
    private val APART = Regex("\\s*[;\\n|]\\s*|,\\s+")

    /** A list that was sent as text, `"[1, 2]"` or `"Jan, Feb"`. */
    private fun unpacked(k: String, e: JsonElement): JsonElement {
        if (k !in LISTS) return e
        if (e is JsonArray) return if (e.isNotEmpty() && e.all { it is JsonPrimitive && it.isString && it.content.trimStart().startsWith("{") }) JsonArray(e.map { unpacked(k, it) }) else e
        val s = (e as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim() ?: return e
        if (s.startsWith("[") || s.startsWith("{")) return runCatching { Json.parseToJsonElement(s) }.getOrNull() ?: e
        val l = s.split(APART).takeIf { it.size > 1 } ?: s.split(',')
        return if (l.size > 1) JsonArray(l.map { JsonPrimitive(it.trim()) }) else e
    }
    /** `{"Jan": 82.4, "Feb": 81.9}` as names and numbers. */
    private fun named(e: JsonElement?): Pair<JsonArray, JsonArray>? = (e as? JsonObject)?.takeIf { it.size > 1 && it.values.all(::isNum) }?.let { m -> JsonArray(m.keys.map(::JsonPrimitive)) to JsonArray(m.values.toList()) }

    /** The same data with every list in `x` and `series`, where it was written in another of the clear ways. */
    private fun plain(given: JsonObject): JsonObject {
        val all = given.mapValues { (k, v) -> unpacked(k, v) }
        // A model that fills in every field leaves the ones it does not need empty.
        val o = LinkedHashMap(all.filterValues { it !is JsonNull && (it as? JsonArray)?.isEmpty() != true })
        for (k in listOf("series", "data", "values", "y", "points")) named(o[k])?.let { (x, y) -> o.remove(k); o.putIfAbsent("x", x); o["series"] = JsonArray(listOf(buildJsonObject { put("y", y) })) }
        o["points"]?.let { p -> o.remove("points"); o.putIfAbsent("rows", p) }
        val s = o["series"] as? JsonArray
        // Only the names of the series are in it, and the numbers stand in y.
        if (s != null && s.all { it is JsonPrimitive && !isNum(it) }) {
            val y = (o["y"] ?: o["values"]) as? JsonArray
            if (y != null) { val lines = if (y.all { it is JsonArray }) y.toList() else listOf(y); o["series"] = JsonArray(lines.mapIndexed { i, l -> buildJsonObject { s.getOrNull(i)?.let { put("name", it) }; put("y", l) } }) }
        }
        val each = (o["series"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty().map { e -> JsonObject(e.mapValues { (k, v) -> unpacked(k, v) }).let { m -> named(m["y"] ?: m["data"] ?: m["values"])?.let { (x, y) -> JsonObject(m - "data" - "values" + mapOf("x" to x, "y" to y)) } ?: m } }
        if (each.isEmpty() || each.size != (o["series"] as JsonArray).size) return JsonObject(o)
        fun ys(e: JsonObject) = e.a("y", "values", "data", "points")
        if (each.all { ys(it) == null }) { o.remove("series"); o["rows"] = JsonArray(each); return JsonObject(o) }
        // One series for each name, with one number in it.
        if (each.size > 1 && each.all { ys(it)?.size == 1 && isNum(ys(it)!![0]) && it.s("name", "label").isNotBlank() } && ((o["x"] ?: o["labels"]) as? JsonArray)?.size.let { it == null || it == 1 }) {
            o.remove("labels"); o["x"] = JsonArray(each.map { JsonPrimitive(it.s("name", "label")) }); o["series"] = JsonArray(each.map { ys(it)!![0] }); return JsonObject(o)
        }
        val own = each.map { e -> e.a("x", "labels")?.takeIf { it.size == ys(e)?.size } }
        if (o["x"] == null && o["labels"] == null && own.any { it != null }) {
            val x = own.filterNotNull().flatten().distinctBy(::word).let { l -> if (l.all { isNum(it) }) l.sortedBy { ChartNumbers.one(word(it)) } else l }
            o["x"] = JsonArray(x)
            o["series"] = JsonArray(each.mapIndexed { i, e -> own[i]?.let { l -> val at = l.map(::word); JsonObject(mapOf("name" to JsonPrimitive(e.s("name", "label")), "y" to JsonArray(x.map { n -> ys(e)!!.getOrNull(at.indexOf(word(n))) ?: JsonNull }))) } ?: e })
        } else o["series"] = JsonArray(each.map { e -> e.a("points")?.let { JsonObject(e - "points" + ("y" to it)) } ?: e })
        return JsonObject(o)
    }

    /** [clean] cuts and cleans one label. Null when there are no numbers to draw. */
    fun read(given: JsonObject, kind: String?, clean: (String, Int) -> String): Raw? {
        val src = plain((given["data"] as? JsonObject)?.takeIf { named(it) == null }?.let { JsonObject(given + it) } ?: given)
        var x: List<JsonElement?> = src.a("x").orEmpty()
        val labels = src.a("labels", "names", "categories").orEmpty()
        var parts = mutableListOf<Part>()
        var range = false

        fun pairs(name: String, l: JsonArray) {
            // [[10, 20], [12, 30]] is from and to, or a name and its number.
            val first = l.map { e -> (e as? JsonArray)?.getOrNull(0) ?: (e as? JsonObject)?.let { it["low"] ?: it["min"] ?: it["from"] ?: it["x"] } }
            val second = l.map { e -> (e as? JsonArray)?.getOrNull(1) ?: (e as? JsonObject)?.let { it["high"] ?: it["max"] ?: it["to"] ?: it["y"] } }
            val hasX = l.any { (it as? JsonObject)?.containsKey("x") == true }
            if (!hasX && (kind == "range" || x.isNotEmpty() || labels.isNotEmpty()) && first.all(::isNum)) { parts += Part("", first); parts += Part("", second); range = true }
            else { if (x.isEmpty()) x = first; parts += Part(name, second) }
        }
        fun add(name: String, l: JsonArray) { if (l.any { it is JsonArray || it is JsonObject }) pairs(name, l) else parts += Part(name, l) }
        /** One object or one array for each name: the first words are the name, every column of numbers is a series. */
        fun rows(l: JsonArray) {
            if (l.all { it is JsonPrimitive }) { parts += Part("", l); return }
            val cols = src.a("cols", "columns", "headers")?.map(::word)
            val table: List<Pair<List<String>, List<JsonElement?>>> = l.mapNotNull { r -> when (r) {
                is JsonArray -> List(r.size) { cols?.getOrNull(it).orEmpty() } to r
                is JsonObject -> r.keys.toList() to r.values.toList()
                else -> null
            } }
            val keys = table.maxByOrNull { it.first.size }?.first.orEmpty()
            fun col(i: Int) = table.map { (k, v) -> if (l[0] is JsonObject) v.getOrNull(k.indexOf(keys[i])) else v.getOrNull(i) }
            val at = keys.indices.firstOrNull { i -> keys[i].lowercase() in setOf("x", "label", "name") } ?: keys.indices.firstOrNull { i -> col(i).none(::isNum) } ?: 0
            if (x.isEmpty() && labels.isEmpty()) x = col(at)
            val values = keys.indices.filter { i -> i != at && col(i).any(::isNum) }
            values.forEach { i -> parts += Part(if (values.size == 1 && keys[i].lowercase() in setOf("y", "value")) "" else keys[i], col(i)) }
        }

        when (val s = src["series"] ?: src["datasets"]) {
            is JsonArray -> if (s.all { it is JsonPrimitive }) parts += Part("", s) else s.forEach { e -> when (e) {
                is JsonArray -> add("", e)
                is JsonObject -> e.a("y", "values", "data")?.let { add(e.s("name", "label"), it) }
                else -> {}
            } }
            is JsonObject -> s.a("y", "values", "data")?.let { add(s.s("name", "label"), it) } ?: s.forEach { (k, v) -> (v as? JsonArray)?.let { add(k, it) } }
            else -> {
                val low = src.a("low", "min"); val high = src.a("high", "max")
                if (low != null && high != null) { parts += Part("", low); parts += Part("", high); range = true }
                else { val y = src.a("y"); if (y != null) add("", y) else src.a("rows", "values", "data", "items")?.let(::rows) }
            }
        }
        // A range with one end in the series and the other beside it.
        if (kind == "range" && parts.size == 1) listOf("low", "min", "high", "max", "y").mapNotNull { src.a(it) }.firstOrNull { it != parts[0].y && it.all(::isNum) }?.let { other ->
            fun sum(l: List<JsonElement?>) = l.sumOf { ChartNumbers.one(word(it)) ?: 0.0 }
            parts = listOf(parts[0].y, other).sortedBy(::sum).map { Part("", it) }.toMutableList(); range = true
        }
        // The numbers stand in x and the names beside them.
        if (parts.isEmpty() && labels.size == x.size && x.isNotEmpty() && x.all(::isNum)) parts += Part("", x).also { x = emptyList() }
        if (labels.isNotEmpty() && (x.isEmpty() || (labels.size == x.size && kind != "point"))) x = labels

        val max = if (kind == "line" || kind == "point") MAX_POINTS else MAX_NAMES
        val at = x.indices.filter { x[it] is JsonPrimitive && x[it] !is JsonNull }.take(max)
        if (at.size < 2 || parts.isEmpty()) return null
        val cols = parts.take(MAX_SERIES).map { p -> p to ChartNumbers.column(at.map { i -> word(p.y.getOrNull(i)) }) }
        val series = cols.map { (p, c) -> UiShow.Series(clean(p.name, 24), at.indices.map { i -> (p.y.getOrNull(at[i]) as? JsonPrimitive)?.let { e -> if (e is JsonNull) null else if (e.isString) c.values[i] else e.doubleOrNull?.takeIf { it.isFinite() } } }) }
        if (series.all { s -> s.y.all { it == null } }) return null
        return Raw(at.map { clean(word(x[it]), 40) }, series, at.all { isNum(x[it]) }, range && series.size == 2, (x.size - max).coerceAtLeast(0), cols.map { it.second.unit }.distinct().singleOrNull().orEmpty())
    }

    // ---- kind ----------------------------------------------------------------------------------

    /** Month and day names of the languages that people here write. The names come from Java, and a missing one only means bars. */
    private val calendar: Set<String> by lazy {
        (listOf(Locale.getDefault()) + listOf("en", "de", "fr", "es", "it", "nl", "pt", "pl", "sv", "da", "tr", "cs", "ru", "uk").map(Locale::forLanguageTag)).flatMap { l ->
            DateFormatSymbols.getInstance(l).let { s -> listOf(s.months, s.shortMonths, s.weekdays, s.shortWeekdays).flatMap { it.toList() } }
        }.map { it.lowercase().trim('.') }.filter { it.length > 1 }.toSet()
    }
    private val WORDS = Regex("[\\s,./-]+")
    private fun inTime(s: String) = s.any { it.isDigit() } || s.lowercase().split(WORDS).any { it in calendar }
    private val STAMP = Regex("\\d{4}|\\d{4}-\\d{1,2}(-\\d{1,2})?([T ].*)?|\\d{1,2}[./]\\d{1,2}([./]\\d{2,4})?\\.?|\\d{1,2}:\\d{2}|(Q|H|W|KW ?)\\d{1,2}( \\d{4})?|\\d{4}-?(Q|W)\\d{1,2}")
    private fun isTime(s: String) = STAMP.matches(s.trim()) || s.lowercase().split(WORDS).filter { it.isNotEmpty() }.let { l -> l.any { it in calendar } && l.all { it in calendar || it.all(Char::isDigit) } }
    /** The names have an order of their own, such as months, so they go from left to right. */
    fun ordered(x: List<String>) = x.all(::isTime) || ChartNumbers.column(x).let { c -> !c.mixed && c.values.none { it == null } && c.values.filterNotNull().let { v -> v.size > 1 && v.zipWithNext().all { (a, b) -> a < b } } }

    /** What the data allows wins over what was asked for: a line between shops or a share below zero would say something untrue. */
    fun kind(asked: String?, x: List<String>, series: List<UiShow.Series>, numericX: Boolean, range: Boolean): String {
        val ys = series.flatMap { it.y.filterNotNull() }
        val spans = series.size == 2 && series[0].y.zip(series[1].y).all { (a, b) -> a == null || b == null || a <= b }
        val best = if (range && spans) "range" else if (ordered(x) && x.size >= 4) "line" else "bar"
        return when (asked) {
            "line" -> if (numericX || x.all(::inTime)) "line" else "bar"
            "pie" -> if (series.size == 1 && ys.all { it >= 0 } && ys.sum() > 0) "pie" else "bar"
            "point" -> if (numericX) "point" else best
            "range" -> if (spans) "range" else best
            "bar" -> if (range && spans) "range" else "bar"
            else -> best
        }
    }

    // ---- a table as a chart --------------------------------------------------------------------

    /** The chart of a table in an answer, null when it has no names with numbers. [cols] and [rows] are without marks. */
    fun ofTable(cols: List<String>, rows: List<List<String>>): UiShow.Chart? {
        if (rows.size < 2 || cols.size < 2) return null
        val column = cols.indices.map { i -> ChartNumbers.column(rows.map { it.getOrElse(i) { "" } }) }
        fun numbers(i: Int) = column[i].values.count { it != null }
        fun isRank(i: Int) = column[i].values.let { v -> v.indices.all { k -> v[k] == k + 1.0 } }
        fun isNumeric(i: Int) = numbers(i) >= 2 && numbers(i) * 3 >= rows.size * 2 && !column[i].mixed && !rows.map { it.getOrElse(i) { "" } }.filter { it.isNotBlank() }.all(::isTime)
        val names = cols.indices.firstOrNull { i -> !isNumeric(i) && rows.count { it.getOrElse(i) { "" }.isNotBlank() } == rows.size && rows.map { it[i] }.distinct().size == rows.size } ?: return null
        val values = cols.indices.filter { it != names && isNumeric(it) && !isRank(it) }
        val first = values.firstOrNull { column[it].unit.isNotEmpty() || unitIn(cols[it]).isNotEmpty() } ?: values.firstOrNull() ?: return null
        fun unit(i: Int) = column[i].unit.ifEmpty { unitIn(cols[i]) }
        fun top(i: Int) = column[i].values.filterNotNull().maxOf { abs(it) }
        // Numbers of another kind or size do not go on the same axis.
        val with = listOf(first) + values.filter { it != first && unit(it) == unit(first) && unit(first).isNotEmpty() && top(it) in top(first) / 20..top(first) * 20 }
        val o = buildJsonObject {
            put("type", "chart"); put("title", if (with.size == 1) cols[first] else ""); put("unit", unit(first).take(MAX_UNIT))
            put("x", JsonArray(rows.map { JsonPrimitive(it[names]) }))
            put("series", JsonArray(with.take(MAX_SERIES).map { i -> buildJsonObject { put("name", if (with.size == 1) "" else cols[i]); put("y", JsonArray(column[i].values.map { if (it == null) JsonNull else JsonPrimitive(it) })) } }))
        }
        return (UiShow.check(o, UiShow.Trust.None) as? UiShow.Checked.Valid)?.card as? UiShow.Chart
    }
    /** The same for a table that came as a card. */
    fun ofCard(t: UiShow.Table): UiShow.Chart? = ofTable(t.cols, t.rows.map { r -> r.map { it.text } })?.let { if (t.title.isBlank()) it else it.copy(title = t.title) }
    private val HEAD_UNIT = Regex("[(\\[]([^)\\]]{1,16})[)\\]]\\s*$|([€$£%])")
    private fun unitIn(head: String) = HEAD_UNIT.find(head)?.let { m -> m.groupValues[1].ifEmpty { m.groupValues[2] } }.orEmpty()

    // ---- reading it ----------------------------------------------------------------------------

    /** The rows in the order to draw them. [by] is "value", "name" or anything else for the order they came in. */
    fun order(c: UiShow.Chart, by: String, down: Boolean, hidden: Set<Int> = emptySet()): List<Int> {
        val s = c.series.indices.firstOrNull { it !in hidden } ?: 0
        val all = c.x.indices.toList()
        return when (by) {
            "value" -> all.sortedWith(compareBy<Int> { c.series[s].y[it] == null }.thenBy { i -> (c.series[s].y[i] ?: 0.0).let { if (down) -it else it } })
            "name" -> java.text.Collator.getInstance().let { col -> all.sortedWith { a, b -> col.compare(c.x[a], c.x[b]) * if (down) -1 else 1 } }
            else -> all
        }
    }

    fun percent(c: UiShow.Chart, i: Int): Double = c.series[0].y.filterNotNull().sum().let { t -> if (t <= 0) 0.0 else (c.series[0].y[i] ?: 0.0) / t * 100 }

    /** The value at [i] in words, for the row and for a screen reader. */
    fun value(c: UiShow.Chart, i: Int, s: Int, locale: Locale = Locale.getDefault()): String {
        val d = ChartNumbers.decimals(c.series.flatMap { it.y.filterNotNull() })
        fun t(v: Double?) = v?.let { ChartNumbers.with(ChartNumbers.text(it, d, locale), c.unit) } ?: "no value"
        return when (c.kind) {
            "range" -> { val a = c.series[0].y[i]; val b = c.series[1].y[i]; if (a == null || b == null) t(a ?: b) else ChartNumbers.text(a, d, locale) + " to " + t(b) }
            "pie" -> ChartNumbers.text(percent(c, i), if (percent(c, i) in 0.0..1.0) 1 else 0, locale) + "%" + if (c.unit == "%") "" else " (${t(c.series[0].y[i])})"
            else -> t(c.series[s].y[i])
        }
    }

    /** How far a value is from the lowest one, which is what a comparison is about. Blank when there is nothing to compare. */
    fun against(c: UiShow.Chart, i: Int, s: Int, locale: Locale = Locale.getDefault()): String {
        val y = c.series[s].y; val v = y[i] ?: return ""
        if (c.kind != "bar" || y.count { it != null } < 2) return ""
        val low = y.indices.filter { y[it] != null }.minByOrNull { y[it]!! }!!
        if (y[low] == v) return "The lowest"
        val d = ChartNumbers.decimals(y.filterNotNull())
        return ChartNumbers.with(ChartNumbers.text(v - y[low]!!, d, locale), c.unit) + " more than " + c.x[low]
    }

    fun name(c: UiShow.Chart, s: Int) = c.series[s].name.ifBlank { if (c.kind == "range") listOf("From", "To")[s.coerceAtMost(1)] else if (c.series.size == 1) c.title.ifBlank { "Value" } else "Series ${s + 1}" }

    /** The table behind the chart. */
    fun table(c: UiShow.Chart): Pair<List<String>, List<List<UiShow.Cell>>> {
        val d = ChartNumbers.decimals(c.series.flatMap { it.y.filterNotNull() })
        val cols = listOf("") + c.series.indices.map { i -> (if (c.series.size == 1 && c.series[0].name.isBlank()) "Value" else name(c, i)) + if (c.unit.isBlank()) "" else " (${c.unit})" }
        return cols to c.x.indices.map { i -> listOf(UiShow.Cell(c.x[i], false)) + c.series.map { s -> UiShow.Cell(s.y[i]?.let { ChartNumbers.text(it, d) }.orEmpty(), true) } }
    }

    /** The same as Markdown, for a chat that leaves the app. */
    fun markdown(c: UiShow.Chart): String {
        val (cols, rows) = table(c)
        fun line(l: List<String>) = "| " + l.joinToString(" | ") { it.replace("|", "\\|") } + " |"
        return (if (c.title.isBlank()) "" else "${c.title}\n\n") + line(cols) + "\n|---|" + "---:|".repeat(cols.size - 1) + "\n" + rows.joinToString("\n") { r -> line(r.map { it.text }) }
    }
}
