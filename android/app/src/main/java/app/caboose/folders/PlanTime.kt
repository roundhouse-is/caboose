package app.caboose.folders

import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** What stays of a booking when the person writes another day or time for it. */
object PlanTime {
    /**
     * [l], which began at [was], from [now] on. [paper]: the mail or paper that it was read from. A time that was missing takes nothing away.
     * With another time or day, boarding, the gate and the landing belong to the old one, unless the paper has them for this day. Without a time
     * what the paper says of boarding stands again.
     */
    fun of(l: Leg, was: String, now: String, paper: FolderMail?, zone: ZoneId): Leg {
        val day = FolderCheck.date(now); val time = FolderCheck.time(now)
        if (was == now || day == null || l.type == Leg.STAY) return l
        // The return of a car does not hang on the hour of the pick-up.
        val after = l.end.takeIf { !before(it, l.last.zone, now, l.from.zone) }.orEmpty()
        if (!l.moves) return l.copy(end = after, boards = "", closes = "")
        val same = FolderCheck.date(was) == day
        if (same && FolderCheck.time(was) == null && time != null) return l
        val text = paper?.text.orEmpty()
        if (!FolderDates.find(text).any { it.names(day) && !it.unsure } && !(paper != null && BoardingCode.on(paper, l.number, day, zone))) return l.copy(end = "", boards = "", closes = "")
        val boards = FolderTrip.clock(l.boards)?.takeIf { PlanCheck.boards(text, it) } ?: PlanCheck.boarding(text)
        val closes = FolderTrip.clock(l.closes)?.takeIf { FolderCheck.clock(text, it) }
        val lands = FolderCheck.time(l.end)
        return l.copy(end = after.takeIf { same && (lands == null || PlanCheck.arrives(text, lands)) }.orEmpty(), boards = boards?.toString().orEmpty(), closes = closes?.toString().orEmpty())
    }

    /** True when [end] is before [start], each by the clock of its place. */
    private fun before(end: String, there: String, start: String, here: String): Boolean {
        val a = FolderCheck.date(end) ?: return false; val b = FolderCheck.date(start) ?: return false
        val x = FolderCheck.time(end); val y = FolderCheck.time(start); if (x == null || y == null) return a < b
        val p = Zones.of(there); val q = Zones.of(here)
        return if (p == null || q == null) LocalDateTime.of(a, x) < LocalDateTime.of(b, y) else a.atTime(x).atZone(p).toInstant() < b.atTime(y).atZone(q).toInstant()
    }
}
