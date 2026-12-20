package app.caboose.shop

import android.annotation.SuppressLint
import android.content.ContentUris
import android.content.Context
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import java.time.Instant
import java.time.ZoneOffset

/** Reads the calendars this phone shows and their yearly all-day events. Only the calendars the person picked are used for steps. */
object GiftCalendar {
    @SuppressLint("Range")
    fun calendars(ctx: Context): List<GiftCalendarInfo> {
        val cols = arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME)
        val rows = ctx.contentResolver.query(Calendars.CONTENT_URI, cols, "${Calendars.VISIBLE} = 1", null, "${Calendars._ID} ASC")?.use { c ->
            buildList {
                while (c.moveToNext()) add(Triple(c.getLong(0), c.getString(1).orEmpty(), c.getString(2).orEmpty()))
            }
        }.orEmpty()
        return rows.map { (id, name, account) -> GiftCalendarInfo(id, name, account, hasYearly(id, ctx)) }
    }

    @SuppressLint("Range")
    private fun hasYearly(id: Long, ctx: Context): Boolean = runCatching {
        ctx.contentResolver.query(
            Events.CONTENT_URI, arrayOf(Events._ID),
            "${Events.CALENDAR_ID} = ? AND ${Events.DELETED} = 0 AND ${Events.ALL_DAY} = 1 AND ${Events.RRULE} LIKE '%FREQ=YEARLY%'",
            arrayOf(id.toString()), null,
        )?.use { it.moveToNext() } ?: false
    }.getOrDefault(false)

    @SuppressLint("Range")
    fun events(ctx: Context, calendars: Set<Long>): List<GiftDays.Event> {
        if (calendars.isEmpty()) return emptyList()
        val ids = calendars.joinToString(",")
        val cols = arrayOf(Events._ID, Events.CALENDAR_ID, Events.TITLE, Events.DTSTART)
        return runCatching {
            ctx.contentResolver.query(
                Events.CONTENT_URI, cols,
                "${Events.DELETED} = 0 AND ${Events.ALL_DAY} = 1 AND ${Events.RRULE} LIKE '%FREQ=YEARLY%' AND ${Events.CALENDAR_ID} IN ($ids)",
                null, "${Events.DTSTART} ASC",
            )?.use { c ->
                buildList {
                    while (c.moveToNext()) {
                        val id = c.getLong(0)
                        val cal = c.getLong(1)
                        val title = c.getString(2).orEmpty()
                        val day = Instant.ofEpochMilli(c.getLong(3)).atZone(ZoneOffset.UTC).toLocalDate().toString()
                        add(GiftDays.Event(cal.toString(), id.toString(), title, day, yearly = true, allDay = true))
                    }
                }
            }.orEmpty()
        }.getOrDefault(emptyList())
    }
}
