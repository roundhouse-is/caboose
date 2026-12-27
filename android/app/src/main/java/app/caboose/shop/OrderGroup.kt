package app.caboose.shop

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Which mails, and which kept orders, are one order. Mails about one order, its confirmation, payment, packing, shipping and delivery, are
 * one order that shows its latest state. Shared cases are in `shopping.json`, `orderGroups`.
 */
object OrderGroup {
    /** What one mail says, or what one kept order holds. [day] is YYYY-MM-DD. A [delivery] piece is a carrier's notice. [received]: the day the person has it, or blank. */
    data class Piece(val id: String, val shop: String, val number: String, val item: String, val day: String, val parcel: String = "", val delivery: Boolean = false, val doubt: Boolean = false, val received: String = "")
    /** One order: its pieces oldest first, the first shop, number and item named, and its first day. */
    data class Group(val ids: List<String>, val shop: String, val number: String, val item: String, val day: String, val doubt: Boolean)
    /** [left] are the delivery pieces that match no order. */
    data class Result(val groups: List<Group>, val left: List<String>)

    /** A close day: mails about one order without its number come within this many days of each other. */
    private const val CLOSE_DAYS = 21L

    private fun key(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
    private fun near(a: String, b: String): Boolean {
        val x = key(a); val y = key(b)
        return x.isNotEmpty() && y.isNotEmpty() && (x == y || x in y || y in x)
    }
    private fun shopsAgree(a: String, b: String) = key(a).isEmpty() || key(b).isEmpty() || near(a, b)
    private fun close(a: String, b: String): Boolean {
        val x = runCatching { LocalDate.parse(a.take(10)) }.getOrNull() ?: return false
        val y = runCatching { LocalDate.parse(b.take(10)) }.getOrNull() ?: return false
        return kotlin.math.abs(ChronoUnit.DAYS.between(x, y)) <= CLOSE_DAYS
    }

    private fun after(a: Piece, b: Piece) = a.received.isNotEmpty() && b.day.take(10) > a.received

    /** Two pieces of one order: the same number at the same shop, else one parcel, else the same shop and item on close days. */
    fun same(a: Piece, b: Piece): Boolean {
        if (a.number.isNotBlank() && b.number.isNotBlank()) return key(a.number) == key(b.number) && shopsAgree(a.shop, b.shop)
        if (a.parcel.isNotBlank() && key(a.parcel) == key(b.parcel)) return true
        // Who has the first and buys the same again has a new order. A mail without a number says too little for one: it stays with the first.
        if (after(a, b) && b.number.isNotBlank() || after(b, a) && a.number.isNotBlank()) return false
        return near(a.shop, b.shop) && near(a.item, b.item) && close(a.day, b.day)
    }

    private fun joins(members: List<Piece>, p: Piece): Boolean {
        val number = members.firstOrNull { it.number.isNotBlank() }?.number.orEmpty()
        if (p.delivery) {
            if (p.number.isNotBlank() && key(p.number) == key(number)) return true
            return p.parcel.isNotBlank() && members.any { key(it.parcel) == key(p.parcel) }
        }
        if (number.isNotBlank() && p.number.isNotBlank() && key(number) != key(p.number)) return false
        return members.any { same(it, p) }
    }

    fun group(pieces: List<Piece>): Result {
        val sorted = pieces.withIndex().sortedWith(compareBy({ it.value.day }, { it.index })).map { it.value }
        val groups = ArrayList<MutableList<Piece>>()
        for (p in sorted.filter { !it.delivery }) {
            // An order that is still on its way comes before one that the person had by then.
            val fits = groups.filter { joins(it, p) }
            val g = fits.firstOrNull { it.none { m -> after(m, p) } } ?: fits.firstOrNull()
            if (g != null) g += p else groups += mutableListOf(p)
        }
        val left = ArrayList<String>()
        for (p in sorted.filter { it.delivery }) {
            val g = groups.firstOrNull { joins(it, p) }
            if (g != null) g += p else left += p.id
        }
        val out = groups.map { g ->
            val number = g.firstOrNull { it.number.isNotBlank() }?.number.orEmpty()
            Group(g.map { it.id }, g.firstOrNull { !it.delivery && it.shop.isNotBlank() }?.shop.orEmpty(), number,
                g.firstOrNull { it.item.isNotBlank() }?.item.orEmpty(), g.first().day, number.isBlank() || g.any { it.doubt })
        }
        return Result(out, left)
    }
}

/**
 * The card of found orders. Every row has a tick the person can change; the count line counts the rows shown. Shared cases are in `shopping.json`, `findCard`.
 */
/** The question on Your shopping whether to look for orders in the mail, before any were found. */
object FindAsk {
    /** [one] names the only working mailbox, null when there are several. */
    fun title(one: String?, hasOrders: Boolean): String = when {
        one != null -> "Find your orders in $one?"
        hasOrders -> "Find your other orders in your mail?"
        else -> "Find your orders in your mail?"
    }

    /** Find them needs a mailbox: the only one, or one of several that works and that the person turned on. All start off. */
    fun ready(one: Boolean, working: List<String>, chosen: Set<String>): Boolean = one || working.any { it in chosen }
}

object FindCard {
    data class Row(val id: String, val doubt: Boolean)

    fun heading(rows: List<Row>): String {
        val n = rows.size
        return "${if (n == 1) "1 order" else "$n orders"} found in your mail"
    }

    /** The keep button says how many orders it keeps. */
    fun keepLabel(n: Int) = when (n) { 0 -> "Keep these"; 1 -> "Keep 1 order"; else -> "Keep $n orders" }

    /** Sure rows start ticked, the ones under Not sure about do not. */
    fun ticked(rows: List<Row>): Set<String> = rows.filter { !it.doubt }.map { it.id }.toSet()
}
