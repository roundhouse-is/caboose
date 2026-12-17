package app.caboose.messages

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

/** Someone whose message is in the notification shade now. Read when the user asks who to add, and kept nowhere. */
data class Writer(val name: String, val app: MsgApp, val group: Boolean, val convId: String, val key: String, val at: Long) {
    fun contact() = Contact(UUID.randomUUID().toString().take(8), name, apps = setOf(app), group = group).bind(app, convId)
}

object Writers {
    /** Newest first, one line for each person and app, without the people who are allowed already. */
    fun offer(found: List<Writer>, allowed: List<Contact>): List<Writer> =
        found.filter { w -> w.name.isNotBlank() && Matcher.find(allowed, w.app, w.name, w.convId) == null }
            .sortedByDescending { it.at }.distinctBy { Triple(Names.plain(it.name), it.app, it.convId) }

    /** Adds [c], or the app of [c] to the person of that name. Someone already on the list keeps what the user set. */
    fun add(contacts: List<Contact>, c: Contact): List<Contact> {
        val old = same(contacts, c) ?: return contacts + c
        val more = (c.apps - old.apps).fold(old) { o, app -> o.with(app, c.conv(app)) }
        return contacts.map { if (it.id == old.id) more else it }
    }
    /** The person on the list whom adding [c] would mean. Two conversations in one app are two people. */
    fun same(contacts: List<Contact>, c: Contact) = contacts.firstOrNull { o ->
        o.group == c.group && Names.same(o.name, c.name) && c.apps.all { a -> a !in o.apps || o.conv(a).isBlank() || c.conv(a).isBlank() || o.conv(a) == c.conv(a) }
    }

    fun ago(now: Long, at: Long): String = ((now - at) / 60_000).let { m ->
        when { m < 1 -> "just now"; m < 60 -> "$m min ago"; m < 24 * 60 -> "${m / 60} h ago"; else -> if (m < 48 * 60) "1 day ago" else "${m / (24 * 60)} days ago" }
    }
}

/** A name as a notification shows it. Apps put marks for the writing direction around it, which nobody can see or type. */
object Names {
    private val gaps = Regex("""[\s\p{Zs}]+""")
    private val phone = Regex("""\+?[\p{Nd} ()./-]{7,}""")
    fun isPhone(s: String) = phone.matches(plain(s))
    fun plain(s: String) = s.filter { Character.getType(it) != Character.FORMAT.toInt() }.replace(gaps, " ").trim().lowercase()

    /** Two ways to write one phone number are the same sender, with or without the country code. */
    fun same(a: String, b: String): Boolean {
        val x = plain(a); val y = plain(b)
        if (x == y) return true
        if (!phone.matches(x) || !phone.matches(y)) return false
        val (short, long) = listOf(digits(x), digits(y)).sortedBy { it.length }
        return short.length >= 9 && long.endsWith(short)
    }
    /** Whether a line in a conversation is the user's. Android leaves its sender out, and some apps name the user there. */
    fun own(name: String?, key: String?, me: String?, myKey: String?): Boolean =
        name == null && key == null || key != null && key == myKey || key == null && myKey == null && !me.isNullOrBlank() && name == me

    private fun digits(s: String) = s.filter { it.isDigit() }.trimStart('0')
}

object Pause {
    /** Seven in the morning of the next day. */
    fun tomorrow(now: Long, zone: ZoneId = ZoneId.systemDefault()): Long =
        Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(1).atTime(LocalTime.of(7, 0)).atZone(zone).toInstant().toEpochMilli()
}

/** What the screens say. One place, so that a person page and the list never disagree. */
object Say {
    fun app(a: MsgApp) = if (a == MsgApp.Sms) "SMS" else "WhatsApp"

    fun person(c: Contact): String = if (c.group) "Group, quiet" else "Quiet"

    fun event(e: LogEntry): String = when (e.event) {
        Event.Read -> "Read"
        Event.Drafted -> "Drafted"
        Event.SentByYou -> "Sent by you"
        Event.Cancelled -> "Not sent"
        Event.Dismissed -> "Dismissed"
        Event.Expired -> "Expired"
        Event.NeedsYou -> "Needs you"
        Event.Dropped -> "Dropped"
        Event.Fault -> "No draft"
    } + if (e.event == Event.Drafted || e.note.isBlank()) "" else ". ${e.note.replaceFirstChar(Char::uppercase)}"

    /** Newest first. A message that was read and then led to something is one line, not two. */
    fun history(log: List<LogEntry>): List<LogEntry> = log.filterIndexed { i, e ->
        e.event != Event.Read || e.note.isNotBlank() || log.drop(i + 1).none { it.contact == e.contact && it.app == e.app && it.at - e.at < 120_000 }
    }.asReversed()

    fun today(log: List<LogEntry>): String {
        val drafts = log.count { it.event == Event.Drafted }; val sent = log.count { it.event == Event.SentByYou }
        return if (drafts + sent == 0) "Nothing today" else "Today: ${if (drafts == 1) "1 draft" else "$drafts drafts"}, $sent sent"
    }
}
