package app.caboose.calendar

import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.provider.CalendarContract
import android.provider.CalendarContract.Events
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * The calendars of a phone for a test: the tables that Caboose reads and writes, single events and events that repeat each day or week, and one
 * day of a series written as an exception, as Android does it.
 */
class PhoneCalendars : ContentProvider() {
    lateinit var db: SQLiteDatabase
    /** Every write, as "insert events", in order. */
    val writes = ArrayList<String>()
    /** Cancelled events. As on Android, one is shown again only when its time is written, not with its status alone. */
    private val unseen = HashSet<Long>()

    override fun onCreate(): Boolean {
        db = SQLiteDatabase.create(null)
        db.execSQL("CREATE TABLE calendars (_id INTEGER PRIMARY KEY, calendar_displayName TEXT, account_name TEXT, account_type TEXT, ownerAccount TEXT, visible INTEGER, calendar_access_level INTEGER, isPrimary INTEGER)")
        db.execSQL("CREATE TABLE events (_id INTEGER PRIMARY KEY AUTOINCREMENT, calendar_id INTEGER, title TEXT, dtstart INTEGER, dtend INTEGER, duration TEXT, allDay INTEGER DEFAULT 0, eventTimezone TEXT, eventEndTimezone TEXT, eventLocation TEXT, " +
            "description TEXT, rrule TEXT, rdate TEXT, exdate TEXT, exrule TEXT, original_id INTEGER, originalInstanceTime INTEGER, _sync_id TEXT, originalAllDay INTEGER, eventStatus INTEGER, availability INTEGER DEFAULT 0, " +
            "selfAttendeeStatus INTEGER DEFAULT 0, organizer TEXT, isOrganizer INTEGER, eventColor INTEGER, eventColor_index TEXT, accessLevel INTEGER DEFAULT 0, hasAlarm INTEGER DEFAULT 0, deleted INTEGER DEFAULT 0)")
        db.execSQL("CREATE TABLE attendees (_id INTEGER PRIMARY KEY, event_id INTEGER, attendeeName TEXT, attendeeEmail TEXT, attendeeRelationship INTEGER, attendeeStatus INTEGER)")
        db.execSQL("CREATE TABLE reminders (_id INTEGER PRIMARY KEY, event_id INTEGER, minutes INTEGER, method INTEGER)")
        return true
    }

    fun calendar(id: Long, name: String, level: Int = CalendarContract.Calendars.CAL_ACCESS_OWNER, owner: String = "me@example.test", type: String = "LOCAL") =
        db.insertOrThrow("calendars", null, values("_id" to id, "calendar_displayName" to name, "account_name" to owner, "account_type" to type, "ownerAccount" to owner, "visible" to 1, "calendar_access_level" to level, "isPrimary" to 0))

    fun event(calendar: Long, title: String, begin: Long, end: Long, vararg more: Pair<String, Any?>): Long =
        db.insertOrThrow("events", null, values("calendar_id" to calendar, "title" to title, "dtstart" to begin, "dtend" to end, "eventTimezone" to "Europe/Berlin", *more))

    /** The events that are there, with those that were cancelled left out. */
    fun rows(vararg columns: String): List<List<String?>> = db.rawQuery("SELECT ${columns.joinToString()} FROM events WHERE deleted = 0 AND COALESCE(eventStatus, 1) != 2 ORDER BY dtstart, _id", null).use { c ->
        buildList { while (c.moveToNext()) add(List(c.columnCount) { c.getString(it) }) }
    }

    private fun values(vararg v: Pair<String, Any?>) = ContentValues().apply {
        v.forEach { (k, x) -> if (x == null) putNull(k) else if (x is Long) put(k, x) else if (x is Int) put(k, x) else put(k, x.toString()) }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor {
        val path = uri.pathSegments
        if (path[0] == "instances") return instances(path[2].toLong(), path[3].toLong(), projection!!)
        val one = path.getOrNull(1)?.let { "_id = $it" }
        val from = if (path[0] == "events") "(SELECT events.*, calendar_displayName, calendar_access_level, ownerAccount, visible, account_type, account_name FROM events JOIN calendars ON calendars._id = calendar_id)" else path[0]
        return db.query(from, projection, listOfNotNull(selection, one).joinToString(" AND ").ifEmpty { null }, args, null, null, sort)
    }

    private fun instances(from: Long, to: Long, columns: Array<out String>): Cursor {
        val out = MatrixCursor(columns); val found = ArrayList<Pair<Long, Array<Any?>>>()
        db.rawQuery("SELECT events.*, calendar_displayName FROM events JOIN calendars ON calendars._id = calendar_id WHERE deleted = 0 AND visible = 1", null).use { c ->
            fun s(k: String) = c.getString(c.getColumnIndexOrThrow(k))
            fun l(k: String) = c.getLong(c.getColumnIndexOrThrow(k))
            while (c.moveToNext()) {
                val rule = s("rrule"); val start = l("dtstart"); val id = l("_id")
                if (id in unseen || l("eventStatus") == 2L && s("eventStatus") != null) continue
                val length = if (s("dtend") != null) l("dtend") - start else s("duration").removePrefix("P").removeSuffix("S").removePrefix("T").toLong() * 1000
                val zone = if (l("allDay") == 1L) ZoneOffset.UTC else ZoneId.of(s("eventTimezone") ?: "UTC")
                val begins = if (rule == null) listOf(start) else {
                    val gone = db.rawQuery("SELECT originalInstanceTime FROM events WHERE original_id = $id AND deleted = 0", null).use { x -> buildSet { while (x.moveToNext()) add(x.getLong(0)) } }
                    val step = if ("DAILY" in rule) 1L else 7L; val count = Regex("COUNT=(\\d+)").find(rule)?.groupValues?.get(1)?.toInt() ?: 60
                    val first = Instant.ofEpochMilli(start).atZone(zone); (0 until count).map { first.plusDays(step * it).toInstant().toEpochMilli() }.filter { it !in gone }
                }
                for (b in begins) if (b < to && b + length > from) found += b to Array(columns.size) { i ->
                    if (columns[i] == "event_id") id else if (columns[i] == "begin") b else if (columns[i] == "end") b + length else s(columns[i])
                }
            }
        }
        found.sortedBy { it.first }.forEach { out.addRow(it.second) }
        return out
    }

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri {
        val v = ContentValues(values); val path = uri.pathSegments; writes += "insert ${path[0]}"
        if (path[0] != "exception") { check(path[0] != "events" || v.containsKey("dtend") != v.containsKey("duration") || v.get("dtend") == null || v.get("duration") == null) { "Android refuses both an end and a length" }; return ContentUris.withAppendedId(uri, db.insertOrThrow(path[0], null, v)) }
        val whole = path[1].toLong()
        db.rawQuery("SELECT * FROM events WHERE _id = $whole", null).use { c ->
            check(c.moveToFirst() && c.getString(c.getColumnIndexOrThrow("rrule")) != null) { "only an event that repeats has exceptions" }
            require(!v.containsKey("dtend")) { "Exceptions can't overwrite dtend" }
            require(!c.isNull(c.getColumnIndexOrThrow("_sync_id"))) { "the other days would go from the calendar" }
            val at = v.getAsLong("originalInstanceTime"); val row = ContentValues()
            for (i in 0 until c.columnCount) if (!c.isNull(i) && c.getColumnName(i) !in setOf("_id", "_sync_id", "rrule", "rdate", "exdate", "exrule", "duration")) row.put(c.getColumnName(i), c.getString(i))
            val length = c.getString(c.getColumnIndexOrThrow("duration")).filter { it.isDigit() }.toLong() * 1000
            row.put("dtstart", at); row.put("dtend", at + length); row.put("original_id", whole); row.put("originalAllDay", c.getInt(c.getColumnIndexOrThrow("allDay")))
            row.putAll(v); v.getAsString("duration")?.let { d -> row.remove("duration"); row.put("dtend", row.getAsLong("dtstart") + d.filter { it.isDigit() }.toLong() * if (d.endsWith("D")) 86_400_000L else 1000L) }
            return ContentUris.withAppendedId(Events.CONTENT_URI, db.insertOrThrow("events", null, row))
        }
    }

    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int {
        writes += "update ${uri.pathSegments[0]}"
        if (values?.containsKey("_sync_id") == true) require(uri.getQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER) == "true") { "only its account may name an event" }
        val n = db.update(uri.pathSegments[0], values, listOfNotNull(selection, uri.pathSegments.getOrNull(1)?.let { "_id = $it" }).joinToString(" AND "), args)
        val id = uri.pathSegments.getOrNull(1)?.toLongOrNull() ?: args?.firstOrNull()?.toLongOrNull()
        if (n > 0 && id != null && uri.pathSegments[0] == "events") { if (values?.getAsString("eventStatus") == "2") unseen += id else if (values?.containsKey("dtstart") == true) unseen -= id }
        return n
    }

    override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int {
        writes += "delete ${uri.pathSegments[0]}"
        // The days that were changed alone go with their series.
        if (uri.pathSegments[0] == "events") uri.pathSegments.getOrNull(1)?.let { db.delete("events", "original_id = $it", null) }
        return db.delete(uri.pathSegments[0], listOfNotNull(selection, uri.pathSegments.getOrNull(1)?.let { "_id = $it" }).joinToString(" AND "), args)
    }
}
