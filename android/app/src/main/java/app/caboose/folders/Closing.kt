package app.caboose.folders

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDate

/**
 * The person's word that a moment of a booking is done: Picked up, Returned, On board. It is an entry of its own [KIND], so it is in the
 * backup and no reading takes it away, and [Undo][FolderCare.reopen] drops that one entry. [entries] are the entries that the moment was read
 * from. The page, the sentences and the prompt do not see it.
 */
@Serializable
data class Closing(val role: String, val leg: Leg, val entries: List<Long> = emptyList()) {
    val text: String get() = json.encodeToString(serializer(), this)

    /** One that the store has, with the start of its moment and the day on which the person said it. */
    class Kept(val closing: Closing, val words: String, val day: LocalDate, val time: String?, val on: LocalDate, /** The entries that its mail tells of beside it, see [BookingTerms.apart]. */ private val others: Set<Long> = emptySet()) {
        /**
         * True for the moment that the person closed, however a later mail words it. A mail that names a day after the word of the person
         * speaks of another visit, which is still to come. Two visits of one day can have the same words, so theirs must have the same time.
         */
        fun holds(role: String, leg: Leg, day: LocalDate, time: String?, words: String, ids: Collection<Long>): Boolean =
            role == closing.role && leg.type == closing.leg.type && (ids.none { it in others } || ids.any { it in closing.entries }) &&
                ((leg.type != APPOINTMENT || time == this.time) && BookingTerms.sameMoment(closing.leg, this.day, this.time, this.words, leg, day, time, words) || day <= on && ids.any { it in closing.entries })
    }

    companion object {
        /** The [FolderEntry.kind] of an entry that has one of these. */
        const val KIND = "closed"
        /** The type of an appointment, which has no [Leg] of its own. */
        const val APPOINTMENT = "appointment"
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

        /** Boarding, the gate and the departure are closed with one word. Nobody closes an arrival. */
        fun role(moment: String): String = when (moment) { "boarding", "gate" -> "departure"; "arrival" -> ""; else -> moment }

        /** The word on the button for the moment [moment] of a booking of [type]. Blank when there is nothing to close. */
        fun word(type: String, moment: String): String = when {
            role(moment).isEmpty() -> ""
            type == Leg.CAR -> if (moment == "end") "Returned" else "Picked up"
            type == Leg.STAY -> if (moment == "end") "Checked out" else "Checked in"
            type in Leg.ways -> "On board"
            type == Leg.TABLE || type == Leg.EVENT -> ""
            else -> "Done"
        }

        fun of(e: FolderEntry): Closing? = if (e.kind != KIND || e.gone) null else runCatching { json.decodeFromString(serializer(), e.plan) }.getOrNull()

        /** [e] of another folder or phone, where the entries have the numbers [to]. */
        fun renumbered(e: FolderEntry, to: Map<Long, Long>): FolderEntry = of(e)?.let { c -> e.copy(plan = c.copy(entries = c.entries.mapNotNull(to::get)).text) } ?: e

        /** The closings of [all] that go along with the entries [moved]. */
        fun along(all: List<FolderEntry>, moved: Collection<Long>): List<Long> = all.filter { e -> of(e)?.entries?.any { it in moved } == true }.map { it.id }
    }
}
