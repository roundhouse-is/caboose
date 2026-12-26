package app.caboose.shop

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * The rules of a price watch, without Android, so the iPhone has the same ones: the shared cases are in price-watch.json. A total is the
 * price with delivery where the shop states it. See docs/design/watch-by-one-tap.md.
 */
object WatchRules {
    /** Pages that Caboose picks by itself, and with those the person adds. */
    const val PICKS = 6
    const val MOST = 10
    /** How far under the lowest price a price has to fall, in percent, when the person named none. */
    const val PERCENT = 5
    /** Days of record before a price can be the lowest. */
    const val RECORD_DAYS = 7
    private const val WEEK = 7L

    // ---- one product, or a kind of thing ----

    const val ONE = "one"
    const val EACH = "each"
    /** Also in WatchRules.swift. */
    const val KIND_QUESTION = "Do the person's words name one exact product, so that every shop would sell the very same thing for them? " +
        "A model name or a product name with its maker is exact. A kind of thing with its colour, size or material is not exact, because shops sell many different ones. Answer yes or no."
    const val WIDE_QUESTION = "Do the words name only a very wide kind of thing, so that shops would show many quite different things for them? " +
        "Something for the kitchen is wide. A blue rain cape in size M is not. Answer yes or no."
    const val SURE = 0.6

    /** [chance] that the words name one exact product. Null: nobody answered, and each find stands for itself. */
    fun kind(chance: Double?): String = when { chance == null -> ""; chance >= SURE -> ONE; else -> EACH }

    // ---- what counts as a drop ----

    /**
     * One check of a page. [item], the price without delivery, is what stands on the page. [sent]: the shop stated the delivery, so that
     * [total] has it. [sold]: the shop said that it is sold out.
     */
    data class Check(val day: String, val total: Long, val sold: Boolean = false, val item: Long = total, val sent: Boolean = true, val currency: String = "EUR") {
        /** What is compared with [other]: the sum with delivery only when both have it. */
        fun beside(other: Check): Long = if (sent && other.sent) total else item
    }
    /** A watched page with its checks, the newest last. [told]: the totals of its earlier drops. [void]: the shop's own record denies the discount. */
    data class Page(val id: String, val checks: List<Check>, val told: List<Long> = emptyList(), val void: Boolean = false)
    /** [low]: the price without delivery of the lowest check before this one. [price]: it reached the price of the person. [sent]: its total has the delivery. */
    data class Drop(val id: String, val total: Long, val low: Long, val price: Boolean, val sent: Boolean = true)

    /**
     * The pages that got cheaper with the check of [today]. One product is compared with the lowest price at any of its shops, and is told
     * at the cheapest one. Of a kind of thing each item is compared with itself. With a [target] of the person only that counts, and only
     * for pages in its [currency]. Prices in two currencies are never compared.
     */
    fun drops(kind: String, pages: List<Page>, target: Long, today: String, currency: String = "EUR"): List<Drop> =
        (if (kind == ONE) pages.groupBy { it.checks.lastOrNull()?.currency }.values else pages.map { listOf(it) }).mapNotNull { unit(it, target, today, currency) }

    private fun unit(pages: List<Page>, target: Long, today: String, currency: String): Drop? {
        fun fresh(p: Page) = p.checks.lastOrNull()?.day == today
        val best = pages.filter { fresh(it) && !it.checks.last().sold && !it.void }.minByOrNull { it.checks.last().total } ?: return null
        val now = best.checks.last()
        fun before(p: Page) = (if (fresh(p)) p.checks.dropLast(1) else p.checks).filter { !it.sold && it.currency == now.currency }
        val earlier = pages.flatMap(::before)
        val low = earlier.minByOrNull { it.beside(now) } ?: return null
        if (pages.any { now.total in it.told }) return null
        if (target >= 0) {
            val was = pages.mapNotNull { before(it).lastOrNull()?.beside(now) }.min()
            return if (now.currency == currency && now.total <= target && was > target) Drop(best.id, now.total, low.item, true, now.sent) else null
        }
        val since = earlier.minOf { it.day }
        if (ChronoUnit.DAYS.between(LocalDate.parse(since), LocalDate.parse(today)) < RECORD_DAYS) return null
        return if (earlier.all { now.beside(it) * 100 <= it.beside(now) * (100 - PERCENT) }) Drop(best.id, now.total, low.item, false, now.sent) else null
    }

    /** The currency in which the pages of a watch are compared: that of the person's price, else that of most [pages]. */
    fun unit(target: String, pages: List<String>): String =
        target.ifEmpty { pages.groupingBy { it }.eachCount().entries.maxByOrNull { it.value }?.key.orEmpty() }

    // ---- the words of the notice ----

    /** What a notice says of a drop, in prices without delivery, as the page of the shop has them. [low] is -1 when there is none to name, [target] the price of the person or -1, [piece] the unit of a pack that got cheaper. [sent]: the shop stated the delivery. [page]: the page's own title, see [title]. */
    data class Told(val name: String, val shop: String, val price: Long, val low: Long, val currency: String = "EUR", val target: Long = -1, val piece: String = "", val sent: Boolean = true, val page: String = "")

    /** The drop that a notice and a row name: the one that fell most, as a share of its own lowest price. */
    fun <X> biggest(all: List<X>, of: (X) -> Told): X? = all.maxByOrNull { x -> of(x).let { if (it.low > it.price) (it.low - it.price).toDouble() / it.low else 0.0 } }

    private val counts = listOf("One", "Two", "Three", "Four", "Five", "Six", "Seven", "Eight", "Nine", "Ten")
    private const val NAME = 45
    private const val PAGE = 100

    /** A name short enough that the price behind it is seen. */
    fun short(name: String, most: Int = NAME): String {
        if (name.length <= most) return name
        val cut = name.take(most)
        return cut.substringBeforeLast(' ', cut).trimEnd(' ', ',', ';', '-') + "..."
    }

    /** The [title] of a shop's page when it is not the name that was [asked] for, since the shop may sell more or less than that. */
    fun title(asked: String, title: String, host: String): String {
        fun signs(s: String) = s.lowercase().filter(Char::isLetterOrDigit)
        return title.takeIf { signs(it).isNotEmpty() && signs(it) != signs(asked) && !it.equals(host, true) }.orEmpty()
    }

    fun notice(all: List<Told>): Pair<String, String> {
        val d = biggest(all) { it } ?: return "" to ""
        val why = when {
            d.piece.isNotEmpty() -> " Cheaper per ${d.piece} than last time."
            d.low > d.price -> " Its lowest price until now was ${ShopText.money(d.low, d.currency)}."
            d.target >= 0 -> " You asked for ${ShopText.money(d.target, d.currency)} or less."
            else -> ""
        }
        val more = when (val n = all.size - 1) { 0 -> ""; 1 -> " One more item got cheaper."; else -> " ${counts.getOrNull(n - 1) ?: "$n"} more items got cheaper." }
        return "${short(d.name)}: ${ShopText.money(d.price, d.currency)}" to "At ${d.shop}${if (d.page.isEmpty()) "" else " as \"${short(d.page, PAGE)}\""}${if (d.target >= 0 && !d.sent) ", delivery not stated" else ""}.$why$more"
    }

    /** The row of a watch in Your turn, for its biggest drop. */
    fun turnTitle(d: Told): String = "Cheaper: ${short(d.name)}, ${ShopText.money(d.price, d.currency)}"

    // ---- which finds are watched ----

    data class Find(val url: String, val total: Long, val closed: Boolean = false)

    /** The finds that are watched when [have] pages are already: those whose site allows a daily check first, then the cheapest. */
    fun choose(finds: List<Find>, have: Int): List<String> =
        finds.sortedWith(compareBy({ it.closed }, { it.total })).take((PICKS - have).coerceAtLeast(0)).map { it.url }

    // ---- looking for more ----

    const val FOUND = "found"
    const val NOTHING = "nothing"
    const val REFUSED = "refused"

    /** The day of the next look and how many looks in a row found nothing. */
    fun next(outcome: String, empty: Int, today: String): Pair<String, Int> {
        val day = LocalDate.parse(today)
        return when (outcome) {
            FOUND -> "${day.plusDays(WEEK)}" to 0
            NOTHING -> "${day.plusDays(if (empty == 0) 1 else WEEK)}" to empty + 1
            else -> "${day.plusDays(1)}" to empty
        }
    }

    /** A watch that may look for more. [bare]: it has no page. [gap]: a page of it is gone since its last look. */
    data class Waits(val id: String, val next: String, val bare: Boolean = false, val gap: Boolean = false)

    /** The one watch whose turn it is, or empty. A page that is gone does not wait for the week to end. */
    fun turn(all: List<Waits>, today: String): String =
        all.filter { it.gap || it.next <= today }.sortedWith(compareBy({ !(it.bare || it.gap) }, { it.next })).firstOrNull()?.id.orEmpty()

    /** A page that is gone leaves its watch when it is still gone on the next day. */
    fun leaves(goneSince: String, today: String): Boolean = goneSince < today

    // ---- what the page and the row say ----

    enum class Shows { ITEMS, LOOKING, BROAD, OFF, SILENT, NONE, DOUBT, LINK }
    const val BROAD = "broad"
    const val SILENT = "silent"
    /** Written when a look starts and replaced when it ends: what a look leaves that was cut short. It goes on by itself. */
    const val STOPPED = "stopped"
    /** Web search was off. The look starts as soon as it is on. */
    const val OFF = "off"

    /** [on] watched pages and [doubts] that wait for the person. [link]: only the page of a link is watched, and [fault] is why it cannot be read. */
    fun shows(on: Int, doubts: Int, live: Boolean, fault: String, searchOn: Boolean, link: Boolean): Shows = when {
        on > 0 -> Shows.ITEMS
        live || (searchOn || link) && (fault == STOPPED || fault == OFF) -> Shows.LOOKING
        link && fault != STOPPED && fault != OFF && fault.isNotEmpty() -> Shows.LINK
        fault == BROAD -> Shows.BROAD
        doubts > 0 -> Shows.DOUBT
        !searchOn -> Shows.OFF
        fault == SILENT -> Shows.SILENT
        else -> Shows.NONE
    }

    fun many(kind: String, n: Int): String = if (kind == ONE) (if (n == 1) "1 shop" else "$n shops") else if (n == 1) "1 item" else "$n items"
    fun head(kind: String, n: Int): String = if (n == 1) "Watching ${many(kind, n)}" else "Cheapest of ${many(kind, n)}"
    fun rest(kind: String): String = if (kind == ONE) "Other shops" else "Other items"
    fun looking(read: Int, pages: Int): String = if (pages > 0) "Looking in shops, $read of $pages ${if (pages == 1) "page" else "pages"} read" else "Searching the web"

    /** The line of a watch in Your shopping. [price] is that of the cheapest, or empty. */
    fun row(kind: String, n: Int, price: String, shop: String): String = when {
        price.isEmpty() -> "No price yet, ${many(kind, n)}"
        n == 1 -> "$price at $shop"
        kind == ONE -> "$price at $shop, ${many(kind, n)}"
        else -> "From $price, ${many(kind, n)}"
    }

    /** The same on a card in a chat, with the shop to go to. */
    fun chat(kind: String, n: Int, price: String, shop: String): String =
        if (price.isEmpty() || n == 1) row(kind, n, price, shop) else "$price at $shop, the cheapest of ${many(kind, n)}"
}
