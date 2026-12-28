package app.caboose.asks

import app.caboose.agent.ToolNames
import app.caboose.calendar.EventCard
import app.caboose.calendar.CalendarChange
import app.caboose.mail.MailText
import app.caboose.remind.Reminders
import kotlinx.serialization.json.*
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Times in a sentence as one says them. Daytime needs no more than the hour, and any other hour says when it is. */
object ClockSay {
    private val time = Regex("(?<![\\d:])([01]\\d|2[0-3]):([0-5]\\d)(?![\\d:])")
    private val hours = listOf("twelve", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven")

    fun of(text: String): String = time.replace(text) { m ->
        val h = m.groupValues[1].toInt(); val min = m.groupValues[2].toInt()
        val part = if (h < 5) " at night" else if (h < 12) " in the morning" else if (h < 19) "" else " in the evening"
        when {
            h == 0 && min == 0 -> "midnight"
            h == 12 && min == 0 -> "noon"
            min == 0 -> "${hours[h % 12]} o'clock$part"
            min == 30 -> "half past ${hours[h % 12]}$part"
            else -> "${if (h % 12 == 0) 12 else h % 12}:${m.groupValues[2]}$part"
        }
    }
}

/** The sentence of a card, from its own facts and in the app's words. A model has no part in it. The same in both apps, `spoken-card.json`. */
object SpokenCard {
    /** A longer text is read aloud only when the person wants to hear it. */
    const val LONG = 240
    /** So much of a question that has no sentence of its own is spoken. The card has the rest. */
    private const val MOST = 300
    /** A folder of the health kind is under the lock, so its words are not said. */
    const val LOCKED = "A question waits for you. Unlock Caboose to see it."
    const val PASSWORD = "This needs something that only you can type. It is on the card."
    private val day = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH)
    private val dayYear = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.ENGLISH)
    private val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

    private fun JsonObject.word(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
    private fun flat(s: String, max: Int = 120) = MailText.clean(s).replace(Regex("\\s+"), " ").trim().let { if (it.length <= max) it else it.take(max - 1).trimEnd() + "…" }
    /** Ends like a sentence, so that a voice makes a pause. */
    private fun end(s: String) = if (s.lastOrNull()?.let { it in ".!?…" } == true) s else "$s."

    fun date(d: LocalDate, today: LocalDate): String = when (d) { today -> "today"; today.plusDays(1) -> "tomorrow"; else -> (if (d.year == today.year) day else dayYear).format(d) }
    private fun moment(at: LocalDateTime, today: LocalDate) = "${date(at.toLocalDate(), today)}, ${clock.format(at)}"

    /** [label]: of the step. [args] and [summary]: as the card shows them. */
    fun of(id: String, revision: Int, label: String, args: JsonObject, summary: String, today: LocalDate = LocalDate.now()): AskedCard {
        fun card(facts: String, short: String, name: String, read: String = "", light: Boolean = false) = ClockSay.of(end(facts)).let { f ->
            AskedCard(id, revision, if (read.isEmpty()) "$f $short" else "$f ${SpokenAsk.READ}", short, name, read, light = light)
        }
        return when (label) {
            Reminders.LABEL -> {
                val title = flat(args.word("title")).ifEmpty { "Reminder" }; val due = Reminders.due(args)
                val changes = summary.startsWith("Change ")
                card("Reminder: $title" + due?.let { ", ${moment(it, today)}" }.orEmpty(), if (changes) "Shall I change it?" else "Shall I set it?", "the reminder $title", light = true)
            }
            "email.send" -> {
                val to = people(args.word("to")); val body = MailText.clean(args.word("body")).trim()
                if (body.length <= LONG) card("To $to: ${flat(body, LONG)}", "Shall I send it?", "the mail to $to")
                else card("A mail to $to" + flat(args.word("subject")).let { if (it.isEmpty()) "" else ", about $it" }, "Shall I send it?", "the mail to $to", end(body))
            }
            "message.draft", "messages.draft" -> {
                val to = people(args.word("to")).ifEmpty { "nobody yet" }; val body = MailText.clean(args.word("body")).trim()
                if (body.length <= LONG) card("A message to $to" + if (body.isEmpty()) "" else ": ${flat(body, LONG)}", "Shall I open it for you to send?", "the message to $to")
                else card("A message to $to", "Shall I open it for you to send?", "the message to $to", end(body))
            }
            CalendarChange.LABEL -> plain(summary, "Shall I change it?", { a, b, c, d -> card(a, b, c, d) }, "the change in your calendar")
            else -> plain(summary, "Shall I do it?", { a, b, c, d -> card(a, b, c, d) }, ToolNames.plain(label).let { "\"$it\"" })
        }
    }

    /** The judge gets this and never the question of the card, which has words of the source. */
    const val WHICH_DAY = "Which day is it?"
    /** The card of events has its own words. New ones have no guests and go out again with Undo. One that is there may have some. [moved]: what the last change did, so that only that is said. */
    fun event(id: String, revision: Int, card: EventCard, moved: String = ""): AskedCard {
        val s = card.state.value; val question = card.question()
        return AskedCard(id, revision, ClockSay.of(if (moved.isEmpty()) card.spoken() else "${end(moved)} $question"), if (s.open > 0) WHICH_DAY else question,
            if (s.kept.size == 1) "the event ${flat(s.kept[0].event.title, 80)}" else "the ${s.kept.size} events", light = s.kept.none { it.fixed })
    }

    /**
     * [card] after a change, saying only what is different from [was]. Every value that differs is said, also one that nobody asked to change:
     * who hears the question must hear what the yes is for.
     */
    fun changed(card: AskedCard, label: String, was: JsonObject, now: JsonObject, today: LocalDate = LocalDate.now()): AskedCard {
        val keys = (was.keys + now.keys).filter { was[it] != now[it] }
        val parts = when (label) {
            Reminders.LABEL -> {
                val a = Reminders.due(was); val b = Reminders.due(now)
                if (b == null || keys.any { it != "title" && it != "due" }) null
                else listOfNotNull(flat(now.word("title")).takeIf { "title" in keys }, if (a == b) null else if (a?.toLocalDate() == b.toLocalDate()) clock.format(b) else moment(b, today))
            }
            "email.send" -> if (keys.any { it !in setOf("to", "subject", "body") }) null else listOfNotNull(
                "To ${people(now.word("to"))}".takeIf { "to" in keys }, "Subject: ${flat(now.word("subject"))}".takeIf { "subject" in keys },
                if ("body" !in keys) null else if (card.read.isEmpty()) flat(now.word("body"), LONG) else "The text is a new one")
            else -> null
        }
        if (parts.isNullOrEmpty()) return card
        val reads = if ("body" in keys) card.read else ""
        return card.copy(say = parts.joinToString(" ") { end(it.replaceFirstChar(Char::uppercase)) }.let(ClockSay::of).replaceFirstChar(Char::uppercase) + " " + if (reads.isEmpty()) card.short else SpokenAsk.READ, read = reads)
    }

    private fun people(to: String) = to.split(',', ';').map { a -> flat(a.substringBefore('<').trim().trim('"').ifEmpty { a.trim(' ', '<', '>') }, 60) }.filter { it.isNotEmpty() }
        .let { l -> if (l.size > 3) "${l.size} people" else if (l.size > 1) l.dropLast(1).joinToString(", ") + " and " + l.last() else l.firstOrNull().orEmpty() }

    /** What the card says, line by line. Its first line is mostly a question already, and only one is asked. */
    private fun plain(summary: String, short: String, card: (String, String, String, String) -> AskedCard, name: String): AskedCard {
        val lines = summary.lines().map { flat(it, 160) }.filter { it.isNotEmpty() }
        val said = StringBuilder()
        for (l in lines) { val s = end(l.trimEnd('?')); if (said.length + s.length > MOST) break; if (said.isNotEmpty()) said.append(' '); said.append(s) }
        return card(said.toString().ifEmpty { flat(summary, MOST) }, short, name, "")
    }
}
