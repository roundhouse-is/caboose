package app.caboose.letters

import app.caboose.bills.BillSay
import app.caboose.data.Message
import app.caboose.folders.FolderCheck
import app.caboose.folders.FolderDates
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderRemind
import app.caboose.folders.FolderState
import app.caboose.net.Json
import app.caboose.scan.Amounts
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** One notice: its row in the Timetable, when it was planned for, and the [items] of the letter that it is about, by their place in the list. */
@Serializable
data class LetterTime(val id: Long, val at: String, val items: List<Int>) { val time: LocalDateTime get() = LocalDateTime.parse(at) }

/** The card of one letter: what it says, and how far the person has come with it. It is the content of a message that only the app writes and that no model reads. */
@Serializable
data class LetterNote(
    val letter: Letter,
    /** The letter as it came and its words, in the folder of the first file. */
    val files: List<String> = emptyList(), val words: String = "",
    /** Its payment codes, read while the photo was large. */
    val codes: List<String> = emptyList(),
    /** An account or a payment code is on it, so that the card of a bill can take over. */
    val pays: Boolean = false,
    /** The letter is in a message of this chat, so an answer needs no copy of it. */
    val here: Boolean = false,
    /** The folder that has a number of this letter, and whether it is kept there. */
    val folder: Long = 0, val kept: Boolean = false,
    /** When the person asked to be reminded, as 2026-12-14T10:00. Blank when they did not. */
    val since: String = "", val reminders: List<LetterTime> = emptyList(),
    val doneOn: String? = null,
    /** As [app.caboose.bills.BillNote.medical]. */
    val medical: Boolean? = null,
) {
    fun row(chat: String, at: Long, path: String?) = Message(conversationId = chat, role = "system", content = Json.encodeToString(this), createdAt = at, kind = KIND, mediaPath = path)
    fun on(m: Message) = m.copy(content = Json.encodeToString(this))

    /** The person looked at [i] and it is right, or typed or picked another [value]. A typed day takes the place of a period. */
    fun right(i: LetterItem, value: String = i.value) = copy(letter = letter.with(i, if (value == i.value) i.copy(confirmed = true) else i.copy(value = value, confirmed = true, counted = false, period = "", from = "")))
    /** The person took back a confirmation of [i]; a picked choice is offered again. */
    fun unsure(i: LetterItem) = copy(letter = letter.with(i, i.copy(value = if (i.choices.isNotEmpty()) "" else i.value, confirmed = false)))
    fun from(country: String) = copy(letter = LetterCheck.counted(letter.copy(country = country, countryBy = Letter.PERSON)))
    fun dated(day: String) = copy(letter = LetterCheck.counted(letter.copy(date = day)))

    /** [i] is done, and so is the letter when nothing of it is left. */
    fun did(i: LetterItem, today: LocalDate) = did(listOf(letter.items.indexOf(i)), today)
    fun did(which: List<Int>, today: LocalDate): LetterNote {
        val l = letter.copy(items = letter.items.mapIndexed { n, i -> if (n in which && i.open) i.copy(doneOn = "$today") else i })
        return copy(letter = l, doneOn = doneOn ?: "$today".takeIf { l.items.none { it.open } && !l.owes })
    }
    fun undid(i: LetterItem) = copy(letter = letter.with(i, i.copy(doneOn = null)))
    /** The letter is open again, and so is what ended it. */
    fun undone() = copy(doneOn = null, letter = if (letter.items.any { it.open }) letter else letter.copy(items = letter.items.map { if (it.doneOn == doneOn) it.copy(doneOn = null) else it }))

    companion object {
        const val KIND = "letter"
        fun of(m: Message): LetterNote? = if (m.kind != KIND) null else runCatching { Json.decodeFromString<LetterNote>(m.content) }.getOrNull()
        private fun paths(m: Message, names: List<String>) = m.mediaPath?.takeIf { it.startsWith("/") }?.substringBeforeLast('/')?.let { dir -> names.filter { it.isNotEmpty() }.map { "$dir/$it" } }.orEmpty()
        /** The pages of a card. */
        fun pages(m: Message, n: LetterNote) = paths(m, n.files)
        fun words(m: Message, n: LetterNote) = paths(m, listOf(n.words)).firstOrNull()
        /** Everything that goes with the card. */
        fun files(m: Message): List<String> = of(m)?.let { pages(m, it) + listOfNotNull(words(m, it)) }.orEmpty()
    }
}

/** What the buttons of the card do, worked out without Android. */
object LetterSteps {
    /** At most two notices: one while there is time, and one on the last day. An appointment has one, the evening before. Nothing that is over. */
    fun notices(i: LetterItem, now: LocalDateTime): List<LocalDateTime> {
        val day = i.day?.takeIf { i.sure } ?: return emptyList(); val left = ChronoUnit.DAYS.between(now.toLocalDate(), day)
        val all = if (i.kind == LetterItem.APPOINTMENT) listOf(day.minusDays(1).atTime(18, 0)) else
            listOfNotNull(if (left >= 10) day.minusDays(7) else if (left >= 4) day.minusDays(2) else if (left >= 2) day.minusDays(1) else null, day).map { it.atTime(9, 0) }
        return all.filter { it > now }
    }

    /** The notices of every open step since [since], without a row yet. What falls on one day is one notice, at the earlier time. */
    fun plan(l: Letter, since: LocalDateTime): List<LetterTime> = l.items.flatMapIndexed { n, i -> if (i.open) notices(i, since).map { it to n } else emptyList() }
        .groupBy { it.first.toLocalDate() }.toSortedMap().values.map { d -> LetterTime(0, "${d.minOf { it.first }}", d.map { it.second }) }

    /**
     * The notices that [n] has from [now] on, after something on the card has changed. [gone] are rows that the person deleted: those do not come
     * back. One that has come already stays while any of its steps is open, and its day gets no other.
     */
    fun follow(n: LetterNote, now: LocalDateTime, gone: Set<Long> = emptySet(), was: Letter = n.letter): List<LetterTime> {
        if (n.since.isEmpty() || n.doneOn != null) return emptyList()
        val stay = n.reminders.filter { t -> (t.time <= now || t.id in gone) && t.items.any { n.letter.items[it].open } }; val taken = stay.map { it.time.toLocalDate() }
        return stay + plan(n.letter, LocalDateTime.parse(n.since)).filter { it.time > now && it.time.toLocalDate() !in taken }.map { p -> n.reminders.firstOrNull { it.copy(id = 0) == p && words(n.letter, p) == words(was, p) } ?: p }
    }

    private fun words(l: Letter, t: LetterTime) = notice(t.items.map(l.items::get), t.time)

    /** The days that the card takes care of, with their kind as in a folder: those with a notice that is planned or out, and those that are done. [live] are the rows that there are. */
    fun told(n: LetterNote, live: Set<Long>): List<String> = n.letter.items.filterIndexed { x, i -> i.step && i.day != null && (n.doneOn != null || !i.open || n.reminders.any { it.id in live && x in it.items }) }.map(::day)
    /** Those of [told] that are done. */
    fun ended(n: LetterNote): List<String> = n.letter.items.filter { it.step && it.day != null && (n.doneOn != null || !it.open) }.map(::day)
    private fun day(it: LetterItem) = if (it.kind == LetterItem.APPOINTMENT) FolderRemind.day("appointment", it.value) else FolderRemind.day("step", "${it.day}")

    /** The steps that end with **Done** on the notice [id]. One that is about several ends only those that get no later notice, so no day is lost. */
    fun ends(n: LetterNote, id: Long): List<Int> = n.reminders.firstOrNull { it.id == id }?.let { t -> if (t.items.size == 1) t.items else t.items.filter { i -> n.reminders.none { it.time > t.time && i in it.items } } }.orEmpty()

    /** Without a name and what it is about, because a locked screen and a backup without a password may show it. */
    fun notice(l: List<LetterItem>, at: LocalDateTime): String {
        val (last, ahead) = l.partition { it.kind != LetterItem.APPOINTMENT && it.day == at.toLocalDate() }
        return (listOfNotNull(when (last.size) { 0 -> null; 1 -> "Last day today: something in a letter."; else -> "Last day today: ${last.size} things in a letter." }) + ahead.map { i ->
            if (i.kind == LetterItem.APPOINTMENT) "An appointment from a letter is tomorrow" + (FolderCheck.time(i.value)?.let { " at $it." } ?: ".") else "A letter has a last day: ${LetterSay.day(i.day!!, at.toLocalDate())}."
        }).distinct().joinToString(" ")
    }

    /** The call of the calendar tool for all [days]. */
    fun events(l: Letter, days: List<LetterItem> = l.days): JsonObject = buildJsonObject {
        put("events", JsonArray(days.map { i -> buildJsonObject {
            put("title", (if (i.kind == LetterItem.APPOINTMENT) "" else "Last day: ") + i.words.ifEmpty { "Appointment" } + if (l.sender.isEmpty()) "" else " (${l.sender})")
            put("start", i.value); if (i.place.isNotEmpty()) put("location", i.place)
            put("notes", if (i.counted) "${i.quote}\n${LetterSay.rule(l, i)}" else i.quote)
        } }))
    }

    // Android takes a set that begins with a colon for a named class of letters.
    private val clock = Regex("(?<![\\d.,:])([01]?\\d|2[0-3])[.:]([0-5]\\d)(?![\\d.:])")
    /** What the sentence of a doubtful [i] itself offers in place of its value, so that nobody has to type it. Empty when the sentence does not say. */
    fun options(i: LetterItem): List<String> {
        if (i.doubt != LetterItem.COMPARE) return emptyList()
        if (i.kind == LetterItem.MONEY) {
            if (i.choices.isNotEmpty()) return i.choices.filter { it != i.value }
            val unit = Regex("[A-Z]{3}").find(i.value)?.value ?: LetterSums.of(i.quote).firstOrNull()?.currency.orEmpty()
            return LetterSums.of(i.quote).map { "${it.text} ${it.currency ?: unit}".trim() }.distinct().filter { it != i.value }
        }
        val day = i.day ?: return emptyList(); val seen = FolderDates.find(i.quote).singleOrNull { it.names(day) } ?: return emptyList()
        // A weekday that does not fit its date leaves two days, and the person knows which.
        seen.weekday?.takeIf { it != day.dayOfWeek }?.let { want -> return listOf(day, (1L..3L).flatMap { listOf(day.minusDays(it), day.plusDays(it)) }.first { it.dayOfWeek == want }).map { it.toString() + i.value.drop(10) } }
        val time = FolderCheck.time(i.value) ?: return emptyList()
        return clock.findAll(i.quote).map { LocalTime.of(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }.filter { it != time }.map { "${day}T$it" }.distinct().toList()
    }

    /** True when an answer in writing is a next step. Paying and turning up are none. */
    fun answers(l: Letter) = l.items.any { it.open && it.kind != LetterItem.APPOINTMENT && it.label != "pay" && it.label != "visit" }

    /** What the folder gets to know of the steps of the card [id] that are done, so that it asks for them no more. */
    fun did(n: LetterNote, id: Long, now: Long): List<FolderEntry> = n.letter.items.filter { it.kind == LetterItem.DO && it.sure && (n.doneOn != null || it.doneOn != null) }
        .map { i -> FolderEntry(folderId = n.folder, kind = "event", label = FolderEntry.DONE, words = FolderState.did(i.words), quote = i.quote, source = FolderEntry.LETTER, sourceId = -id, at = now) }.distinctBy { it.words to it.quote }

    /** What a folder gets from the letter. [id] is the message of its card, below zero since a mail can have the same number. */
    fun entries(l: Letter, folder: Long, id: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): List<FolderEntry> {
        val at = FolderCheck.date(l.date)?.atTime(12, 0)?.atZone(zone)?.toInstant()?.toEpochMilli()?.coerceAtMost(now) ?: now
        fun of(kind: String, i: LetterItem, words: String = i.words) = FolderEntry(folderId = folder, kind = kind, label = i.label, words = words, quote = i.quote, source = FolderEntry.LETTER, sourceId = -id, at = at)
        val came = FolderEntry(folderId = folder, kind = "event", words = (if (l.sender.isEmpty()) "A letter came" else "A letter came from ${l.sender}") + if (l.says.isEmpty()) "" else ". ${l.says}", quote = l.says, source = FolderEntry.LETTER, sourceId = -id, at = at)
        return listOf(came) + l.items.filter { it.sure }.mapNotNull { i -> when (i.kind) {
            LetterItem.DO -> of("step", i).copy(who = "person", due = i.day?.toString().orEmpty())
            LetterItem.APPOINTMENT -> of("appointment", i).copy(value = i.value)
            LetterItem.MONEY -> of("money", i).copy(value = i.value)
            else -> null
        } }
    }
}

/** The words on the card. Pure, so that they can be tested. */
object LetterSay {
    private val weekday = DateTimeFormatter.ofPattern("EEEE", Locale.ENGLISH)
    fun day(d: LocalDate, today: LocalDate) = "${weekday.format(d)} ${BillSay.date(d.toString(), today)}"

    private fun left(d: LocalDate, today: LocalDate): String = when (val n = ChronoUnit.DAYS.between(today, d)) { 0L -> "today"; 1L -> "tomorrow"; else -> "in $n days" }

    /** What **Write an answer** asks. The day is the one of the phone, and a line for what is not known is left out. */
    fun answer(above: Boolean, today: LocalDate) = "Write my answer to ${if (above) "the letter above" else "this letter"}, in the language of the letter. Date it ${today.dayOfMonth} ${today.month.getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH)} ${today.year}. " +
        "Use the full name or the office of the sender and do not guess Mr or Ms. The letter is in this chat, so look for no attachment. " +
        "What the letter asks for and I did not tell you is named in square brackets, for me to fill in; never make it up. There are no brackets for my name or address: when you do not know them, look for them nowhere, and the letter ends with its closing words and has nothing below them. Only write it, do not send it."

    private val gap = Regex("""[ \t*_]*(?:\[[^\[\]\n]*[\p{L}\d][^\[\]\n]*](?!\()[ \t,.;*_\\]*)+""")
    /** [text] of an answer to [asked] as a letter that can go out: a line that holds nothing but gaps, such as a name that is not known, is left out. A gap in a sentence or after a colon stays, so that nobody sends what is not known. */
    fun whole(asked: String, text: String): String {
        if (!asked.startsWith("Write my answer to the letter above, in the language") && !asked.startsWith("Write my answer to this letter, in the language")) return text
        val lines = text.lines(); var before = ""
        val kept = lines.filter { l -> (!gap.matches(l) || before.endsWith(":")).also { if (it && l.isNotBlank()) before = l.trimEnd(' ', '\t', '*', '_') } }
        if (kept.size == lines.size) return text
        return kept.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trimEnd()
    }

    fun title(l: Letter, today: LocalDate): String = l.main(today)?.let { name(it) } ?: if (l.asked.isNotEmpty()) "It asks for money" else "This letter wants nothing from you."
    /** What was done, on top of a card that is done. Its steps may have been ended one by one. */
    fun ended(l: Letter, today: LocalDate): String = if (l.main(today) != null || l.done.isEmpty()) title(l, today) else list(l.done) { what(it) }

    /** "1, 2 and 3". */
    fun <T> list(l: List<T>, word: (T) -> String) = if (l.size < 2) l.joinToString("", transform = word) else l.dropLast(1).joinToString(", ", transform = word) + " and " + word(l.last())
    fun what(i: LetterItem) = i.words.ifEmpty { "An appointment" }
    fun name(i: LetterItem) = (if (i.kind == LetterItem.MAY) "You can: " else "") + what(i)

    /** "By Saturday 9 January, in 26 days", or that the day is over. */
    fun by(i: LetterItem, today: LocalDate): String? = i.day?.let { d ->
        val time = FolderCheck.time(i.value)?.let { " at $it" }.orEmpty(); val on = day(d, today)
        if (i.kind == LetterItem.APPOINTMENT || i.kind == LetterItem.DAY) if (d < today) "This was on $on$time." else "$on$time, ${left(d, today)}"
        else if (d < today) "The last day was $on." else "By $on, ${left(d, today)}"
    }

    /** How a day was counted, with the rule and the country. */
    fun rule(l: Letter, i: LetterItem): String = LetterDays.rule(l.country)?.let { r ->
        (if (l.countryBy == Letter.PHONE) "The letter names no country, so the region of your phone counts. " else "") +
            "Counted for ${r.name}: ${i.period} from the date of the letter, ${BillSay.date(l.date, LocalDate.parse(l.date))}. ${r.how} Days in the post are not added, so the real last day may be later, not earlier."
    }.orEmpty()

    /** Why a period has no last day. Null when it has one, and when only the country is missing, which the card asks for. */
    fun open(l: Letter, i: LetterItem): String? {
        if (i.period.isEmpty() || i.value.isNotEmpty() || !i.sure) return null
        val p = Period.of(i.period)
        return when {
            p?.unit == Period.Unit.workday -> "It gives ${i.period}. Caboose does not count those, because holidays differ by place."
            i.from != "letter" && i.from != "receipt" -> "It gives ${i.period}, and not clearly from when. Look at the letter."
            l.country.isEmpty() -> null
            LetterDays.rule(l.country) == null -> "It gives ${i.period} and no day. Caboose has no rule for counting in ${land(l.country)}, so it names none."
            l.date.isEmpty() -> "It gives ${i.period} and no day, and I found no date on the letter."
            else -> null
        }
    }
    /** The country is all that is missing for a last day. */
    fun asksLand(l: Letter) = l.country.isEmpty() && l.items.any { it.period.isNotEmpty() && it.value.isEmpty() && it.sure && (it.from == "letter" || it.from == "receipt") && Period.of(it.period)?.unit != Period.Unit.workday }
    fun land(code: String): String = Locale.Builder().setRegion(code).build().getDisplayCountry(Locale.ENGLISH).ifEmpty { code }

    fun amount(i: LetterItem): String = (FolderCheck.amount(i.value)?.let { a -> Regex("[A-Z]{3}").find(i.value.uppercase())?.value.let { c -> BillSay.amount(a.setScale(maxOf(2, a.scale())).toPlainString(), c) } } ?: i.value).let { when (i.label) { "asked" -> "It asks for $it."; "refund" -> "You get $it."; else -> "${i.words.ifEmpty { "Amount" }}: $it" } }
    fun contact(i: LetterItem) = when (i.label) { "phone" -> "Phone: ${i.value}"; "mail" -> "Mail: ${i.value}"; "link" -> "Link: ${i.value}"; else -> "Account: ${BillSay.account(i.value)}" }
    fun fresh(i: LetterItem) = if (i.before.isEmpty()) "New. Check it. Anybody can print this in a letter." else "New. Check it. Last time it was ${if (i.label == LetterCheck.ACCOUNT) BillSay.account(i.before) else i.before}. Use that one to ask."

    fun doubt(i: LetterItem) = if (i.doubt == LetterItem.MISSING) "I did not find this sentence among the words that I read: \"${i.quote}\" Compare it with your letter." else if (i.kind == LetterItem.MONEY && i.value.isEmpty() && LetterSteps.options(i).size == 1) "Confirm this amount with your letter. It says: \"${i.quote}\"" else "Compare this with your letter. It says: \"${i.quote}\""
    /** A value that the sentence offers. */
    fun option(i: LetterItem, v: String, today: LocalDate) = if (i.kind == LetterItem.MONEY) i.copy(value = v, label = "", words = "").let { amount(it).removePrefix("Amount: ") } else day(LocalDate.parse(v.take(10)), today) + (FolderCheck.time(v)?.let { " at $it" }.orEmpty())
    const val CARE = "Caboose can misread a letter and does not know whether it is genuine. This is no legal advice."
    const val TALKS = "A part of this letter speaks to AI assistants. It was left out."
    const val CUT = "The letter is long. Only its start was read."
    const val NO_SERVER = "Your server is needed to read this paper, and it does not answer. Try again later."
    /** There is no server that could answer later. */
    const val NOT_SET_UP = "An AI server is needed to read this paper, and none is set up."
    /** Before one of the two, for a paper that nobody named and on which the phone alone found no bill. */
    const val NO_BILL = "I found nothing to pay on it."
    const val NOTHING = "I could not read any words. Take the photo again in good light, or share the PDF."
    const val POOR = "This phone could not read the picture well, so its words are not used. Take the photo again, flat and in good light, or share the PDF."
    const val UNREAD = "The letter could not be read. Try again."

    /** For the list of chats, which a model may search. So it names nobody. */
    fun chat(l: Letter, today: LocalDate) = l.steps(today).firstOrNull()?.takeIf { it.sure }?.let { i -> i.day?.let { "Letter, ${if (i.kind == LetterItem.APPOINTMENT) "for" else "by"} ${BillSay.date(it.toString(), today)}" } } ?: "Letter"
}
