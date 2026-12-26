package app.caboose.folders

import java.time.LocalDate

/**
 * What the opening hours that a page gives, copied word by word, say of one day. Pure, and strict: a word that it does not know makes the day
 * unknown, since a guess would send the person to a closed door. The iPhone app has the same rules, and both read day-maker.json.
 */
object OpenHours {
    /** [spans] are the minutes of the day, and one past midnight ends after 1440. [last]: nobody gets in after it. */
    data class Day(val known: Boolean, val spans: List<IntRange> = emptyList(), val last: Int? = null, /** Where the day is not [known]: the first and the last minute that the words speak of at all. */ val about: IntRange? = null, /** Where the day is not [known]: the words name this weekday next to "closed". */ val shuts: Boolean = false) {
        val closed get() = known && spans.isEmpty()
        /** Nobody is sent there on this day, unless they said the place themselves. */
        val away get() = closed || shuts
        /** "10:00 to 16:00". Blank when it is closed or not known. */
        val words get() = spans.joinToString(" and ") { if (it.first == 0 && it.last == DAY) "all day" else "${TripStops.clock(it.first)} to ${TripStops.clock(it.last % DAY)}" }
        /** True when one can come at [at] and stay for [stay] minutes. */
        fun holds(at: Int, stay: Int) = if (!known) about == null || at >= about.first && at + stay <= about.last else spans.any { at >= it.first && at + stay <= it.last } && (last == null || at <= last)
        /** The first minute from [at] at which one can come and stay for [stay] minutes. Null when there is none. */
        fun first(at: Int, stay: Int): Int? = (if (known) spans else listOfNotNull(about).ifEmpty { return at }).firstOrNull { at + stay <= it.last && it.first + stay <= it.last }?.let { maxOf(at, it.first) }
    }

    private const val DAY = 24 * 60
    private const val HOLIDAY = 8
    /** The days in English, German, French, Spanish, Italian, Portuguese, Dutch and the languages of the north, as pages write them. 8 is a holiday, whose hours count on one only. */
    private val days: Map<String, Int> = listOf(
        "mo mon monday mondays montag montags lundi lun lunes lunedì lunedi segunda segunda-feira maandag ma man mandag mandage mandager måndag måndagar",
        "tu tue tues tuesday tuesdays di die dienstag dienstags mardi mar martes martedì martedi terça terça-feira dinsdag tir tirsdag tirsdage tirsdager tis tisdag tisdagar",
        "we wed weds wednesday wednesdays mi mit mittwoch mittwochs mercredi mer miércoles miercoles mié mercoledì mercoledi quarta quarta-feira woensdag wo ons onsdag onsdage onsdager onsdagar",
        "th thu thur thurs thursday thursdays do don donnerstag donnerstags jeudi jeu jueves jue giovedì giovedi gio quinta quinta-feira donderdag tor torsdag torsdage torsdager tors torsdagar",
        "fr fri friday fridays fre freitag freitags vendredi ven viernes vie venerdì venerdi sexta sexta-feira vrijdag vr fredag fredage fredager fredagar",
        "sa sat saturday saturdays sam samstag samstags sonnabend samedi sábado sabado sáb sabato sab zaterdag za lør lørdag lørdage lørdager lör lördag lördagar",
        "su sun sunday sundays so son sonntag sonntags dimanche dim domingo dom domenica zondag zo søn søndag søndage søndager sön söndag söndagar",
    ).flatMapIndexed { i, l -> l.split(' ').map { it to i + 1 } }.toMap() + listOf("holiday", "holidays", "feiertag", "feiertage", "feiertags", "feiertagen", "fériés", "festivos", "festivi", "feestdagen", "helligdage", "helligdager", "helgdagar", "ph").associateWith { HOLIDAY }
    private val months: Map<String, Int> = listOf(
        "jan january januar janvier enero gennaio janeiro januari", "feb february februar février febrero febbraio fevereiro februari", "march mars märz maerz marzo março maart marts", "apr april avril abril aprile",
        "may mai mayo maggio maio mei maj", "jun june juni juin junio giugno junho", "jul july juli juillet julio luglio julho", "aug august août agosto augustus augusti",
        "sep sept september septembre septiembre settembre setembro", "oct october oktober octobre octubre ottobre outubro okt", "nov november novembre noviembre novembro", "dec december dezember décembre diciembre dicembre dezembro dez desember",
    ).flatMapIndexed { i, l -> l.split(' ').map { it to i + 1 } }.toMap()
    private val every = setOf("daily", "everyday", "täglich", "dagelijks", "dagligen", "daglig", "dagligt", "diariamente", "quotidien", "giornalmente", "tutti", "todos", "tous", "alle", "every", "all")
    private val shut = setOf("closed", "geschlossen", "ruhetag", "fermé", "ferme", "cerrado", "chiuso", "fechado", "encerrado", "gesloten", "lukket", "stengt", "stängt")
    /** Words that change nothing. "Every" and "all" are here for "every day": the day word is what counts. */
    private val plain = setOf("year", "round", "then", "das", "da", "die", "der", "dos", "open", "opening", "hours", "hour", "times", "time", "uhr", "h", "from", "von", "and", "und", "et", "y", "e", "en", "og", "och", "the", "on", "at", "am", "de", "del", "du", "le", "les", "les", "los", "las", "il", "la", "lo", "geöffnet", "öffnungszeiten", "ouvert", "abierto", "aperto", "aberto", "geopend", "åben", "åpent", "åpen", "öppet", "openingstijden", "åbningstider", "åpningstider", "öppettider", "horaires", "horario", "orari", "horário", "day", "days", "tage", "tag", "jours", "jour", "los", "días", "dias", "giorni", "i", "dage", "dager", "dagar", "public", "bank", "an", "in", "kl", "klokken", "klokka", "week", "o'clock", "clock", "im", "season")
    private val to = setOf("to", "bis", "till", "until", "through", "à", "au", "a", "al", "às", "ao", "tot", "til", "t/m", "till", "og")
    private val entry = Regex("(?i)(last (entry|admission|entrance)|letzter einlass|dernière entrée|última entrada|ultimo ingresso|laatste toegang|siste adgang|sidste adgang|sista insläpp)( is| at| um| à| a las| alle| kl\\.?|:)*\\s*(\\d{1,2})([:.h](\\d{2}))?\\s*(am|pm)?(?![\\p{L}\\d])(?!\\s*(min|hour|stunde|uur|time))")
    private val token = Regex("(?i)(\\d{4})(?!\\d)|(\\d{1,2})\\s?[:.h]\\s?(\\d{2})(?!\\d)\\s*(a\\.?m\\.?|p\\.?m\\.?)?(?:h|uhr)?(?!\\p{L})|(\\d{1,2})\\s*(a\\.?m\\.?|p\\.?m\\.?)(?!\\p{L})|(\\d{1,2})(?!\\d)|([-–—‑])|([,;&/|\\n()+•])|(\\p{L}[\\p{L}'’/]*(?:-feira)?)|\\S")

    private val always = Regex("(?i)(?<![\\p{L}\\d])(24\\s?h?\\s?/\\s?24|24\\s?/\\s?7|24[\\s-]?(hours|hrs)( a day)?|24\\s?h)(?![\\p{L}\\d])")
    private val except = Regex("(?i)[,;(]?\\s*(?:except|excluding|außer|sauf|excepto|salvo|eccetto)\\s+([^\\n.;)]*)\\)?")
    private val slash = Regex("(?<=\\p{L}{2})/(?=\\p{L}{2})")
    private val holy = Regex("(?i)(holy days|bank holidays|dias santos|jours fériés|días festivos)")

    /** Whether [on] is one of the days that [text] names, as in "24 to 26 December and 1 January". Null where it says anything else. */
    private fun out(text: String, on: LocalDate): Boolean? {
        val l = Regex("\\p{L}+|\\d+|[-–—]").findAll(text.lowercase()).map { it.value }.toList(); var hit = false; var i = 0
        while (i < l.size) {
            val a = l[i].toIntOrNull()
            if (a == null) { if (l[i] !in plain) return null; i++; continue }
            val dash = l.getOrNull(i + 1).let { it in to || it == "-" || it == "–" || it == "—" }; val z = if (dash) l.getOrNull(i + 2)?.toIntOrNull() ?: return null else a
            val m = months[l.getOrNull(if (dash) i + 3 else i + 1)] ?: return null
            hit = hit || on.monthValue == m && on.dayOfMonth in a..z; i += if (dash) 4 else 2
        }
        return hit.takeIf { l.isNotEmpty() }
    }

    private class Group(val from: Int?, val till: Int?, /** Empty: every day. */ val days: Set<Int>, val spans: List<IntRange>, val shut: Boolean, /** The words name holidays, and [only] them. */ val holy: Boolean = false, val only: Boolean = false)
    private sealed interface T { data class Clock(val h: Int, val m: Int, val half: Char?, val bare: Boolean) : T; data class Name(val day: Int) : T; data class Month(val m: Int) : T; data object Dash : T; data object Break : T; data object Every : T; data object Shut : T }

    /** True for a word that says nothing of whose hours they are, such as "opening" or a day. Without accents, as [DayFinder.flat] gives it. */
    fun plain(word: String) = word in bare
    private val bare by lazy { (plain + days.keys + months.keys + every + to).map(DayFinder::flat).toSet() }

    /** The number of the weekday [name], from Monday. */
    fun weekday(name: String): Int? = days[name.lowercase()]?.takeIf { it <= 7 }

    /** True when [text] says what is on holidays. */
    fun holidays(text: String) = Regex("\\p{L}+").findAll(holy.replace(text, "holidays").lowercase()).any { days[it.value] == HOLIDAY }

    private val since = Regex("(?i)(?<!\\p{L})(from|ab|desde|dalle|vanaf|fra|från|dès)\\s*$")
    /** The times that [text] speaks of, whatever its other words say. Nobody comes before the first opening or after the last closing. */
    private fun about(text: String): IntRange? {
        val l = token.findAll(always.replace(text, "0:00-24:00")).toList(); val spans = ArrayList<IntRange>(); val starts = ArrayList<Int>()
        fun clock(m: MatchResult?): T.Clock? = m?.groupValues?.let { g -> if (g[2].isNotEmpty()) T.Clock(g[2].toInt(), g[3].toInt(), g[4].firstOrNull()?.lowercaseChar(), false) else if (g[5].isNotEmpty()) T.Clock(g[5].toInt(), 0, g[6].first().lowercaseChar(), false) else if (g[7].isNotEmpty()) T.Clock(g[7].toInt(), 0, null, true) else null }
        for ((i, m) in l.withIndex()) {
            val a = clock(m) ?: continue; val b = if (l.getOrNull(i + 1)?.let { it.groupValues[8].isNotEmpty() || it.value.lowercase() in to } == true) clock(l.getOrNull(i + 2)) else null
            // "24 - 26 December" are days.
            if (b != null) { if (!(b.bare && l.getOrNull(i + 3)?.value?.lowercase() in months)) { val s = span(a, b); if (s != null) spans += s else if (!a.bare) full(a, a.half)?.let { starts += it } } }
            else if (since.containsMatchIn(text.take(m.range.first.coerceAtMost(text.length)))) full(a, a.half)?.let { starts += it }
        }
        val first = (spans.map { it.first } + starts).minOrNull() ?: return null
        return first..if (starts.isEmpty()) spans.maxOf { it.last } else 2 * DAY
    }

    /** What [text] says of [on]. [holiday]: it is a holiday there, so what the words say of holidays counts. */
    fun of(text: String, on: LocalDate, holiday: Boolean = false): Day {
        if (text.isBlank() || text.length > 1_000) return Day(false)
        return read(text, on, holiday).let { if (it.known) it else it.copy(about = about(text), shuts = shuts(text, on.dayOfWeek.value)) }
    }
    private val sentence = Regex("(?<!\\d)\\.|\\.(?!\\d)|[;|\\n]"); private val piece = Regex("\\p{L}+|\\d+|[-–—]"); private val never = setOf("not", "never", "no", "nicht", "nie", "pas", "jamais", "non", "mai", "nunca", "niet", "nooit", "ikke", "aldri", "aldrig", "inte")
    /** True when a sentence of [text] names the weekday [day] next to "closed", whatever its other words say: "Closed Mon & Tue for cleaning". The days that stand with a time are open. */
    private fun shuts(text: String, day: Int): Boolean = text.split(sentence).any { s ->
        val l = piece.findAll(s.lowercase()).map { it.value }.toList(); val k = l.indexOfFirst { it in shut }; if (k < 0 || l.any { it in never }) return@any false
        fun time(w: String) = w[0].isDigit()
        fun week(w: String?) = days[w]?.takeIf { it <= 7 }
        fun named(p: List<String>): List<Set<Int>> {
            val out = ArrayList<Set<Int>>(); var i = 0
            while (i < p.size) {
                val a = week(p[i++]) ?: continue; val b = if (p.getOrNull(i).let { it in to || it == "-" || it == "–" || it == "—" }) week(p.getOrNull(i + 1)) else null
                val g = HashSet<Int>(); var d: Int = a; while (true) { g += d; if (b == null || d == b) break; d = d % 7 + 1 }
                out += g; if (b != null) i += 2
            }
            return out
        }
        val before = named(l.take(k).takeLastWhile { !time(it) }); val after = l.drop(k + 1).takeWhile { !time(it) }
        val then = named(after); val timed = after.size < l.size - k - 1
        // "Tue closed 12-13" is an hour of the day, not the day.
        (if (before.isEmpty()) (if (timed) then.dropLast(1) else then) else if (timed && then.isEmpty()) emptyList() else before).any { day in it }
    }
    private fun read(text: String, on: LocalDate, holiday: Boolean): Day {
        val no = Day(false)
        var last: Int? = null; var off = false; var odd = false
        val usual = except.replace(text) { m -> out(m.groupValues[1], on).let { if (it == null) odd = true else off = off || it }; "" }
        if (odd) return no; if (off) return Day(true)
        val rest = entry.replace(always.replace(usual, "0:00-24:00").replace(holy, "holidays").replace(slash, ", ")) { m -> val h = m.groupValues[4].toInt() + if (m.groupValues[7].equals("pm", true) && m.groupValues[4].toInt() < 12) 12 else 0; last = h * 60 + (m.groupValues[6].toIntOrNull() ?: 0); "\n" }
        val l = ArrayList<T>(); /** Where a new sentence or line begins. */ val stops = HashSet<Int>()
        for (m in token.findAll(rest)) {
            val g = m.groupValues; val w = g[10].lowercase().trimEnd('\'', '’')
            when {
                g[1].isNotEmpty() -> if (g[1].toInt() != on.year) return no
                g[2].isNotEmpty() -> l += T.Clock(g[2].toInt(), g[3].toInt(), g[4].firstOrNull()?.lowercaseChar(), false)
                g[5].isNotEmpty() -> l += T.Clock(g[5].toInt(), 0, g[6].first().lowercaseChar(), false)
                g[7].isNotEmpty() -> l += T.Clock(g[7].toInt(), 0, null, true)
                g[8].isNotEmpty() -> l += T.Dash
                g[9].isNotEmpty() -> { if (m.value in setOf("\n", "|", ";")) stops += l.size + 1; l += T.Break }
                w in shut -> l += T.Shut
                w in days -> l += T.Name(days.getValue(w))
                // The short name for a small screen stands behind the long one: "SundaySun".
                twice(w) != null -> l += T.Name(twice(w)!!)
                w in months -> l += T.Month(months.getValue(w))
                w in to -> l += T.Dash
                w in every -> l += T.Every
                w in plain -> {}
                m.value == ":" -> {}
                m.value == "." -> stops += l.size
                else -> return no
            }
        }
        val all = read(l, stops) ?: return no
        // On a holiday its own hours count. Words that say nothing of holidays leave the usual ones, and the card says that they can differ.
        val feast = holiday && all.any { it.holy }; val groups = all.filter { if (feast) it.holy else !it.only }; if (groups.isEmpty()) return no
        // Hours for a part of the year count before those that name none.
        val now = on.monthValue * 100 + on.dayOfMonth; val named = groups.filter { it.from != null }
        fun inside(g: Group) = if (g.from!! <= g.till!!) now in g.from..g.till else now >= g.from || now <= g.till
        val season = named.filter(::inside).ifEmpty { groups.filter { it.from == null } }
        // Out of the one season it is closed. Hours of several that leave the day out were cut short.
        if (season.isEmpty()) return if (named.distinctBy { it.from to it.till }.size == 1) Day(true) else no
        val day = on.dayOfWeek.value; val exact = season.filter { day in it.days }; val mine = if (feast) season else exact.ifEmpty { season.filter { it.days.isEmpty() } }
        if (mine.any { it.shut } && mine.any { !it.shut }) return no
        // A day that the hours leave out is closed, but only where they name days at all.
        return Day(true, mine.flatMap { it.spans }.distinct().sortedBy { it.first }, last.takeIf { mine.isNotEmpty() && mine.none { it.shut } })
    }

    private fun read(l: List<T>, stops: Set<Int>): List<Group>? {
        val out = ArrayList<Group>(); var from: Int? = null; var till: Int? = null
        var days = LinkedHashSet<Int>(); var all = false; val spans = ArrayList<IntRange>(); var shut = false; var early = false; var span = emptySet<Int>()
        fun end(): Boolean {
            if (spans.isEmpty() && !shut) return days.isEmpty() && !all
            if (spans.isNotEmpty() && shut) return false
            val named = days - HOLIDAY
            out += Group(from, till, named, spans.toList(), shut, HOLIDAY in days, named.isEmpty() && days.isNotEmpty())
            days = LinkedHashSet(); all = false; spans.clear(); shut = false; early = false
            return true
        }
        var i = 0
        while (i < l.size) {
            when (val t = l[i]) {
                is T.Name -> {
                    // "Closed Mon & Tue. Wed-Sun 10-17": the times belong to the sentence that they stand in.
                    val goes = shut && early && days.isNotEmpty() && i in stops && run { var j = i; while (j < l.size && l[j] !is T.Clock && (j == i || j !in stops) && (l[j] is T.Name || l[j] == T.Dash || l[j] == T.Break)) j++; l.getOrNull(j) is T.Clock }
                    if (spans.isNotEmpty() || shut && !early || goes) { if (!end()) return null }
                    span = emptySet()
                    val b = (l.getOrNull(i + 2) as? T.Name)?.takeIf { l[i + 1] == T.Dash }
                    if (b != null && t.day <= 7 && b.day <= 7) { val g = LinkedHashSet<Int>(); var d = t.day; while (true) { g += d; if (d == b.day) break; d = d % 7 + 1 }; days += g; span = g; i += 2 } else days += t.day
                }
                T.Every -> { if (spans.isNotEmpty() || shut) { if (!end()) return null }; all = true }
                T.Shut -> { if (spans.isNotEmpty()) { if (!end()) return null }; if (days.isEmpty() && !all) early = true; shut = true }
                is T.Month -> {
                    if (spans.isNotEmpty() || shut) { if (!end()) return null }
                    if (days.isNotEmpty() || all) return null
                    // "May to September", "1 May - 30 September" and "May 1 - September 30".
                    val before = (l.getOrNull(i - 1) as? T.Clock)?.takeIf { it.bare }?.h
                    var j = i + 1; var a = before; if (a == null) (l.getOrNull(j) as? T.Clock)?.takeIf { it.bare && l.getOrNull(j + 1) == T.Dash && (l.getOrNull(j + 2) is T.Month) }?.let { a = it.h; j++ }
                    if (l.getOrNull(j) == T.Dash) {
                        var k = j + 1; val d = (l.getOrNull(k) as? T.Clock)?.takeIf { it.bare && l.getOrNull(k + 1) is T.Month }?.h; if (d != null) k++
                        val m = l.getOrNull(k) as? T.Month ?: return null; var z = d; k++
                        if (z == null && a != null) (l.getOrNull(k) as? T.Clock)?.takeIf { it.bare && l.getOrNull(k + 1) != T.Dash }?.let { z = it.h; k++ }
                        from = t.m * 100 + (a ?: 1); till = m.m * 100 + (z ?: 31); i = k - 1
                    } else { if (a != null) return null; from = t.m * 100 + 1; till = t.m * 100 + 31 }
                }
                is T.Clock -> {
                    val next = l.getOrNull(i + 1)
                    if (t.bare && next is T.Month) { i++; continue }
                    val b = l.getOrNull(i + 2) as? T.Clock; if (next != T.Dash || b == null) return null
                    // "Closed Mon & Tue, Wed-Sun 10-17": the last days, from one to another, are those of the times.
                    if (shut && early && span.isNotEmpty() && (days - span).isNotEmpty()) { val open = span; days = LinkedHashSet(days - span); if (!end()) return null; days = LinkedHashSet(open) }
                    if (shut) { if (early || days.isEmpty()) return null; if (!end()) return null }
                    spans += span(t, b) ?: return null; i += 2
                }
                // "Mon - 10:00-17:00" has a dash that joins nothing.
                T.Dash, T.Break -> {}
            }
            i++
        }
        return if (end() && out.isNotEmpty()) out else null
    }

    private fun twice(w: String): Int? = (3 until w.length - 1).firstNotNullOfOrNull { n -> days[w.take(n)]?.takeIf { it == days[w.drop(n)] } }
    private fun full(c: T.Clock, half: Char?): Int? { if (c.m > 59 || c.h > 24 || half != null && c.h !in 1..12) return null; val h = if (half == null) c.h else c.h % 12 + if (half == 'p') 12 else 0; return h * 60 + c.m }
    private fun span(a: T.Clock, b: T.Clock): IntRange? {
        val z = full(b, b.half) ?: return null
        val s = if (a.half != null || b.half == null) full(a, a.half) ?: return null else {
            // "1-5 pm" begins after noon, "10-5 pm" before it.
            val same = full(a, b.half) ?: return null; if (same < z) same else full(a, if (b.half == 'p') 'a' else 'p') ?: return null
        }
        if (z > s) return s..z
        // "10-5" can be a day shop or a bar.
        return if (s != z && (a.half != null || !a.bare && !b.bare || s >= 15 * 60) && z <= 6 * 60) s..z + DAY else null
    }
}
