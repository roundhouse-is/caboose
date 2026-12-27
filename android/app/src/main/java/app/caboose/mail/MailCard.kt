package app.caboose.mail

import app.caboose.folders.FolderCheck
import app.caboose.folders.FolderEntry
import app.caboose.folders.Leg
import java.time.LocalDate

/**
 * "What this mail adds": the rows of the card on top of a kept mail, each one an entry of the folder or a field of its booking data, in
 * Caboose's words and with no model. Pure, and the same on both phones; the cases are in `mail-view.json`.
 */
object MailCard {
    /** [quote] is the sentence of the mail that the row rests on, [note] the line for booking data that differs from it, [compare] a row that does not agree with its sentence. */
    data class Row(val label: String, val value: String, val quote: String = "", val note: String = "", val compare: Boolean = false)

    data class Card(val rows: List<Row> = emptyList(), val copyLabel: String = "", val copy: String = "", val map: String = "", val call: String = "") {
        val empty get() = rows.isEmpty()
    }

    /** [address] with the only places a line may break: after the at sign and before a dot. Zero-width, so copying and reading give the address. */
    fun breakable(address: String) = address.replace("@", "@\u200b").replace(".", "\u200b.")

    private val inWords = Regex("[^\\s@]+@[^\\s@]+")
    /** [words] with each address in them [breakable]. */
    fun breaksIn(words: String) = inWords.replace(words) { breakable(it.value) }

    private const val MOST = 6
    private val days = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    private val months = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    /** "Sun 27 Dec 2026, 10:00" from 2026-12-27T10:00, or the day alone. */
    fun at(value: String, day: LocalDate? = null): String {
        val d = FolderCheck.date(value) ?: day ?: return value.removePrefix("T")
        val t = FolderCheck.time(value)
        return "${days[d.dayOfWeek.value - 1]} ${d.dayOfMonth} ${months[d.monthValue - 1]} ${d.year}" + (t?.let { ", $it" } ?: "")
    }

    private fun money(es: List<FolderEntry>): String? = es.firstOrNull { it.kind == "money" }?.let { e ->
        e.value + if (Regex("(?i)\\bpaid\\b").containsMatchIn(e.label + " " + e.words + " " + e.quote)) ", paid" else ""
    }

    private fun place(s: app.caboose.folders.Spot) = s.address.ifEmpty { s.shown }

    /** A step's word for a person: what it asks, never the raw label of the model. */
    private fun stepLabel(label: String) = when (label) {
        "answer" -> "To answer"
        "pay" -> "To pay"
        "send" -> "To send"
        "visit" -> "Visit"
        else -> "To do"
    }
    private fun note(e: FolderEntry, leg: Leg) = if (leg.data) app.caboose.folders.BookingDiff.line(e.value, e.quote).orEmpty() else ""

    private fun trip(e: FolderEntry, leg: Leg, others: List<FolderEntry>): List<Row> {
        val q = e.quote; val start = FolderCheck.date(e.value)
        val rows = ArrayList<Row>()
        fun add(label: String, value: String, note: String = "", compare: Boolean = false) { if (value.isNotBlank()) rows += Row(label, value, q, note, compare) }
        val when0 = if (e.value.isNotEmpty()) at(e.value) else ""
        val ends = leg.end.takeIf { it.isNotEmpty() }?.let { at(it, start) }.orEmpty()
        val compare = e.doubt == FolderEntry.COMPARE
        val cancel = others.firstOrNull { it.kind == "deadline" && Regex("(?i)cancel").containsMatchIn(it.label + " " + it.words) }?.let { at(it.value) }.orEmpty()
        when (leg.type) {
            Leg.CAR -> { add("Booking", leg.booking); add("Pick-up", when0, note(e, leg), compare); add("Return", ends); add("Where", place(leg.from)); add("Price", money(others).orEmpty()) }
            Leg.STAY -> { add("Booking", leg.booking); add("Check-in", when0, note(e, leg), compare); add("Check-out", ends); add("Where", place(leg.from)); add("Price", money(others).orEmpty()); add("Free cancellation until", cancel) }
            Leg.TABLE, Leg.EVENT -> { add("Booking", leg.booking); add("When", when0, note(e, leg), compare); add("Where", place(leg.from)) }
            else -> {
                add("Booking", leg.booking)
                add("Leaves", when0 + leg.from.shown.takeIf { it.isNotEmpty() && leg.moves }?.let { " from $it" }.orEmpty(), note(e, leg), compare)
                add("Arrives", ends + leg.to.shown.takeIf { it.isNotEmpty() && leg.moves && ends.isNotEmpty() }?.let { " at $it" }.orEmpty())
                add("Travellers", leg.people.map { it.name }.filter { it.isNotEmpty() }.joinToString(", "))
            }
        }
        return rows
    }

    private fun plain(e: FolderEntry): Row? {
        val label = if (e.kind == "step") stepLabel(e.label) else if (e.kind == "event" && e.label == FolderEntry.AWAY) "Away" else e.label.ifBlank { when (e.kind) { "money" -> "Amount"; "deadline" -> "Date"; "number" -> "Number"; "person" -> "Person"; else -> "When" } }
        val value = when (e.kind) { "deadline", "appointment", "event", "expect", "act" -> if (FolderCheck.date(e.value) != null) at(e.value) else e.value.ifEmpty { e.words }; "step" -> e.words.ifEmpty { e.value }; else -> e.value.ifEmpty { e.words } }
        return value.takeIf { it.isNotBlank() }?.let { Row(label, it, e.quote, compare = e.doubt == FolderEntry.COMPARE) }
    }

    /** [entries] are the current entries of this one mail. */
    fun of(entries: List<FolderEntry>): Card {
        val live = entries.filter { it.current }
        val legs = live.mapNotNull { e -> Leg.of(e)?.let { e to it } }
        val rows = ArrayList<Row>()
        var copyLabel = ""; var copy = ""; var map = ""; var call = ""
        for ((e, leg) in legs.take(1)) {
            rows += trip(e, leg, live.filter { it.kind != Leg.KIND })
            copy = leg.booking; copyLabel = if (copy.isEmpty()) "" else "Copy booking number"
            map = place(leg.from).takeIf { leg.from.known && leg.from.address.isNotEmpty() }.orEmpty()
            call = leg.from.phone
        }
        if (legs.isEmpty()) {
            for (e in live) plain(e)?.let { rows += it }
            live.firstOrNull { it.kind == "number" }?.let { copy = it.value; copyLabel = "Copy " + it.label.ifBlank { "number" }.lowercase() }
        }
        return Card(rows.take(MOST), copyLabel, copy, map, call)
    }
}
