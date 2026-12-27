package app.caboose.folders

import java.time.LocalTime

/**
 * A booking that needs a time and has none: what stands in its place, and what the person is asked. A stay and a ticket for a day need none.
 * The iPhone app has the same rules, and both read missing-time.json.
 */
object MissingTime {
    /** [says] is blank while boarding stands where the time would stand. [whose]: the day, and by the clocks of which town. */
    data class Ask(val says: String, val question: String, val about: String, val whose: String, /** The button for a screen reader. */ val spoken: String)

    const val ADD = "Add the time"
    const val WROTE = "You wrote the time"

    fun of(s: Stop): Ask? = of(s.leg, s.start, s.entry.words)
    /** What to ask of [l], which begins at [start], or null where no time is missing. */
    fun of(l: Leg, start: String, words: String = ""): Ask? {
        val day = FolderCheck.date(start) ?: return null
        if (l.cancelled || FolderCheck.time(start) != null || !l.moves && l.type != Leg.TABLE && l.type != Leg.CAR) return null
        val question = if (l.moves) "When does it leave?" else if (l.type == Leg.TABLE) "When is your table?" else "When do you pick it up?"
        val says = if (!l.moves) "No time yet" else if (FolderTrip.clock(l.boards) != null) "" else "No departure time yet"
        return Ask(says, question, l.title(words), "${FolderTrip.on(day)}, ${clocks(l)}", "$ADD, ${spoken(l, words)}")
    }

    /** The same for the page of [state]. Nothing while the times of the paper stand there to pick from, see [BookingCompare]. */
    fun of(s: Stop, state: FolderState): Ask? = of(s)?.takeIf { s.entry.sure || BookingCompare.of(s.entry, state)?.choices.orEmpty().none { c -> c.entry?.let { FolderCheck.time(it.value) } != null } }

    /** "Edit flight XQ 418 to Lisbon", for a screen reader. */
    fun edit(l: Leg, words: String = "") = "Edit ${spoken(l, words)}"

    /** What the page says once [t] was written for a booking of the kind [type]. */
    fun saved(type: String, t: LocalTime): String = (if (type in Leg.ways) "Leaves at " else if (type == Leg.TABLE) "Table at " else "Pick-up at ") + t

    /** True when the person gave the booking the time that its mail or paper left open. */
    fun wrote(e: FolderEntry): Boolean = e.mine && !e.said && !e.added && e.was.length == 10 && e.value.startsWith(e.was) && FolderCheck.time(e.value) != null

    /** What the person has to decide when a later mail [e] says otherwise than [mine]. The day stands there only where the two differ in it. */
    fun differs(e: FolderEntry, mine: FolderEntry): String {
        val l = Leg.of(e) ?: return e.words; val same = e.value.take(10) == mine.value.take(10)
        fun at(x: FolderEntry): String {
            val day = FolderCheck.date(x.value) ?: return x.value; val time = FolderCheck.time(x.value)
            return if (same && time != null) "$time" else TripFrame.short(day) + (time?.let { ", $it" } ?: "")
        }
        return "${l.title(e.words)}: " + if (l.cancelled && Leg.of(mine)?.cancelled == false) "theirs says it is cancelled" else "theirs says ${at(e)}, you wrote ${at(mine)}"
    }

    /** "Munich time", as the clock asked for it, where the person wrote the time; else as the zone is named everywhere. */
    fun zone(s: Stop): String = town(s.leg).takeIf { it.isNotEmpty() && wrote(s.entry) }?.let { "$it time" } ?: Zones.shown(s.leg.from.zone)

    private val nouns = setOf("Stay", "Table", "Car", "Rental")
    /** The title inside a sentence. A name keeps its letters. */
    private fun spoken(l: Leg, words: String): String {
        val t = l.title(words)
        return if (l.moves || l.type in setOf(Leg.STAY, Leg.TABLE, Leg.CAR) && t.substringBefore(' ') in nouns) t.replaceFirstChar(Char::lowercase) else t
    }
    private fun clocks(l: Leg): String = town(l).let { if (it.isEmpty()) Zones.shown(l.from.zone) else "time in $it" }
    /** Blank where only a name is known that is no town: it would be a wrong answer to whose time it is. */
    private fun town(l: Leg): String = l.from.let { s -> if (l.moves || ',' in s.address || l.type == Leg.CAR && Leg.plain(s.name) != Leg.plain(l.name)) TripFrame.town(s) else "" }
}
