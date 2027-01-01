package app.caboose.folders

import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * Your people as they follow from the entries of the folder, see docs/design/your-people.md. A person is an entry of the kind `person`, and all that
 * is known of them points at it with [FolderEntry.about]. The cases are in people.json, which both apps are held to. Pure.
 */
object People {
    const val NAME = "Your people"
    /** Why no mail, paper or reading goes into this folder. */
    const val ONLY = "Your people holds only what you write there."
    const val PERSON = "person"; const val DATE = "date"; const val LIKE = "like"; const val ALLERGY = "allergy"
    /** For next time, and what is open between the person and the user. */
    const val NEXT = "next"; const val OWE = "owe"
    /** The kinds that only Your people has. The rest of the app draws and reminds of none of them. */
    val KINDS = setOf(DATE, LIKE, ALLERGY, NEXT, OWE)

    /** The labels of a date. The value of a birthday is a [Birth.value]. */
    const val BIRTHDAY = "birthday"; const val ONCE = "once"; const val YEARLY = "yearly"
    /** The label of what was ticked off. Its value is the day of that. */
    const val DONE = "done"
    /** The label of a person who is off the list and out of the chats. */
    const val AWAY = "away"

    /** Coming up looks so many days ahead. */
    const val SOON = 14L
    /** So near, a day is shown with its weekday. */
    private const val NEAR = 31L
    private const val FAR = 300L
    /** From so many people on, the list has a search field. */
    const val MANY = 8
    private const val OLDEST = 130
    private const val AGE = "age:"
    private const val BORN = "Born today"

    /** One line: what it is, more about it, and where it is from. [id] is the entry that a tap opens. */
    data class Row(val id: Long, val title: String, val line: String = "", val extra: String = "")
    /** A part of a page under its heading. With [ticks] each row has a box to tick off. */
    data class Part(val head: String, val rows: List<Row>, val ticks: Boolean = false)
    data class Page(val role: String, val moment: Row?, val parts: List<Part>)
    /** Something that comes, or that is late. */
    private class Moment(val day: LocalDate, val line: String, val row: Row)

    // Birthdays and ages

    /** [value] is a day as 1950-06-14, --06-14, 2021-05 or 2021, or an age as age:5. [echo] says what was understood. */
    data class Birth(val value: String, val echo: String)

    private val MONTHS = listOf("january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december")
    private fun month(w: String): Int? = w.lowercase().takeIf { it.length >= 3 }?.let { p -> MONTHS.indexOfFirst { it.startsWith(p) }.takeIf { it >= 0 }?.plus(1) }

    /** What the person typed as a birthday or an age, or null when it is neither. [monthFirst]: the region writes 6/14/2019. */
    fun birth(text: String, today: LocalDate, monthFirst: Boolean = false): Birth? {
        val t = text.trim().trimEnd('.').lowercase()
        fun full(y: Int?, m: Int?, d: Int): Birth? {
            if (m == null) return null
            val day = runCatching { LocalDate.of(y ?: 2020, m, d) }.getOrNull() ?: return null
            return if (y == null) known("--%02d-%02d".format(m, d), today) else day.takeIf { it <= today && y > today.year - OLDEST }?.let { known(it.toString(), today) }
        }
        Regex("(\\d{4})-(\\d{1,2})-(\\d{1,2})").matchEntire(t)?.destructured?.let { (y, m, d) -> return full(y.toInt(), m.toInt(), d.toInt()) }
        Regex("(\\d{1,2})([./])(\\d{1,2})(?:[./](\\d{4}))?").matchEntire(t)?.destructured?.let { (a, sign, b, y) ->
            val us = monthFirst && sign == "/"
            return full(y.toIntOrNull(), (if (us) a else b).toInt(), (if (us) b else a).toInt())
        }
        Regex("(\\d{1,2})(?:st|nd|rd|th|\\.)?\\s+(?:of\\s+)?(\\p{L}+)\\.?,?(?:\\s+(\\d{4}))?").matchEntire(t)?.destructured?.let { (d, m, y) -> month(m)?.let { return full(y.toIntOrNull(), it, d.toInt()) } }
        Regex("(\\p{L}+)\\.?\\s+(\\d{1,2})(?:st|nd|rd|th)?,?(?:\\s+(\\d{4}))?").matchEntire(t)?.destructured?.let { (m, d, y) -> return full(y.toIntOrNull(), month(m), d.toInt()) }
        Regex("(\\p{L}+)\\.?\\s+(\\d{4})").matchEntire(t)?.destructured?.let { (m, y) ->
            val of = YearMonth.of(y.toInt(), month(m) ?: return null)
            return of.takeIf { it <= YearMonth.from(today) && y.toInt() > today.year - OLDEST }?.let { known(it.toString(), today) }
        }
        Regex("\\d{4}").matchEntire(t)?.let { return t.takeIf { it.toInt() in today.year - OLDEST + 1..today.year }?.let { known(it, today) } }
        Regex("(\\d{1,3})(?:\\s+years?(?:\\s+old)?)?").matchEntire(t)?.destructured?.let { (n) -> if (n.toInt() < OLDEST) return Birth(AGE + n.toInt(), "${n.toInt()} now. Caboose counts on from today") }
        return null
    }
    private fun known(value: String, today: LocalDate) = Birth(value, age(value, today, today).let { if (it.isEmpty()) "${born(value)}, year not known" else "${born(value)}, $it now" })

    /** "14 June 2019", "14 June", "May 2021" or "2021". */
    private fun born(value: String): String = when {
        value.startsWith("--") -> LocalDate.of(2020, value.substring(2, 4).toInt(), value.substring(5, 7).toInt()).format(DAY)
        value.length == 7 -> YearMonth.parse(value).format(MONTH)
        value.length == 4 || value.startsWith(AGE) -> value.removePrefix(AGE)
        else -> LocalDate.parse(value).format(DAY_YEAR)
    }
    /** What the person types to say [value] again. */
    fun typed(value: String): String = runCatching { born(value) }.getOrDefault("")

    /** The age on [today] in words, blank when no year is known. An age that was said on [said] goes on by the months since then. */
    fun age(value: String, said: LocalDate, today: LocalDate): String {
        val years: IntRange = when {
            value.startsWith("--") || value.isEmpty() -> return ""
            value.startsWith(AGE) -> { val n = value.removePrefix(AGE).toIntOrNull() ?: return ""; val m = ChronoUnit.MONTHS.between(YearMonth.from(said), YearMonth.from(today)).toInt().coerceAtLeast(0); (n + m / 12).let { it..(if (m % 12 == 0) it else it + 1) } }
            value.length == 4 -> { val n = today.year - (value.toIntOrNull() ?: return ""); n - 1..n }
            value.length == 7 -> { val b = runCatching { YearMonth.parse(value) }.getOrNull() ?: return ""; val n = today.year - b.year; if (today.monthValue == b.monthValue) n - 1..n else if (today.monthValue < b.monthValue) n - 1..n - 1 else n..n }
            else -> { val b = FolderCheck.date(value) ?: return ""; val n = today.year - b.year; if (on(b.monthValue, b.dayOfMonth, today.year) > today) n - 1..n - 1 else n..n }
        }
        if (years.last < 1) return "under 1"
        val from = years.first.coerceAtLeast(0)
        return if (from == years.last) "$from" else "$from or ${years.last}"
    }

    /** The day in [year], where 29 February is the 28th in most years. */
    private fun on(month: Int, day: Int, year: Int): LocalDate = YearMonth.of(year, month).let { it.atDay(minOf(day, it.lengthOfMonth())) }
    /** The next time that [value] comes round, today included, or null when its day is not known. */
    fun next(value: String, today: LocalDate): LocalDate? {
        val (m, d) = if (value.startsWith("--")) (value.substring(2, 4).toIntOrNull() ?: return null) to (value.substring(5).toIntOrNull() ?: return null) else (FolderCheck.date(value) ?: return null).let { it.monthValue to it.dayOfMonth }
        return on(m, d, today.year).takeIf { it >= today } ?: on(m, d, today.year + 1)
    }

    // The folder

    /** One person of the list, or somebody [close] to one, with what is known of them. */
    class Person(val entry: FolderEntry, val dates: List<FolderEntry>, val likes: List<FolderEntry>, val allergies: List<FolderEntry>, val next: List<FolderEntry>, val owe: List<FolderEntry>, val close: List<Person>) {
        val id get() = entry.id
        val birthday = dates.firstOrNull { it.label == BIRTHDAY }
        val away get() = entry.label == AWAY
        /** "Your partner", from "my partner" as it was typed. */
        val role = entry.words.trim().let { w -> if (w.startsWith("my ", true)) "Your " + w.substring(3) else w }.replaceFirstChar { it.uppercase() }
        /** The name, or for somebody without one what they are, such as Mother. */
        val name = entry.value.trim().ifEmpty { role }
        val named get() = entry.value.isNotBlank()
        fun open(l: List<FolderEntry>) = l.filter { it.label != DONE }
        val done get() = (next + owe).filter { it.label == DONE }.sortedWith(compareByDescending<FolderEntry> { it.value }.thenByDescending { it.id })
        /** This person and all that goes with them, for Take it out. */
        val all: List<FolderEntry> get() = listOf(entry) + dates + allergies + likes + next + owe + close.flatMap { it.all }
    }

    /** [sure] is the one that is meant, on whose page [close] stands when it is somebody close to them. [maybe] are several, and [away] says that one who is put away may be meant. */
    class Named(val sure: Person? = null, val close: Person? = null, val maybe: List<Person> = emptyList(), val away: Boolean = false) { val none get() = sure == null && maybe.isEmpty() && !away }

    /** A birthday with its [day]: [name] is whose, [title] says it, and [from] says to whom they are close. [entry] is the line of the birthday, [who] the entry of the person. */
    class Birthday(val entry: Long, val who: FolderEntry, val name: String, val day: LocalDate, val title: String, val from: String)

    class Book(entries: List<FolderEntry>, private val today: LocalDate, private val zone: ZoneId = ZoneId.systemDefault()) {
        private val held = entries.filter { !it.gone }.sortedBy { it.id }
        private val about = held.groupBy { it.about }
        private fun person(e: FolderEntry, deep: Boolean): Person { val l = about[e.id].orEmpty()
            return Person(e, l.filter { it.kind == DATE }, l.filter { it.kind == LIKE }, l.filter { it.kind == ALLERGY }, l.filter { it.kind == NEXT }, l.filter { it.kind == OWE }, if (deep) l.filter { it.kind == PERSON }.map { person(it, false) } else emptyList())
        }
        private val everybody = about[0L].orEmpty().filter { it.kind == PERSON }.map { person(it, true) }.sortedWith(compareBy({ flat(it.name) }, { it.id }))
        /** The list from A to Z, and those who are put away. */
        val people = everybody.filter { !it.away }
        val away = everybody.filter { it.away }
        private val moments = people.mapNotNull { p -> soon(p, true).minWithOrNull(compareBy<Moment> { it.day })?.let { p to it } }.sortedWith(compareBy({ it.second.day }, { flat(it.first.name) }, { it.first.id }))

        /**
         * The one who has the whole [name], also close to somebody or put away. A first name alone is somebody of the list with the birthday
         * [birth], or the only one of that name who has none yet.
         */
        fun has(name: String, birth: String = ""): Person? {
            val all = everybody.flatMap { listOf(it) + it.close }.filter { it.named }; val said = named(name)
            all.firstOrNull { named(it.name) == said }?.let { return it }
            val l = if (said.size == 1) all.filter { named(it.name).firstOrNull() == said[0] } else emptyList()
            return l.firstOrNull { birth.isNotEmpty() && it.birthday?.value?.takeLast(5) == birth.takeLast(5) } ?: l.singleOrNull()?.takeIf { it.birthday == null }
        }

        fun person(id: Long): Person? = everybody.firstOrNull { it.id == id }
        /** The person whose page the entry [id] is on. */
        fun of(id: Long): Person? = everybody.firstOrNull { p -> p.all.any { it.id == id } }

        /** The first name where nobody else on the list has it, else the whole name. "Aunt Vera" stays whole. */
        fun short(p: Person): String {
            val first = first(p.name) ?: return p.name
            return if (everybody.any { it.id != p.id && flat(first(it.name) ?: it.name) == flat(first) }) p.name else first
        }

        /** One row for each person with something in the next [SOON] days, the soonest of it. */
        val coming: List<Row> = moments.map { (p, m) -> Row(p.id, short(p), m.line) }
        val all: List<Row> = people.map(::row)
        /** What stands in one line about the folder. */
        val stand: String = coming.firstOrNull()?.let { "${it.title}: ${it.line}" } ?: when (people.size) { 0 -> "Nobody here yet"; 1 -> "1 person"; else -> "${people.size} people" }

        /** The next birthday of everybody on the list and of those close to them, by day. The day of the birth is none. */
        val birthdays: List<Birthday> = people.flatMap { p -> (listOf(p) + p.close).mapNotNull { x ->
            val b = x.birthday ?: return@mapNotNull null; val d = next(b.value, today) ?: return@mapNotNull null; val t = turning(b, d); if (t == BORN) return@mapNotNull null
            val name = if (x.named || x.id == p.id) x.name else "${short(p)}'s ${x.name.replaceFirstChar { it.lowercase() }}"
            Birthday(b.id, x.entry, name, d, if (t == "Birthday") "$name's birthday" else "$name ${t.replaceFirstChar { it.lowercase() }}", if (x.id == p.id) "" else "Close to ${p.name}")
        } }.sortedWith(compareBy({ it.day }, { flat(it.name) }, { it.entry }))

        private fun row(p: Person): Row {
            val names = p.close.filter { it.named }.ifEmpty { if (p.role.isEmpty()) p.close else emptyList() }
            val line = if (names.isEmpty()) p.role else names.joinToString(". ", transform = ::aged)
            val near = p.birthday?.let { next(it.value, today) }?.takeIf { d -> ahead(d) <= NEAR && moments.none { it.first.id == p.id } }
            return Row(p.id, p.name, line, near?.let { "Birthday ${day(it)}" }.orEmpty())
        }

        /** Those of the list and of those put away that every word of [text] fits. */
        fun find(text: String): List<Row> {
            val words = flat(text).split(' ', ',', ';').filter { it.isNotEmpty() }; if (words.isEmpty()) return emptyList()
            return everybody.filter { p -> val l = flat(p.all.filter { it.label != DONE }.joinToString(" ") { "${if (it.kind == PERSON) it.value else ""} ${it.words}" }); words.all { it in l } }
                .map { if (it.away) Row(it.id, it.name, "Put away") else row(it) }
        }

        /** Those of the list that [text] looks for, and then those that it names, themselves or somebody close to them. */
        fun asked(text: String): List<Long> {
            return (find(text).map { it.id } + there(text).map { it.id }).distinct().filter { id -> people.any { it.id == id } }
        }

        /** Those of the list that [text] names, themselves or by somebody close to them. */
        fun there(text: String): List<Person> {
            val said = words(text).toSet()
            // The first name, or another part of a name that is no small word such as "de". "Sams" is of Sam in some languages.
            fun names(p: Person) = words(p.name).filter { it !in TITLES }.withIndex().any { (i, n) -> (i == 0 || n.length > 3) && (n in said || "${n}s" in said) }
            val l = people.filter { p -> names(p) || p.close.any(::names) }
            // "Anna Keller" is not the other Anna.
            fun whole(p: Person) = named(p.name).let { n -> n.size > 1 && n.all { it in said } }
            return l.filter { p -> whole(p) || l.none { it.id != p.id && whole(it) && named(it.name)[0] == named(p.name).firstOrNull() } }
        }

        /** Whether [text] has a name of [p], or of somebody close to them, as a name: two parts of it, or the first one with a capital inside a sentence. "Will it rain" names nobody, and a family name alone, such as Keller or Koch, only after a title. */
        fun written(p: Person, text: String): Boolean = (listOf(p) + p.close).filter { it.named }.any { x ->
            val parts = words(x.name).filter { it !in TITLES }; val said = words(text).toSet()
            parts.count { it in said || "${it}s" in said } > 1 || Regex("[\\p{L}\\p{N}]+").findAll(text).any { m ->
                val before = text.substring(0, m.range.first).trimEnd(); val titled = words(before).lastOrNull() in TITLES
                // "In May" is the month more often than a friend.
                m.value[0].isUpperCase() && FolderDates.month(m.value) == null && before.isNotEmpty() && (titled || before.last() !in ".!?\n") && flat(m.value).let { v -> parts.take(if (titled) parts.size else 1).any { v == it || v == "${it}s" } }
            }
        }

        /** Whom a [name] in the message [text] means, themselves or somebody close to them. */
        fun named(name: String, text: String): Named {
            val said = named(name).ifEmpty { return Named() }
            fun fits(n: String): Boolean { val l = named(n); return said.all { x -> l.any { same(x, it) } } && (said.size > 1 || l.isNotEmpty() && same(said[0], l[0]) || said[0].length > 3) }
            var hits = everybody.flatMap { p -> (if (fits(p.name)) listOf(p to null) else emptyList()) + p.close.filter { it.named && fits(it.name) }.map { p to it } }
            // "Anna Keller" may be told as Anna.
            if (hits.size > 1) { val t = words(text); hits.filter { (p, c) -> named((c ?: p).name).let { l -> l.size > 1 && l.all { n -> t.any { same(it, n) } } } }.takeIf { it.size == 1 }?.let { hits = it } }
            hits.singleOrNull()?.let { (p, c) -> return if (p.away) Named(away = true) else Named(p, c) }
            if (hits.isEmpty()) {
                people.filter { it.entry.words.isNotBlank() && named(it.entry.words) == said }.singleOrNull()?.let { return Named(it) }
                // The list has "Ada", and the message says "Ada Lovelace".
                hits = everybody.filter { p -> named(p.name).let { l -> l.isNotEmpty() && l.all { n -> said.any { same(it, n) } } } }.map { it to null }
            }
            return Named(maybe = hits.map { it.first }.filter { !it.away }.distinctBy { it.id }, away = hits.any { it.first.away })
        }

        fun page(p: Person): Page {
            val own = soon(p, false).minWithOrNull(compareBy<Moment> { it.day })
            fun steps(l: List<FolderEntry>) = p.open(l).sortedWith(compareBy({ it.due.ifEmpty { "9" } }, { it.id })).map { Row(it.id, it.words, by(it) ?: wrote(it)) }
            val dates = p.dates.filter { it.id != own?.row?.id }
            fun at(e: FolderEntry) = if (e.label == ONCE) FolderCheck.date(e.value) else next(e.value, today)
            val (past, future) = dates.filter { it.label != BIRTHDAY }.partition { (at(it) ?: today) < today }
            return Page(p.role.takeIf { p.named }.orEmpty(), own?.row, listOf(
                Part("For next time", steps(p.next), true),
                Part("Open between you", steps(p.owe), true),
                Part("Close to ${short(p)}", p.close.map(::close)),
                Part("Dates", (dates.filter { it.label == BIRTHDAY } + future.sortedBy(::at) + past.sortedByDescending(::at)).map(::date)),
                Part("Allergies", p.allergies.map { Row(it.id, it.words) }),
                Part("Likes", p.likes.map { Row(it.id, it.words) }),
                Part("", if (p.done.isEmpty()) emptyList() else listOf(Row(0, "Done", "${p.done.size}"))),
            ).filter { it.rows.isNotEmpty() })
        }

        private fun close(c: Person): Row {
            val relation = if (c.named) c.role else ""
            val b = c.birthday ?: return Row(c.id, aged(c), relation)
            val near = next(b.value, today)?.takeIf { ahead(it) <= SOON }
            fun both(s: String, sep: String) = if (relation.isEmpty()) s.replaceFirstChar { it.uppercase() } else "$relation$sep$s"
            return Row(c.id, aged(c), when {
                near != null -> both(turns(b, near).replaceFirstChar { it.uppercase() }, ". ")
                b.value.startsWith(AGE) -> both(saidAge(b), ". ")
                b.value.startsWith("--") -> both("birthday ${born(b.value)}", ", ")
                else -> both("born ${born(b.value)}", ", ")
            })
        }
        private fun aged(c: Person): String = c.name + (c.birthday?.let(::ageOf)?.takeIf { it.isNotEmpty() }?.let { ", $it" } ?: "")
        private fun ageOf(b: FolderEntry) = age(b.value, dayOf(b.at), today)
        private fun saidAge(b: FolderEntry) = "You wrote \"${b.value.removePrefix(AGE)}\" in ${dayOf(b.at).format(MONTH)}"

        /** What the sheet of one line says of it, over [wrote]. */
        fun details(e: FolderEntry): List<String> = when {
            e.kind == PERSON -> { val p = everybody.flatMap { it.close + it }.firstOrNull { it.id == e.id }; listOfNotNull(p?.role?.takeIf { p.named && it.isNotEmpty() }, p?.birthday?.let { date(it).let { r -> "${r.title}: ${r.line}" } }) }
            e.kind == DATE -> listOf(date(e).line)
            else -> listOfNotNull(by(e))
        }

        private fun date(e: FolderEntry): Row = Row(e.id, when {
            e.label != BIRTHDAY -> e.words
            e.value.startsWith(AGE) -> "Age"
            next(e.value, today) == null -> "Born"
            else -> "Birthday"
        }, when (e.label) {
            BIRTHDAY -> { val at = next(e.value, today); val age = ageOf(e)
                if (e.value.startsWith(AGE)) "$age. ${saidAge(e)}" else if (at != null && ahead(at) <= NEAR) day(at) + (if (age.isEmpty()) "" else ", " + turning(e, at).replaceFirstChar { it.lowercase() }) else born(e.value) + if (age.isEmpty()) "" else ", $age now" }
            YEARLY -> next(e.value, today)?.let { if (ahead(it) <= NEAR) day(it) else it.format(DAY) }.orEmpty() + ", every year"
            else -> at(e)
        })
        private fun at(e: FolderEntry): String = FolderCheck.date(e.value)?.let { day(it) + time(e) } ?: e.value
        private fun time(e: FolderEntry) = FolderCheck.time(e.value)?.let { ", $it" }.orEmpty()

        /** What comes for [p] within [SOON] days. With [whole] also the birthdays of those close to them and what is due. */
        private fun soon(p: Person, whole: Boolean): List<Moment> = buildList {
            for (e in p.dates) {
                val d = (if (e.label == ONCE) FolderCheck.date(e.value) else next(e.value, today))?.takeIf { ahead(it) in 0..SOON } ?: continue
                val on = upper(near(d)) + if (e.label == ONCE) time(e) else ""
                if (e.label == BIRTHDAY) { val t = turning(e, d); add(Moment(d, turns(e, d), when (t) { "Birthday" -> Row(e.id, t, on); BORN -> Row(e.id, t, born(e.value)); else -> Row(e.id, t, on, "Born ${born(e.value)}") })) }
                else add(Moment(d, "${e.words}, ${near(d)}" + if (d == today && e.label == ONCE) time(e) else "", Row(e.id, e.words, on, wrote(e))))
            }
            if (!whole) return@buildList
            for (c in p.close) { val b = c.birthday ?: continue; val d = next(b.value, today)?.takeIf { ahead(it) <= SOON } ?: continue
                add(Moment(d, c.name + (if (ageOf(b).isEmpty()) ", " else " ") + turns(b, d).replaceFirstChar { it.lowercase() }, Row(b.id, c.name))) }
            for (e in p.open(p.next) + p.open(p.owe)) { val d = FolderCheck.date(e.due)?.takeIf { ahead(it) <= SOON } ?: continue
                add(Moment(d, "${e.words}, " + if (d < today) "was due ${day(d)}" else near(d), Row(e.id, e.words))) }
        }

        /** "Turns 8", "Birthday" when the year is not known, or [BORN] on the first day. */
        private fun turning(b: FolderEntry, d: LocalDate): String = if (ageOf(b).isEmpty()) "Birthday" else (d.year - b.value.take(4).toInt()).let { if (it == 0) BORN else "Turns $it" }
        /** "Turns 8 on Sun 3 Jan", or "Birthday today". */
        private fun turns(b: FolderEntry, d: LocalDate): String = turning(b, d).let { t -> if (t == BORN) t else "$t " + near(d).let { if (ahead(d) > 1) "on $it" else it } }
        private fun by(e: FolderEntry): String? = FolderCheck.date(e.due)?.let { if (it < today) "Was due ${day(it)}" else "By ${near(it)}" }
        private fun near(d: LocalDate) = when (ahead(d)) { 0L -> "today"; 1L -> "tomorrow"; else -> day(d) }
        private fun upper(s: String) = s.replaceFirstChar { it.uppercase() }
        private fun ahead(d: LocalDate) = ChronoUnit.DAYS.between(today, d)
        /** The year stands only where the day alone would be taken for another one. */
        private fun day(d: LocalDate): String = d.format(if (ahead(d) in 0..FAR || d < today && d.year == today.year) SHORT else SHORT_YEAR)
        private fun dayOf(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        /** Where a line is from. */
        fun wrote(e: FolderEntry): String = "You wrote this " + on(e.at)
        /** The same of a private note, and when it was changed on another day. */
        fun wrote(n: PrivateNote): String = "You wrote this " + on(n.at) + if (n.changed == 0L || on(n.changed) == on(n.at)) "" else ", changed ${on(n.changed)}"
        private fun on(ms: Long) = dayOf(ms).let { if (it == today) "today" else "on ${day(it)}" }

        /** What a chat gets to read, a line each, with those of [first] before all others. Nobody who is put away and nothing that is done is in it. */
        fun told(first: List<Long> = emptyList(), /** Nobody but them. */ alone: Boolean = false): List<String> {
            val order = first.mapNotNull(::person).filter { !it.away } + if (alone) emptyList() else moments.map { it.first } + people
            return order.distinctBy { it.id }.flatMap { p -> listOf(p.name + if (p.entry.words.isBlank() || !p.named) "" else ": ${p.entry.words.trim()}") + buildList {
                fun birth(b: FolderEntry): String = if (b.value.startsWith(AGE)) ageOf(b) else born(b.value) + ageOf(b).let { if (it.isEmpty()) "" else ", $it now" }
                p.close.forEach { c -> add("Close to them: " + listOf(c.name, if (c.named) c.entry.words.trim() else "", c.birthday?.let { if (it.value.startsWith(AGE)) ageOf(it) else "born " + birth(it) }.orEmpty()).filter { it.isNotEmpty() }.joinToString(", ")) }
                p.birthday?.let { add((if (it.value.startsWith(AGE)) "Age: " else "Birthday: ") + birth(it)) }
                p.dates.filter { it.label != BIRTHDAY }.forEach { e -> FolderCheck.date(e.value)?.let { d -> add("${e.words}: " + if (e.label == YEARLY) "every year on ${d.format(DAY)}" else d.format(DAY_YEAR) + time(e)) } }
                p.allergies.forEach { add("Allergies: ${it.words}") }
                p.likes.forEach { add("Likes: ${it.words}") }
                fun due(e: FolderEntry) = e.words + (FolderCheck.date(e.due)?.let { ", by ${it.format(DAY_YEAR)}" } ?: "")
                p.open(p.next).forEach { add("For next time: ${due(it)}") }
                p.open(p.owe).forEach { add("Open between them and the user: ${due(it)}") }
            }.map { "- $it" } }
        }
    }

    /** For the tail of the first message of a chat, as [HealthFacts.hint]: a question names a friend, and not the folder [name]. */
    fun hint(name: String) = "\n\n[The user keeps notes about friends and family in their folder ${app.caboose.mail.MailText.header(name)}: birthdays, children, what they like, what is open between them. When the message is about somebody the user knows, read that folder with the folder tool before you answer or ask. For anything else leave it closed.]"

    private val TITLES = setOf("aunt", "uncle", "auntie", "grandma", "grandpa", "granny", "nana", "mr", "mrs", "ms", "miss", "dr", "prof", "frau", "herr", "tante", "onkel", "oma", "opa")
    private fun first(name: String): String? = name.split(' ').filter { it.isNotEmpty() }.takeIf { it.size == 2 && flat(it[0]).trimEnd('.') !in TITLES }?.get(0)
    private val PRONOUNS = setOf("he", "she", "they", "him", "her", "it", "er", "sie", "es", "ihm", "ihn", "ihr")
    private val MINE = setOf("my", "our", "mein", "meine", "meiner", "meinem", "meinen", "unser", "unsere")
    /** The words of a name, without "Aunt" and "my", unless there is nothing else. */
    private fun named(s: String) = words(s).filter { it !in MINE }.let { l -> l.filter { it !in TITLES }.ifEmpty { l } }
    /** [said] is [name], also with the s of "Sams". */
    private fun same(said: String, name: String) = said == name || said == "${name}s"
    fun alike(said: String, name: String): Boolean { val a = named(said); val b = named(name); return a.isNotEmpty() && a.size == b.size && a.indices.all { same(a[it], b[it]) } }
    /** What of [name] can be a name: "Nora" of "my friend Nora". */
    fun proper(name: String) = name.split(' ').filter { w -> w.firstOrNull()?.isUpperCase() == true && flat(w) !in MINE && flat(w) !in PRONOUNS }.joinToString(" ")
    internal fun words(s: String) = flat(s).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() && it != "s" }
    private fun flat(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase().trim()

    private fun format(p: String) = DateTimeFormatter.ofPattern(p, Locale.ENGLISH)
    private val DAY = format("d MMMM"); private val DAY_YEAR = format("d MMMM yyyy"); private val MONTH = format("MMMM yyyy")
    private val SHORT = format("EEE d MMM"); private val SHORT_YEAR = format("EEE d MMM yyyy")
}
