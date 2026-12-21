package app.caboose.folders

import app.caboose.surfaces.NoticeText
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The questions asked from the box of a folder page, each a short chat of its own that folds into a row of Work. See
 * docs/design/folder-work.md. The rules are shared with the iPhone through `folder-work.json`.
 */
object Exchanges {
    /** A sheet left open this long with nothing new from the person starts a new exchange with the next message. */
    const val QUIET_MS = 30 * 60_000L
    /** Finished work stays in Recent this long, at most [RECENT] rows. */
    const val RECENT_MS = 3 * 86_400_000L
    const val RECENT = 2
    private const val WEEK_MS = 7 * 86_400_000L
    const val NOTED = "Noted in the folder"

    enum class State { Done, Working, Waiting, Failed }
    /** One exchange as Work shows it. [at] is its newest moment; [unseen] has a dot until it is opened. */
    data class Row(val id: String, val title: String, val line: String, val state: State, val at: Long, val unseen: Boolean = false)
    /** What the folder page shows. [summary] stands for the rest, behind Show all. */
    data class Part(val needs: List<Row>, val working: List<Row>, val recent: List<Row>, val summary: String?, private val any: Boolean = false) { val shown get() = any }

    private fun newest(rows: List<Row>) = rows.sortedByDescending { it.at }

    /** Work on the folder page. At the largest text the recent rows step behind Show all and are counted in the summary. */
    fun part(rows: List<Row>, now: Long, big: Boolean): Part {
        val needs = newest(rows.filter { it.state == State.Waiting || it.state == State.Failed })
        val working = newest(rows.filter { it.state == State.Working })
        val done = newest(rows.filter { it.state == State.Done })
        val recent = done.filter { now - it.at < RECENT_MS }.take(RECENT)
        val earlier = done.size - recent.size
        fun q(n: Int) = if (n == 1) "question" else "questions"
        val summary = when {
            big && recent.isNotEmpty() && earlier > 0 -> "${recent.size} recent, $earlier earlier"
            big && recent.isNotEmpty() -> "${recent.size} recent ${q(recent.size)}"
            earlier > 0 -> "$earlier earlier ${q(earlier)}"
            else -> null
        }
        return Part(needs, working, if (big) emptyList() else recent, summary, rows.isNotEmpty())
    }

    /** Show all: every exchange, newest first, under This week and Earlier. A group without rows is left out. */
    fun groups(rows: List<Row>, now: Long): List<Pair<String, List<Row>>> {
        val (week, older) = newest(rows).partition { now - it.at < WEEK_MS }
        return listOf("This week" to week, "Earlier" to older).filter { it.second.isNotEmpty() }
    }

    /** The rows whose title or line holds every word of [q], in any case. */
    fun search(rows: List<Row>, q: String): List<Row> {
        val words = q.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return newest(rows).filter { r -> val t = (r.title + " " + r.line).lowercase(); words.all { it in t } }
    }

    /** True when a message now starts a new exchange: nothing came from the person for [QUIET_MS] since the sheet was opened or they last wrote. */
    fun startsNew(opened: Long, said: Long, now: Long) = now - maxOf(opened, said) >= QUIET_MS

    private val time = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
    private val day = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
    private val year = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)
    private fun at(ms: Long, zone: ZoneId) = Instant.ofEpochMilli(ms).atZone(zone)
    private fun today(a: Long, now: Long, zone: ZoneId) = at(a, zone).toLocalDate() == at(now, zone).toLocalDate()
    private fun date(a: Long, now: Long, zone: ZoneId) = at(a, zone).let { it.format(if (it.year == at(now, zone).year) day else year) }

    /** When a row happened: "Today 09:44", else the day. */
    fun stamp(a: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()) = if (today(a, now, zone)) "Today " + at(a, zone).format(time) else date(a, now, zone)
    private fun clock(a: Long, now: Long, zone: ZoneId) = if (today(a, now, zone)) at(a, zone).format(time) else date(a, now, zone) + ", " + at(a, zone).format(time)
    fun started(a: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()) = "Started " + clock(a, now, zone)
    /** The quiet line at the end of a closed exchange. Typing goes on with it, so there is no button. */
    fun closed(a: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()) =
        "Closed " + (if (today(a, now, zone)) "today, " + at(a, zone).format(time) else clock(a, now, zone)) + ". A message goes on with it."

    /** The line of a finished row: the first sentence of the last answer, cut as a notice is, and whether it noted something. */
    fun line(answer: String, noted: Boolean): String {
        val l = if (answer.isBlank()) "" else NoticeText.line(answer)
        if (!noted) return l
        return if (l.isEmpty()) NOTED else l + (if (l.last() in ".!?…") " " else ". ") + NOTED
    }

    /** The work line of the folder card: what runs now, newest first. Blank when nothing does. */
    fun workLine(working: List<Row>, now: Long, zone: ZoneId = ZoneId.systemDefault()) =
        if (working.isEmpty()) "" else "Working: " + newest(working).joinToString("; ") { "${it.title}, " + clock(it.at, now, zone).let { c -> "started $c" } }

    /** The lines that go with the card, whole, in their order, in at most a third of its [room]. */
    fun extras(lines: List<String>, room: Int): List<String> {
        var left = room / 3
        return lines.filter { l -> (l.length + 1 <= left).also { if (it) left -= l.length + 1 } }
    }

    /** Where the New line stands: above the first answer after the [seen] items that the person had seen. Null when nothing is new. */
    fun newAt(answers: List<Boolean>, seen: Int): Int? = answers.withIndex().firstOrNull { it.index >= seen && it.value }?.index

    /** Where a notice of question [chat] goes: the page of its [folder] with the sheet open, or null to open it as a chat. [state] is the folder's, null when it is gone. */
    fun opens(chat: String, folder: Long, state: String?): Pair<Long, String>? =
        if (folder > 0 && state != null && state != Folder.REMOVED) folder to "ask:$chat" else null
}
