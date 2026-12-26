package app.caboose.shop

import app.caboose.agent.FoundLinks
import app.caboose.folders.FolderEntry
import app.caboose.folders.People
import app.caboose.folders.PeopleTake
import app.caboose.suggestions.SuggestionContext
import app.caboose.suggestions.SuggestionDecision
import app.caboose.suggestions.SuggestionKind
import app.caboose.suggestions.SuggestionLedger
import app.caboose.suggestions.SuggestionRules
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.ZoneId

/** Pure rules for the gift steps in Your turn. Tested against `shopping.json["giftDays"]`. */
object GiftDays {
    data class Event(
        val calendar: String,
        val id: String,
        val title: String,
        val day: String,
        val yearly: Boolean = true,
        val allDay: Boolean = true,
    )
    data class State(
        val eventKey: String,
        val occasion: String,
        val title: String,
        val day: String,
        val person: String,
        val state: String,
    )
    data class Row(
        val eventKey: String,
        val occasion: String,
        val title: String,
        val label: String,
        val day: String,
        val dueDay: String,
        val person: String,
    )

    /** The key of the end-of-year row; "christmas" as stored since round 2. */
    const val END_KEY = "christmas"
    const val END_TITLE = "End of the year"
    const val END_LABEL = "End-of-year gifts"

    /** An event's own key: the calendar and its series id, or the calendar and its title when the calendar gives no id. */
    fun key(e: Event): String = if (e.id.isNotBlank()) e.calendar + ":" + e.id else e.calendar + ":title:" + e.title.trim().lowercase()

    /** Somebody of Your people with their next birthday. */
    data class Known(val key: String, val name: String, val day: String)
    fun key(b: People.Birthday) = key(b.who)
    private fun key(p: FolderEntry) = "person:${p.at}"

    /** What a gift for [p] is for: their next birthday, or nothing special where that is not known. */
    fun target(p: People.Person, book: People.Book): GiftTarget = book.birthdays.firstOrNull { it.who.id == p.id }?.let { GiftTarget(ShopGift.BIRTHDAY, "${p.name}'s birthday", "${it.day}", key(it), p.name) } ?: GiftTarget(ShopGift.OTHER, p.name, eventKey = key(p.entry), person = p.name)

    /** Whom of [book] a gift for [t] is for, null where only a name says so: another Anna can have a birthday in the calendar. A calendar event is theirs with the name and the day. */
    fun whose(t: GiftTarget, book: People.Book): People.Person? {
        val all = book.people.flatMap { listOf(it) + it.close }
        if (t.eventKey.startsWith("person:")) return all.firstOrNull { key(it.entry) == t.eventKey }
        val day = date(t.day) ?: return null
        return book.birthdays.filter { b -> People.next("${b.day}", day) == day && same(Event("", "", t.title, t.day), day, Known("", b.name, t.day)) }.singleOrNull()?.let { b -> all.firstOrNull { it.id == b.who.id } }
    }

    /** The event is the birthday of [k]: it has the whole name, or on the same day the first name. */
    private fun same(e: Event, day: LocalDate, k: Known): Boolean {
        val said = People.words(e.title); val name = People.words(k.name).ifEmpty { return false }
        return name.size > 1 && said.containsAll(name) || day.toString() == k.day && name[0] in said
    }

    /** The words of the name whose birthday the event is, else of its title. */
    private fun name(e: Event): List<String> = GiftStop.person(e.title).let { People.words(it) }.ifEmpty { listOf(e.title.trim().lowercase()) }

    private fun date(value: String): LocalDate? = value.take(10).let { runCatching { LocalDate.parse(it) }.getOrNull() }

    /**
     * One row for each birthday. That of somebody in Your people, [people], stands for the same one in a calendar, and the same one in two
     * calendars is one. What was skipped or stopped for one of them is so for all. On the day before and on the day itself Your turn has the
     * birthday of a person, so there is no gift row any more.
     */
    fun rows(events: List<Event>, pickedCalendars: Set<String>, states: List<State>, today: String, people: List<Known> = emptyList()): List<Row> {
        val now = date(today) ?: return emptyList()
        val skipped = states.filter { it.state == ShopGift.SKIP }.map { it.eventKey to it.day }.toSet()
        val stopped = states.filter { it.state == ShopGift.STOP }.map { it.eventKey }.toSet()
        val out = ArrayList<Row>()
        fun add(keys: List<String>, title: String, day: LocalDate) {
            if (now.isBefore(day.minusDays(14)) || keys.any { it in stopped || (it to "$day") in skipped }) return
            // The one that has a gift list already goes on with it.
            val key = keys.firstOrNull { k -> states.any { it.eventKey == k } } ?: keys.first()
            val person = states.lastOrNull { it.eventKey == key && it.day == "$day" && it.person.isNotBlank() }?.person.orEmpty()
            out += Row(key, ShopGift.BIRTHDAY, title, "A gift: $title, ${ShopText.day(day)}", "$day", "$day", person)
        }
        // Someone born on 29 February has their birthday on the 28th in other years, as in Your people.
        val yearly = events.filter { it.allDay && it.yearly && it.calendar in pickedCalendars && it.title.isNotBlank() }.mapNotNull { e -> date(e.day)?.let { People.next("$it", now) }?.let { e to it } }
        for (k in people) { val day = date(k.day) ?: continue
            if (now < day.minusDays(1)) add(listOf(k.key) + yearly.filter { (e, d) -> same(e, d, k) }.map { key(it.first) }, "${k.name}'s birthday", day)
        }
        yearly.filter { (e, d) -> people.none { same(e, d, it) } }.groupBy { it.second }.forEach { (day, all) ->
            // "Anna's birthday" and "Geburtstag von Anna Keller" are one, unless two of a longer name are on that day.
            val full = all.map { name(it.first) }.distinct()
            all.groupBy { (e, _) -> name(e).let { n -> full.filter { it.size > n.size && it.take(n.size) == n }.singleOrNull() ?: n } }.values.forEach { l -> add(l.map { key(it.first) }, l.maxBy { name(it.first).size }.first.title, day) }
        }
        var christmas = LocalDate.of(now.year, 12, 25)
        if (christmas.isBefore(now)) christmas = LocalDate.of(now.year + 1, 12, 25)
        val start = LocalDate.of(christmas.year, 12, 1)
        if (pickedCalendars.isNotEmpty() && !now.isBefore(start) && !now.isAfter(christmas) && END_KEY !in stopped && (END_KEY to christmas.toString()) !in skipped) {
            val person = states.lastOrNull { it.eventKey == "christmas" && it.day == christmas.toString() && it.person.isNotBlank() }?.person.orEmpty()
            out += Row(END_KEY, ShopGift.CHRISTMAS, END_TITLE, END_LABEL, christmas.toString(), christmas.toString(), person)
        }
        return out.sortedWith(compareBy({ it.day }, { it.title }, { it.eventKey }))
    }
}

/** The row menu choice that stops an occasion for good, its undo line, and its name in Settings. Tested against `shopping.json["giftStop"]`. */
object GiftStop {
    data class Words(val person: String, val menu: String, val said: String, val listed: String)

    // "<name>'s birthday", as the iPhone Birthdays calendar has it, or one of the other shapes that [PeopleTake] knows, as "Geburtstag Anna".
    private val possessive = Regex("""^\s*(.+?)\s*['\u2019]s\s+birthday\s*$""", RegexOption.IGNORE_CASE)

    fun person(title: String): String = possessive.find(title)?.groupValues?.get(1)?.trim() ?: PeopleTake.whose(title).orEmpty()

    fun of(occasion: String, title: String): Words {
        if (occasion == ShopGift.CHRISTMAS) return Words("", "Stop end-of-year reminders", "No more end-of-year reminders", GiftDays.END_LABEL)
        val who = person(title)
        return if (who.isNotEmpty()) Words(who, "No gifts for $who", "No more gift reminders for $who", who)
        else Words("", "Stop reminding me about this", "No more gift reminders for this", title)
    }
}

/** The gifts suggestion kind, under the shared quiet suggestion rules. */
object GiftOffer {
    fun decide(ledger: SuggestionLedger, context: SuggestionContext, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): SuggestionDecision =
        SuggestionRules.evaluate(ledger, SuggestionKind.Gifts, context, nowMs, zone)
}

internal fun ShopGift.listKey(): String = if (eventKey.isNotBlank()) eventKey else "list:$occasion:${title.lowercase()}:${person.lowercase()}"

/** A gift occasion as a list is known: a calendar event, Christmas, or a named list by hand. */
@Serializable
data class GiftTarget(
    val occasion: String = "",
    val title: String = "",
    val day: String = "",
    val eventKey: String = "",
    val person: String = "",
) {
    fun key(): String = eventKey.ifBlank { "list:$occasion:${title.lowercase()}:${person.lowercase()}" }
}

data class GiftCalendarInfo(val id: Long, val name: String, val account: String = "", val ticked: Boolean = false)

object GiftIdeas {
    const val ASK = "Gift ideas for"
    fun message(target: GiftTarget): String {
        val title = target.title.ifBlank { "a gift" }
        return when {
            target.occasion == ShopGift.CHRISTMAS -> "Gift ideas for the end of the year"
            target.day.isNotBlank() -> "Gift ideas for $title on ${ShopText.day(target.day)}"
            else -> "Gift ideas for $title"
        }
    }

    /** What the user wrote that [name] likes or does not like, in one line. */
    fun about(name: String, likes: List<String>): String = if (likes.isEmpty()) "" else "What $name likes, or does not, as the user wrote it in ${People.NAME}: ${likes.joinToString("; ")}\n"

    /** Whom a gift is for, as [target] names them. */
    fun whom(target: GiftTarget): String = target.person.ifBlank { GiftStop.person(target.title) }.ifBlank { target.title }

    /** The gift list and earlier ideas, at the tail of the first message as an attachment is. [likes] is what Your people has of the person. */
    fun tail(target: GiftTarget, rows: List<ShopGift>, likes: List<String> = emptyList()): String {
        val key = target.key()
        val mine = rows.filter { it.state != ShopGift.SKIP && it.idea.isNotBlank() }.filter {
            if (target.eventKey.isNotBlank()) it.eventKey == target.eventKey else it.listKey() == key
        }
        val heading = when {
            target.occasion == ShopGift.CHRISTMAS -> GiftDays.END_TITLE
            target.day.isNotBlank() -> "${target.title} on ${ShopText.day(target.day)}"
            else -> target.title
        }
        val list = if (mine.isEmpty()) "No ideas are on this gift list yet." else mine.joinToString("\n") { g ->
            val price = if (g.price.isNotBlank()) ", ${g.price}" else ""
            "- ${g.idea}$price (${GiftListRules.stateLabel(g.state)})"
        }
        return "\n\n<gift_context>\nGift list for $heading, from Your shopping:\n$list\n${about(whom(target), likes)}</gift_context>"
    }
}

@Serializable
data class ShopIdeasNote(
    val kind: String = "ideas",
    val forWhom: String = "",
    val ideas: List<Idea> = emptyList(),
    val occasion: String = "",
    val title: String = "",
    val day: String = "",
    val eventKey: String = "",
    val person: String = "",
    val at: Long = 0,
) {
    @Serializable
    data class Idea(
        val idea: String = "",
        val price: String = "",
        val link: String = "",
        val kept: Boolean = false,
        val giftId: String = "",
        /** Who gave the link, a word of [FoundLinks.From]. Empty also on a card from before this was checked. */
        val from: String = "",
    ) {
        /** Where the card's Open goes, or empty. */
        val opens: String get() = link.takeIf { GiftPage.web(it) && (from.isNotEmpty() || !ShopLinks.isSearch(it)) }.orEmpty()
        val byHand: Boolean get() = from == FoundLinks.From.PERSON.word
        /** The price as the assistant gave it, and what it rests on. */
        val priceLine: String get() = when {
            price.isBlank() -> ""
            from == FoundLinks.From.SEARCH.word -> "$price from a web search"
            else -> "${if (price.first().isDigit()) "About " else ""}$price, an estimate"
        }
    }
    fun encode(): String = Json.encodeToString(this)
    fun target(): GiftTarget = GiftTarget(occasion, title, day, eventKey, person)
    companion object {
        const val KIND = "shop_ideas"
        fun of(text: String): ShopIdeasNote? = runCatching { Json.decodeFromString<ShopIdeasNote>(text) }.getOrNull()
    }
}

/** The blocks of a gift list, one per occasion, newest day first. */
object GiftListRules {
    data class Block(
        val key: String,
        val occasion: String,
        val title: String,
        val day: String,
        val person: String,
        val rows: List<ShopGift>,
    ) {
        val heading: String get() = if (day.isNotBlank()) "$title, ${ShopText.day(day)}" else title
    }

    fun stateLabel(state: String): String = when (state) {
        ShopGift.BOUGHT -> "Bought"
        ShopGift.GIVEN -> "Given"
        else -> "Idea"
    }

    fun blocks(rows: List<ShopGift>): List<Block> {
        val ideas = rows.filter { it.state != ShopGift.SKIP && it.state != ShopGift.STOP && it.idea.isNotBlank() }
        return ideas.groupBy { it.listKey() }.values.map { g ->
            val first = g.minByOrNull { it.createdAt } ?: g.first()
            // Lists from before the neutral name still say "Christmas" in their title.
            val title = if (first.occasion == ShopGift.CHRISTMAS) GiftDays.END_TITLE else first.title.ifBlank { first.person }
            Block(first.listKey(), first.occasion, title, first.day, first.person, g.sortedWith(compareBy({ it.createdAt }, { it.id })))
        }.sortedWith(compareByDescending<Block> { if (it.day.isBlank()) "0000-00-00" else it.day }.thenBy { it.title })
    }
}
