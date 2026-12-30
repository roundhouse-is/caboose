package app.caboose.calendar

import android.content.Context
import app.caboose.cards.FactCards
import app.caboose.data.Message
import app.caboose.net.Json
import kotlinx.serialization.encodeToString
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

/** What an Undo made of the events that others name too: the new number of one that was put back, and the ETag of our last write. */
class Versions {
    val ids = HashMap<Long, Long>(); val tags = HashMap<String, String>()
    /** The events that somebody changed since, or that could not be reached. What was done to them before stays as well. */
    val stuck = HashSet<String>()
}

/**
 * Several cards of a chat can be about the same event: it was added, moved and taken out again. Undo of one takes back what was done to its
 * events after it too, the last first, so that any order ends with the calendar as it was. An event that was added goes, and nothing puts it
 * back. When somebody changed an event since, or between two cards, all of it stays. See docs/architecture/calendar-events.md.
 */
class UndoChain private constructor(private val card: Message, private val acts: List<Act>, private val foreign: Set<String>, /** What the notes of earlier cards say they left alone. */ private val kept: List<String>) {
    /** What the card [row] did to one event. */
    class Act(val row: Message, val made: Written)

    /** [out]: what is taken back of the card itself, and null without the permission. [others]: the other cards, with what stays on them. */
    class Result(val out: List<Written>?, val left: List<Written>, val offline: Boolean, /** Something that was done before the card is still there. */ val between: Boolean, val others: List<Other>,
        /** A series came back without the days that were changed alone. */ val bare: Boolean = false)
    /** Another card. [left] are its events that it can still take back, and [gone] those that went with this Undo. */
    class Other(val row: Message, val left: List<Written>, val gone: List<Written>)

    suspend fun undo(ctx: Context): Result {
        val mine = acts.filter { it.row.id == card.id && it.made.key !in foreign }
        val go = ArrayList<Written>(); val done = ArrayList<Act>(); val chains = HashMap<Written, List<Act>>()
        for (key in mine.map { it.made.key }.distinct()) {
            val l = acts.filter { it.made.key == key }.dropWhile { it.row.id != card.id }; val first = l.first().made; val last = l.last().made
            if (l.all { it.row.id == card.id }) go += l.map { it.made }
            else if (!CalendarChange.unbroken(ctx, l.map { it.made })) continue
            else if (first.how.isNotEmpty()) go += l.map { it.made }
            else if (last.how == Written.OUT) done += l
            else go += first.copy(title = last.title, begin = last.begin, remoteEtag = last.remoteEtag, wrote = last.wrote).also { chains[it] = l }
        }
        val now = Versions(); val later = ArrayList<Written>()
        val out = CalendarAdd.takeOut(ctx, go, later, now) ?: return Result(null, emptyList(), false, false, emptyList())
        for (w in out) done += chains[w] ?: acts.filter { it.made === w }
        fun stays(row: Message) = acts.filter { it.row.id == row.id && it !in done }.map { a ->
            val w = a.made; val next = acts.dropWhile { it !== a }.drop(1).firstOrNull { it.made.key == w.key }
            // The event is as this card left it again, with another ETag. Not when somebody changed it before the next card did.
            val tag = if (next != null && next in done && CalendarChange.follows(w, next.made)) now.tags[w.remoteHref] else null
            w.copy(id = now.ids[w.id] ?: w.id, remoteEtag = tag ?: w.remoteEtag)
        }
        val before = mine.any { m -> val name = CalendarAdd.flat(m.made.title, 80)
            acts.any { it.row.id < card.id && (it.made.key == m.made.key || m.made.series != 0L && it.made.key == "phone:${m.made.series}") } || kept.any { name in it } }
        val others = acts.map { it.row }.distinctBy { it.id }.filter { it.id != card.id }.map { r -> Other(r, stays(r), done.filter { it.row.id == r.id }.map { it.made }) }
        return Result(done.filter { it.row.id == card.id }.map { it.made }, stays(card), later.isNotEmpty(), before, others.filter { o -> o.gone.isNotEmpty() || o.left != CalendarAdd.written(o.row.made) },
            bare = done.any { it.made.how == Written.OUT && !it.made.apart.isNullOrEmpty() })
    }

    companion object {
        /** The card [m] in its chat [rows]. An event of [given] may not be from Caboose, see [CalendarAdd.given]. */
        fun of(rows: List<Message>, m: Message, given: Set<String>) = UndoChain(m, rows.filter { it.kind == CalendarAdd.KIND }.sortedBy { it.id }.flatMap { r -> CalendarAdd.written(r.made).map { Act(r, it) } },
            CalendarAdd.written(m.made).filter { CalendarAdd.unproven(it, given) }.map { it.key }.toSet(),
            rows.filter { it.kind == CalendarAdd.OUT && it.id < m.id && CalendarAdd.LEFT in it.content }.map { it.content.substringAfter(CalendarAdd.LEFT) })

        /** The events that the chat [rows] took out and that are still out, for the lists that were read before. */
        fun gone(rows: List<Message>, zone: ZoneId = ZoneId.systemDefault()): List<FactCards.Gone> {
            val raw = rows.filter { it.kind == CalendarAdd.KIND }.flatMap { CalendarAdd.allWritten(it.made) }
            val acts = raw.filterNot { it.undone }
            val out = raw.filter { it.undone || it.how == Written.OUT || it.how == Written.HIDDEN } + rows.filter { it.kind == CalendarAdd.OUT }.flatMap { CalendarAdd.allWritten(it.made) }
            if (out.isEmpty()) return emptyList()
            val there = acts.filter { a -> a.how.isEmpty() && out.none { it.key == a.key } }.map { it.title to it.begin }.toSet()
            return out.filter { it.id != 0L || (it.title to it.begin) !in there }.flatMap { w ->
                val at = Instant.ofEpochMilli(w.begin)
                // One day of a series has a number of its own here, and the list has that of the series. A whole day begins at midnight UTC.
                val ref = if (w.id == 0L || w.how == Written.HIDDEN) "" else "${w.id}"; val title = Moments.flat(w.title)
                listOfNotNull(at.atZone(zone).toLocalDateTime().toString().take(16), at.atZone(ZoneOffset.UTC).toLocalDateTime().takeIf { it.toLocalTime() == LocalTime.MIDNIGHT }?.toLocalDate()?.toString()).map { FactCards.Gone(ref, title, it) }
            }
        }

        /** The words of a card when only [left] of its events are still its own: the lines of the others go. */
        fun content(row: Message, left: List<Written>): String {
            val made = CalendarAdd.written(row.made); val lines = row.content.lines(); val changed = made.count { it.how.isNotEmpty() }
            // The new events stand first on the card, and what changed first in what is kept.
            if (lines.size != made.size + 1) return row.content
            val keep = made.indices.filter { i -> left.any { it.uid == made[i].uid && it.title == made[i].title && it.begin == made[i].begin && it.how == made[i].how } }.map { if (it < changed) made.size - changed + it else it - changed }.sorted()
            return (listOf(head(lines[0], left)) + keep.map { lines[it + 1] }).joinToString("\n")
        }
        private fun head(old: String, left: List<Written>): String {
            val out = left.count { it.how == Written.OUT || it.how == Written.HIDDEN }; val new = left.count { it.how.isEmpty() }; val changed = left.size - out - new
            if (new == 0) return CalendarChange.done(changed, out)
            return "Added ${if (new == 1) "1 event" else "$new events"} to " + old.substringAfter(" to ").replace(Regex(" and changed \\d+$"), "") + if (changed == 0) "" else " and changed $changed"
        }
        fun encode(l: List<Written>) = Json.encodeToString(l)
    }
}
