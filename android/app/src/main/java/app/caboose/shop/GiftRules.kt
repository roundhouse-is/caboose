package app.caboose.shop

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

    private fun date(value: String): LocalDate? = value.take(10).let { runCatching { LocalDate.parse(it) }.getOrNull() }

    fun rows(events: List<Event>, pickedCalendars: Set<String>, states: List<State>, today: String): List<Row> {
        val now = date(today) ?: return emptyList()
        if (pickedCalendars.isEmpty()) return emptyList()
        val skipped = states.filter { it.state == ShopGift.SKIP }.map { it.eventKey to it.day }.toSet()
        val out = ArrayList<Row>()
        for (e in events) {
            if (!e.allDay || !e.yearly || e.calendar !in pickedCalendars || e.title.isBlank()) continue
            val start = date(e.day) ?: continue
            fun occurrence(year: Int): LocalDate? = runCatching { LocalDate.of(year, start.monthValue, start.dayOfMonth) }.getOrNull()
            var occ = occurrence(now.year) ?: continue
            if (occ.isBefore(now)) occ = occurrence(now.year + 1) ?: continue
            if (now.isBefore(occ.minusDays(14)) || now.isAfter(occ)) continue
            val key = e.calendar + ":" + e.id
            if ((key to occ.toString()) in skipped) continue
            val person = states.lastOrNull { it.eventKey == key && it.day == occ.toString() && it.person.isNotBlank() }?.person.orEmpty()
            out += Row(key, ShopGift.BIRTHDAY, e.title, "A gift: ${e.title}, ${ShopText.day(occ)}", occ.toString(), occ.toString(), person)
        }
        var christmas = LocalDate.of(now.year, 12, 25)
        if (christmas.isBefore(now)) christmas = LocalDate.of(now.year + 1, 12, 25)
        val start = LocalDate.of(christmas.year, 12, 1)
        if (!now.isBefore(start) && !now.isAfter(christmas) && ("christmas" to christmas.toString()) !in skipped) {
            val person = states.lastOrNull { it.eventKey == "christmas" && it.day == christmas.toString() && it.person.isNotBlank() }?.person.orEmpty()
            out += Row("christmas", ShopGift.CHRISTMAS, "Christmas", "Christmas gifts", christmas.toString(), christmas.toString(), person)
        }
        return out.sortedWith(compareBy({ it.day }, { it.title }, { it.eventKey }))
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
        val title = target.title.ifBlank { if (target.occasion == ShopGift.CHRISTMAS) "Christmas" else "a gift" }
        return when {
            target.occasion == ShopGift.CHRISTMAS -> "Gift ideas for Christmas"
            target.day.isNotBlank() -> "Gift ideas for $title on ${ShopText.day(target.day)}"
            else -> "Gift ideas for $title"
        }
    }

    /** The gift list and earlier ideas, at the tail of the first message as an attachment is. */
    fun tail(target: GiftTarget, rows: List<ShopGift>): String {
        val key = target.key()
        val mine = rows.filter { it.state != ShopGift.SKIP && it.idea.isNotBlank() }.filter {
            if (target.eventKey.isNotBlank()) it.eventKey == target.eventKey else it.listKey() == key
        }
        val heading = when {
            target.occasion == ShopGift.CHRISTMAS -> "Christmas"
            target.day.isNotBlank() -> "${target.title} on ${ShopText.day(target.day)}"
            else -> target.title
        }
        val list = if (mine.isEmpty()) "No ideas are on this gift list yet." else mine.joinToString("\n") { g ->
            val price = if (g.price.isNotBlank()) ", ${g.price}" else ""
            "- ${g.idea}$price (${GiftListRules.stateLabel(g.state)})"
        }
        return "\n\n<gift_context>\nGift list for $heading, from Your shopping:\n$list\n</gift_context>"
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
    )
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
        val ideas = rows.filter { it.state != ShopGift.SKIP && it.idea.isNotBlank() }
        return ideas.groupBy { it.listKey() }.values.map { g ->
            val first = g.minByOrNull { it.createdAt } ?: g.first()
            Block(first.listKey(), first.occasion, first.title.ifBlank { first.person }, first.day, first.person, g.sortedWith(compareBy({ it.createdAt }, { it.id })))
        }.sortedWith(compareByDescending<Block> { if (it.day.isBlank()) "0000-00-00" else it.day }.thenBy { it.title })
    }
}
