package app.caboose.shop

import java.time.Duration
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Whether a kept purchase is an order, food or a ride (docs/design/shopping.md, Food and rides). The decision model's booking answer
 * marks each mail; code then checks what the model cannot fake: no parcel, no return time, all within one day. Shared cases:
 * `spendKinds` and `spendWord`.
 */
object Spend {
    /** The entry kind that keeps one mail's mark. */
    const val KIND = "spend"
    const val PARCEL = "parcel"
    const val PERSON = "person"
    const val RETURNS = "returns"
    const val DAYS = "days"

    data class Result(val kind: String, val why: String)

    fun of(marks: List<String>, times: List<String>, expected: String, returnDays: Int, word: String): Result {
        if (word.isNotBlank()) return Result(word, PERSON)
        val food = marks.count { it == ShopPage.FOOD }
        val ride = marks.count { it == ShopPage.RIDE }
        if (food + ride == 0) return Result(ShopPage.ORDER, "")
        if (PARCEL in marks) return Result(ShopPage.ORDER, PARCEL)
        if (returnDays > 0) return Result(ShopPage.ORDER, RETURNS)
        val at = times.mapNotNull { ShopText.dateTime(it) }.sorted()
        if (at.size > 1 && Duration.between(at.first(), at.last()) > Duration.ofDays(1)) return Result(ShopPage.ORDER, DAYS)
        val first = at.firstOrNull()?.toLocalDate()
        val exp = ShopText.date(expected)
        if (first != null && exp != null && exp > first) return Result(ShopPage.ORDER, DAYS)
        return Result(if (ride > food) ShopPage.RIDE else ShopPage.FOOD, "")
    }

    data class Word(val sender: String, val kind: String, val by: String, val at: Long)

    /** The person's newest word for purchases from [sender], or empty. */
    fun word(pages: List<Word>, sender: String): String {
        if (sender.isBlank()) return ""
        return pages.filter { it.sender == sender && it.by == ShopPage.BY_PERSON }.maxByOrNull { it.at }?.kind.orEmpty()
    }
}

/** The Food and rides part of Your shopping, its screen and its link in a trip. Shared cases: `spendTitle`, `spendMonths`, `spendTrip`, `spendMoved`. */
object FoodRides {
    const val TITLE = "Food and rides"
    const val NOTE = "Only amounts the mails state are counted."

    data class Item(val kind: String, val day: String, val cents: Long, val currency: String, val id: Long = 0)
    data class Line(val name: String, val qty: Int)
    data class Month(val key: String, val label: String, val counts: String, val total: String, val items: List<Item>)
    data class Row(val title: String, val line: String)

    private val monthFmt = DateTimeFormatter.ofPattern("MMMM", Locale.ENGLISH)

    fun title(kind: String, items: List<Line>, to: String, shop: String): String {
        if (kind == ShopPage.RIDE && to.isNotBlank()) return "Ride to ${to.trim()}"
        val named = items.filter { it.name.isNotBlank() }.map { if (it.qty > 1) "${it.qty} ${it.name.trim()}" else it.name.trim() }
        if (named.isNotEmpty()) return if (named.size <= 2) named.joinToString(", ") else named.take(2).joinToString(", ") + " and ${named.size - 2} more"
        val s = shop.trim()
        return when {
            kind == ShopPage.RIDE && s.isNotEmpty() -> "Ride with $s"
            kind == ShopPage.RIDE -> "Ride"
            s.isNotEmpty() -> "Food from $s"
            else -> "Food delivery"
        }
    }

    fun counts(food: Int, ride: Int): String = listOfNotNull(
        food.takeIf { it > 0 }?.let { if (it == 1) "1 food delivery" else "$it food deliveries" },
        ride.takeIf { it > 0 }?.let { if (it == 1) "1 ride" else "$it rides" },
    ).joinToString(", ")

    fun total(items: List<Item>): String {
        val known = items.filter { it.cents >= 0 && it.currency.isNotBlank() }
            .groupBy { it.currency.uppercase() }.toSortedMap()
            .map { (cur, l) -> ShopText.money(l.sumOf { it.cents }, cur) }
        val unknown = items.filter { it.cents >= 0 && it.currency.isBlank() }
            .map { "${ShopText.money(it.cents, "").trimEnd { c -> c.isWhitespace() || c == '\u00A0' }}, ${app.caboose.folders.BillTotals.NO_COIN}" }
        return (known + unknown).joinToString(", ")
    }

    fun months(items: List<Item>, today: String): List<Month> {
        val now = ShopText.date(today) ?: LocalDate.now()
        return items.mapNotNull { i -> ShopText.date(i.day)?.let { it to i } }.groupBy { (d, _) -> d.withDayOfMonth(1) }.toSortedMap(compareByDescending { it })
            .map { (first, pairs) ->
                val l = pairs.sortedByDescending { it.first }.map { it.second }
                val label = first.format(monthFmt) + if (first.year != now.year) " ${first.year}" else ""
                Month(first.toString().take(7), label, counts(l.count { it.kind == ShopPage.FOOD }, l.count { it.kind == ShopPage.RIDE }), total(l), l)
            }
    }

    fun row(items: List<Item>, today: String): Row? {
        val m = months(items, today).firstOrNull() ?: return null
        val now = ShopText.date(today) ?: LocalDate.now()
        val current = m.key == now.toString().take(7)
        val line = if (m.total.isEmpty()) "" else if (current) "${m.total} so far" else m.total
        return Row("${m.label}: ${m.counts}", line)
    }

    fun within(items: List<Item>, from: String, to: String): List<Item> {
        val a = ShopText.date(from) ?: return emptyList()
        val b = ShopText.date(to) ?: a
        return items.filter { i -> ShopText.date(i.day)?.let { it >= a && it <= b } == true }
    }

    fun trip(items: List<Item>, from: String, to: String): String? {
        val l = within(items, from, to)
        if (l.isEmpty()) return null
        val t = total(l)
        return "Food and rides on this trip: ${l.size}" + if (t.isNotEmpty()) ", $t" else ""
    }

    fun moved(n: Int): String = "$n moved to Food and rides"
}
