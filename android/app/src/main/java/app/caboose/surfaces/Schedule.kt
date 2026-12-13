package app.caboose.surfaces

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.util.Locale

/** Repeat kinds. A weekly repeat is stored in the existing `kind` column as `weekly:<1..7>` (ISO day, Monday is 1). */
object Repeat {
    const val DAILY = "daily"
    const val WEEKDAYS = "weekdays"
    const val ONCE = "once"
    const val WEEKLY = "weekly"

    fun weekly(day: DayOfWeek) = "$WEEKLY:${day.value}"

    /** The weekday of a weekly kind, or null for any other kind (or a malformed weekly kind). */
    fun dayOf(kind: String): DayOfWeek? =
        if (kind.startsWith("$WEEKLY:")) kind.substringAfter(':').toIntOrNull()?.takeIf { it in 1..7 }?.let { DayOfWeek.of(it) } else null

    fun isWeekly(kind: String) = kind == WEEKLY || kind.startsWith("$WEEKLY:")

    /** Maps whatever a draft or a saved row says onto a kind the scheduler understands. */
    fun normalize(kind: String): String = when {
        kind == DAILY || kind == WEEKDAYS || kind == ONCE -> kind
        dayOf(kind) != null -> kind
        else -> DAILY
    }

    /** A once-run that has run, or whose time has passed, has nothing left to pause or resume. */
    fun finished(kind: String, onceAt: Long, lastRun: Long, now: Long): Boolean = kind == ONCE && (lastRun >= onceAt && lastRun > 0 || onceAt <= now)

    fun label(kind: String): String = when (kind) {
        DAILY -> "Daily"
        WEEKDAYS -> "Weekdays"
        ONCE -> "Once"
        else -> dayOf(kind)?.let { "Weekly, " + it.getDisplayName(TextStyle.FULL, Locale.ENGLISH) } ?: "Daily"
    }

    /** Short text for the TIME column when a run has no single clock time to lead with. */
    fun dayShort(kind: String): String? = dayOf(kind)?.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)
}

object Plan {
    /**
     * The next time a run fires strictly after [now], or null when it never will (disabled, or a past one-off).
     * Built from local dates, so a daylight-saving change keeps the wall-clock time; a time that falls in the
     * spring-forward gap lands on the first valid instant after it.
     */
    fun nextRun(kind: String, hour: Int, minute: Int, onceAt: Long, enabled: Boolean, now: ZonedDateTime): ZonedDateTime? {
        if (!enabled) return null
        if (kind == Repeat.ONCE) {
            val t = Instant.ofEpochMilli(onceAt).atZone(now.zone)
            return if (t.isAfter(now)) t else null
        }
        val wanted = Repeat.dayOf(kind)
        if (Repeat.isWeekly(kind) && wanted == null) return null
        val time = LocalTime.of(hour.coerceIn(0, 23), minute.coerceIn(0, 59))
        var d: LocalDate = now.toLocalDate()
        repeat(9) {
            val ok = when {
                wanted != null -> d.dayOfWeek == wanted
                kind == Repeat.WEEKDAYS -> d.dayOfWeek != DayOfWeek.SATURDAY && d.dayOfWeek != DayOfWeek.SUNDAY
                else -> true
            }
            if (ok) {
                val t = ZonedDateTime.of(d, time, now.zone)
                if (t.isAfter(now)) return t
            }
            d = d.plusDays(1)
        }
        return null
    }

    enum class Route { NONE, ALARM, WORKER }

    /** Exact alarm when the app may schedule one, WorkManager otherwise, nothing when there is no next run. */
    fun route(hasNext: Boolean, canExact: Boolean): Route = when {
        !hasNext -> Route.NONE
        canExact -> Route.ALARM
        else -> Route.WORKER
    }

    const val SNOOZE_MS = 60L * 60 * 1000

    /** When a snoozed run fires again. */
    fun snoozeAt(nowMs: Long, snoozeMs: Long = SNOOZE_MS) = nowMs + snoozeMs

    /** Delay for the one-off snooze work, never negative. */
    fun snoozeDelayMs(nowMs: Long, at: Long) = (at - nowMs).coerceAtLeast(0)

    /** The label for what a run may touch, from the risk of each tool it may use. */
    fun access(risks: Collection<String>): String = when {
        risks.all { it == "read" } -> "Read only. No sending."
        risks.any { it == "phone" || it == "remote" } -> "May touch the phone or another service. Each action asks first."
        else -> "Reads, and saves to this phone."
    }

    /** Design status for a row. QUEUED marks the single next run on the board. */
    fun status(enabled: Boolean, fault: Boolean, done: Boolean, isNext: Boolean): String = when {
        fault -> "FAULT"
        !enabled -> if (done) "DONE" else "PAUSED"
        isNext -> "QUEUED"
        else -> "READY"
    }

    /** Index of the automation that fires first among the enabled ones, or -1. */
    fun nextIndex(times: List<ZonedDateTime?>): Int {
        var best = -1
        times.forEachIndexed { i, t -> if (t != null && (best < 0 || t.isBefore(times[best]))) best = i }
        return best
    }

    fun zone(): ZoneId = ZoneId.systemDefault()
}
