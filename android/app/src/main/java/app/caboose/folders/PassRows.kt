package app.caboose.folders

import java.time.LocalTime

/**
 * A pass often prints a row of labels and the values in the row below: "DEPARTURE BOARDING ARRIVAL" over "14:10 13:30 15:25". Here each value
 * gets its label back. A row that does not say clearly which value belongs to which label gives nothing, so what a model read of it stays a question.
 */
object PassRows {
    private enum class Kind(val word: String, val timed: Boolean = true) {
        DEPART("DEPARTURE"), BOARD("BOARDING"), CLOSE("GATE CLOSES"), ARRIVE("ARRIVAL"), GATE("GATE", false), SEAT("SEAT", false), TERMINAL("TERMINAL", false), OTHER("", false)
    }
    /** What a pass says of its times. Blank ones are null. */
    class Told(val leaves: LocalTime, val boards: LocalTime?, val closes: LocalTime?, val lands: LocalTime?) {
        /** True when [t] is one of its other times. */
        fun other(t: LocalTime) = t != leaves && (t == boards || t == closes || t == lands)
    }

    private val departs = setOf("departure", "departs", "depart", "dep", "abflug", "abfahrt", "vertrek", "partenza", "partida", "salida", "avgang", "afgang")
    private val arrives = setOf("arrival", "arrives", "arrive", "arr", "arrivee", "ankunft", "landung", "aankomst", "arrivo", "llegada", "chegada", "ankomst")
    private val boards = setOf("boarding", "einstieg", "einsteigen", "embarque", "embarquement", "imbarco", "instappen", "ombordstigning")
    private val closes = setOf("closes", "closing", "closed", "schliesst")
    private val gates = setOf("gate", "flugsteig", "porte", "puerta", "uscita", "utgang")
    private val seats = setOf("seat", "sitz", "sitzplatz", "platz", "siege", "asiento", "posto", "stoel", "plass")
    private val terminals = setOf("terminal")
    /** They say what kind of time the label before them has. */
    private val times = setOf("time", "uhrzeit", "zeit", "hora", "heure", "ora", "tijd", "tid")
    private val fillers = setOf("local", "scheduled", "est", "estimated", "planned")
    /** After "boarding" they make it a column that has no time. */
    private val groups = setOf("group", "zone", "pass", "card", "gruppe", "groupe", "grupo", "gruppo")
    private val others = setOf("flight", "date", "class", "cabin", "from", "to", "sequence", "seq", "booking", "reference", "ref", "pnr", "name", "passenger", "status", "number", "no", "nr",
        "flug", "datum", "klasse", "von", "nach", "vol", "vuelo", "volo", "fecha", "data", "classe", "clase", "row", "ticket")

    private val word = Regex("\\p{L}+")
    private fun words(line: String) = word.findAll(line).map { PlanCheck.plainWord(it.value).replace("ß", "ss") }.toList()
    /** The labels of a row that has nothing else, or null. */
    private fun labels(line: String): List<Kind>? {
        if (line.any(Char::isDigit)) return null
        val out = ArrayList<Kind>(); var named = false
        for (m in word.findAll(line)) {
            val w = PlanCheck.plainWord(m.value).replace("ß", "ss"); val last = out.lastOrNull()
            when (w) {
                in departs -> Kind.DEPART; in arrives -> Kind.ARRIVE; in boards -> Kind.BOARD; in gates -> Kind.GATE; in seats -> Kind.SEAT; in terminals -> Kind.TERMINAL
                in closes -> { if (last != Kind.GATE && last != Kind.BOARD) return null; out[out.lastIndex] = Kind.CLOSE; null }
                in groups -> if (last == Kind.BOARD) { out[out.lastIndex] = Kind.OTHER; null } else Kind.OTHER
                in fillers -> null
                // A time that no label explains could be any.
                in times -> { if (last?.timed == true || named && last == null) null else return null }
                in others -> Kind.OTHER
                else -> return null
            }?.let { if (it != last || it == Kind.OTHER) out += it }
            named = true
        }
        return out.ifEmpty { null }
    }

    private val shape = Regex("\\p{L}{0,2}\\d{1,3}\\p{L}?")
    /** The rows of [text] with each value behind its label, as "DEPARTURE 14:10". */
    fun lines(text: String): List<String> = read(text).map { (k, v) -> "${k.word} $v" }

    /** True when [line] has times and nothing else, so it can go on with the row above it. */
    private fun bare(line: String): Boolean {
        val chars = line.toCharArray(); for ((_, r) in PlanCheck.timesIn(line)) for (n in r) chars[n] = ' '
        return words(String(chars)).all { it == "uhr" || it in fillers }
    }

    /** The values of [row], where a day and a time are one each. A time is "#". */
    private fun values(row: String): List<String> {
        val chars = row.toCharArray(); fun hide(r: IntRange, c: Char) { for (n in r) if (n in chars.indices) chars[n] = if (n == r.first) c else '\u0000' }
        for (d in FolderDates.find(row)) hide(d.at, '~')
        for ((_, r) in PlanCheck.timesIn(row)) hide(r.first..r.last { !row[it].isWhitespace() }, '#')
        return String(chars).replace("\u0000", "").split(Regex("\\s+")).filter { it.isNotEmpty() }
    }

    /** True when no column of [labels] can be empty in [row]: a seat like 12:30 would else be the time of an empty one. */
    private fun full(labels: List<Kind>, row: String): Boolean {
        if (labels.all { it.timed }) return bare(row)
        val v = values(row); return v.size >= labels.size && (!labels.first().timed || v.first().startsWith("#")) && (!labels.last().timed || v.last().startsWith("#"))
    }

    /** True when the times can be those of one flight: boarding and the end of it are shortly before the departure. */
    private fun fits(l: List<Pair<Kind, LocalTime>>): Boolean {
        fun one(k: Kind) = l.filter { it.first == k }.map { it.second }.distinct().singleOrNull()
        val leaves = one(Kind.DEPART); val boards = one(Kind.BOARD); val closes = one(Kind.CLOSE)
        return (leaves == null || boards == null || PlanCheck.soon(boards, leaves)) && (leaves == null || closes == null || PlanCheck.soon(closes, leaves)) && (boards == null || closes == null || PlanCheck.soon(boards, closes))
    }

    /** A model that reads a picture can write its rows as a table with bars. */
    private fun split(text: String) = text.lines().map { it.replace('|', ' ').replace('*', ' ').trim() }.filter { it.any(Char::isLetterOrDigit) }

    private fun read(text: String): List<Pair<Kind, String>> {
        val rows = split(text); val out = ArrayList<Pair<Kind, String>>(); var i = 0; val halves = PlanCheck.halves(text)
        while (i < rows.size) {
            val first = labels(rows[i]); if (first == null) { i++; continue }
            // Labels can stand one below the other, and a second language can say them again.
            val heads = arrayListOf(first); var next = i + 1
            while (next < rows.size) { val l = labels(rows[next]) ?: break; if (l != heads.last()) heads += l; next++ }
            for ((n, l) in heads.withIndex()) if (n == heads.lastIndex) codes(l, rows.getOrNull(next), out)
            val columns = heads.dropWhile { l -> l.none { it.timed } }.flatten(); val want = columns.filter { it.timed }
            if (want.isNotEmpty() && !halves) {
                // One row can stand between, as the towns or "local time". It is no other label: over a single time only what kind of time it is.
                var at = next; if (at < rows.size && rows[at].none(Char::isDigit) && (if (want.size > 1) !marked(rows[at]) else words(rows[at]).all { it in times || it in fillers })) at++
                while (true) {
                    val got = ArrayList<LocalTime>(); var to = at
                    while (to < rows.size && got.size < want.size) { val t = PlanCheck.timesIn(rows[to]); if (t.isEmpty() || marked(rows[to]) || !(if (to == at) full(columns, rows[to]) else bare(rows[to]))) break; got += t.map { it.first }; to++ }
                    val pairs = want.zip(got); if (got.size != want.size || !fits(pairs)) break
                    pairs.forEach { (k, t) -> out += k to "$t" }
                    at = to; if (want.size < 2) break
                }
            }
            i = next
        }
        return out
    }

    /** The gate, the seat and the terminal of [row], when it has as many values as there are [labels]. */
    private fun codes(labels: List<Kind>, row: String?, out: MutableList<Pair<Kind, String>>) {
        if (row == null || labels.none { !it.timed && it != Kind.OTHER }) return
        val values = values(row); if (values.size != labels.size) return
        labels.zip(values).forEach { (k, v) -> if (!k.timed && k != Kind.OTHER && shape.matches(v)) out += k to v }
    }
    /** True when a time on [line] has a label of its own. */
    private fun marked(line: String) = words(line).any { it in departs || it in arrives || it in boards || it in closes }

    /** True when the labels of [text] have another gate, or another terminal, than [value]. */
    fun otherGate(text: String, value: String) = other(text, Kind.GATE, value)
    fun otherTerminal(text: String, value: String) = other(text, Kind.TERMINAL, value)
    private fun other(text: String, kind: Kind, value: String): Boolean {
        val l = read(text).filter { it.first == kind }.map { it.second }; fun same(a: String, b: String) = a.equals(b, true) || a.endsWith(b, true) && a.dropLast(b.length).none(Char::isDigit)
        return value.isNotEmpty() && l.isNotEmpty() && l.none { same(it, value) || same(value, it) }
    }

    /** What a pass [text] says, when it has one departure, one day and no time that nothing explains. Without columns only the time of boarding makes it a pass. */
    fun told(text: String): Told? {
        val l = read(text).filter { it.first.timed }.map { (k, v) -> k to LocalTime.parse(v) }.distinct(); val boards = PlanCheck.boarding(text)
        if (l.none { it.first == Kind.DEPART } && boards == null) return null
        val all = (l.map { it.second } + text.lines().flatMap { PlanCheck.timesIn(it) }.map { it.first }).distinct()
        val leaves = all.singleOrNull { PlanCheck.departs(text, it) } ?: return null
        if (PlanCheck.halves(text) || boards != null && !PlanCheck.soon(boards, leaves)) return null
        if (FolderDates.find(text).distinctBy { it.day to it.month }.size > 1 || unexplained(text)) return null
        return Told(leaves, boards, l.filter { it.first == Kind.CLOSE }.map { it.second }.singleOrNull(), all.singleOrNull { PlanCheck.arrives(text, it) })
    }

    /** True when [text] has a time of which it does not say what it is. */
    fun unexplained(text: String): Boolean {
        val known = read(text).filter { it.first.timed }.map { LocalTime.parse(it.second) }
        return text.lines().any { line -> PlanCheck.timesIn(line).any { (t, _) -> t !in known && !PlanCheck.departs(text, t) && !PlanCheck.boards(text, t) && !PlanCheck.arrives(text, t) && !PlanCheck.beThere(text, t) && !PlanCheck.shuts(text, t) && words(line).none { it in closes } } }
    }

    /** True when [t] stands in a row of bare times that nothing explains. Which of them is the departure is a guess, also for a model that quotes the row. */
    fun loose(text: String, t: LocalTime): Boolean {
        val rows = split(text)
        return !PlanCheck.departs(text, t) && rows.withIndex().any { (i, row) ->
            val l = PlanCheck.timesIn(row); if (l.size < 2 || l.none { it.first == t }) return@any false
            val chars = row.toCharArray(); for ((_, r) in l) for (n in r) chars[n] = ' '
            chars.none(Char::isLetter) && (l.size > 2 || i > 0 && labels(rows[i - 1])?.any { it.timed } == true)
        }
    }

    /** [e] with the line of its day as its sentence, when a model put one together from several lines of a pass. Null when that does not help. */
    fun quoted(e: FolderEntry, text: String): FolderEntry? = if (e.kind != Leg.KIND || told(text) == null) null
        else text.lines().map { it.trim() }.firstOrNull { FolderDates.find(it, text).isNotEmpty() }?.takeIf { it != e.quote && FolderCheck.find(text, it) != null }?.let { e.copy(quote = it) }

    private val seat = Regex("(?i)(?<!\\p{L})(?:${seats.joinToString("|")}|siège)\\W{1,3}0*(\\d{1,3}\\p{L})(?![\\p{L}\\p{N}])")
    /** The seats that [text] has behind a label, as "12A". */
    fun seats(text: String): List<String> = (text.lines() + lines(text)).flatMap { l -> seat.findAll(l).map { it.groupValues[1].uppercase() } }.distinct()
}
