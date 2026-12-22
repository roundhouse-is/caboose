package app.caboose.folders

import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Ticket terms that name a departure day and time no booking of the folder has. A term never makes a booking by itself: the paper is read once
 * more with that day and time as the hint, and what is still missing stays in **Not booked yet**.
 */
object TripTickets {
    class Missing(val day: LocalDate, val time: LocalTime, val sourceId: Long = 0, val kind: String = "train")

    private val kinds = setOf("flight", "train", "bus", "boat")
    private val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

    fun missing(result: AgreementTerms.Result, state: FolderState): List<Missing> {
        data class Read(val day: LocalDate, val time: LocalTime?, val entry: FolderEntry)
        val booked = state.writtenBookings.mapNotNull { e ->
            val d = FolderCheck.date(e.value) ?: return@mapNotNull null
            Read(d, FolderCheck.time(e.value), e)
        }
        val out = LinkedHashMap<String, Missing>()
        for (a in result.agreements) {
            if (a.kind !in kinds) continue
            for (line in a.effective) {
                val raw = line.fact.detail["departs"]?.takeIf { it.isNotBlank() } ?: continue
                val d = FolderCheck.date(raw) ?: continue
                val t = FolderCheck.time(raw) ?: continue
                // A doubtful reading of this paper, or one the person took out, may have lost its time: it still counts as read.
                if (booked.any { r -> r.day == d && (r.time == t || r.time == null && r.entry.sourceId == line.entry.sourceId) }) continue
                out.putIfAbsent("$d|$t|${a.kind}", Missing(d, t, line.entry.sourceId, a.kind.ifEmpty { "train" }))
            }
        }
        return out.values.sortedWith(compareBy({ it.day }, { it.time }, { it.kind }))
    }

    private fun noun(kind: String) = when (kind) { "flight" -> "flight"; "bus" -> "bus"; "boat" -> "boat"; else -> "train" }

    /** "Your ticket names 12:12 on Tue 22 Dec, but the train could not be read" */
    fun line(m: Missing): String = "Your ticket names ${m.time.format(clock)} on ${TripFrame.short(m.day)}, but the ${noun(m.kind)} could not be read"

    /** The part of a hinted answer that stands at the hinted day and time: its booking, and the open step for an uncovered part of it. */
    fun onlyHint(entries: List<FolderEntry>, hints: List<Missing>): List<FolderEntry> {
        fun hit(raw: String): Boolean {
            val d = FolderCheck.date(raw) ?: return false
            val t = FolderCheck.time(raw)
            return hints.any { it.day == d && (t == null || it.time == t) }
        }
        return entries.filter { e ->
            when {
                e.kind == Leg.KIND -> hit(e.value)
                e.kind == "step" && e.label == "cover" -> CoverPart.of(e.plan)?.let { hit(it.start) } == true
                else -> false
            }
        }
    }

    /** The second reading's hint: the day and time only steer where the model looks; the paper gives the booking. */
    fun hint(missing: List<Missing>): String = "Hint: the terms of the paper name a departure at " +
        missing.joinToString(" and ") { "${it.time.format(clock)} on ${it.day} (${it.day.dayOfWeek})" } +
        ". Look in the paper again for a booking that leaves then. Copy its fields only from the paper, never from this hint."
}
