package app.caboose.docs

import app.caboose.mail.Full
import app.caboose.mail.MailBody
import app.caboose.mail.MailText
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * A mail that the person added to a message. It rides as a file does, see [DocMessage], with its own files after it. So what is sent is stored
 * with the message and never changes, and what does not fit is read with [DocTool]. The cases for both phones are in `mail-pick.json`.
 */
object ChatMail {
    /** What a [DocText.mail] is: the mail, or a file that came with the mail before it. */
    const val MAIL = "mail"
    const val WITH = "with"
    const val FROM = "Mail from "
    const val CAME = "With the mail. "
    const val FILE = "File with it: "
    const val LEFT_OUT = "The user left it out."
    const val LONG = "Long. The start goes along, the rest when the answer needs it."
    /** Cards that stand one by one. More become a single one. */
    const val CARDS = 3

    /** True when the mailbox was searched for this answer and no search found a mail. */
    fun nothingFound(steps: List<app.caboose.agent.ToolStep>): Boolean = steps.filter { it.name == "email_search" && it.status == "done" }.let { l -> l.isNotEmpty() && l.all { NONE in it.result } }
    private const val NONE = "No messages found."

    fun isMail(status: String) = status.startsWith(FROM)
    fun isWith(status: String) = status.startsWith(CAME)
    fun sender(status: String) = status.removePrefix(FROM)

    /** The mail as the model gets it. [id] is what the mail tools know it by. [files] go along and [left] stay behind, each with why. The mails before it come last, so they are the first to be cut. */
    fun text(m: Full, id: String, files: List<String>, left: List<Pair<String, String>>, zone: ZoneId): DocText {
        val h = m.header; val name = MailText.header(h.fromName); val split = MailBody.split(MailText.clean(m.parsed.text))
        val front = listOfNotNull(
            "From: " + if (name.isBlank()) h.from else "$name <${h.from}>", "To: ${MailText.header(m.to)}".takeIf { m.to.isNotBlank() },
            "Date: " + Instant.ofEpochMilli(h.dateMs).atZone(zone).format(DateTimeFormatter.ofPattern("EEE d MMM yyyy, HH:mm", Locale.ENGLISH)), "Subject: ${subject(m)}", "Id: $id",
        ) + files.map { "$FILE$it" } + left.map { (n, why) -> "Not with this message: $n. $why" }
        val body = split.own.ifBlank { "(no text)" } + if (split.quoted.isBlank()) "" else "\n\nEarlier mails in it:\n${split.quoted}"
        return DocText.ofLines(front.joinToString("\n") + "\n\n" + body).let { DocText(it.unit, it.pages, it.total, mail = MAIL) }
    }
    fun subject(m: Full) = MailText.header(m.header.subject).ifBlank { "No subject" }

    /** A page of [t] as a person reads it: without the number that the mail tools know a mail by, and speaking to them. */
    fun shown(t: DocText, page: Int): String {
        val p = t.pages[page]; if (t.mail != MAIL || page != 0) return p
        val end = p.indexOf("\n\n").let { if (it < 0) p.length else it }
        return p.substring(0, end).lines().filterNot { it.startsWith("Id: ") }.joinToString("\n") { it.replace(LEFT_OUT, "You left it out.") } + p.substring(end)
    }

    /** One mail of a message with what came with it, for a card. */
    class Card(val at: Int, val subject: String, val sender: String, val files: List<String>, val long: Boolean)
    /** The mails among the files of a message, given as name, state and whether all of it goes along. [Card.at] is the place of the mail among them. */
    fun cards(all: List<Triple<String, String, Boolean>>): List<Card> = all.indices.filter { isMail(all[it].second) }.map { i ->
        Card(i, all[i].first, sender(all[i].second), all.drop(i + 1).takeWhile { isWith(it.second) }.map { it.first }, !all[i].third)
    }
    /** What stands on a card of the files with a mail. */
    fun with(files: List<String>): String = when (files.size) { 0 -> ""; 1 -> "With ${files[0]}"; 2 -> "With ${files[0]} and ${files[1]}"; else -> "With ${files[0]} and ${files.size - 1} more files" }
    fun many(cards: List<Card>): Pair<String, String> {
        val files = cards.sumOf { it.files.size }; val who = cards.map { it.sender }.distinct()
        return "${cards.size} mails" + (if (files == 0) "" else if (files == 1) ", 1 file" else ", $files files") to
            when (who.size) { 1 -> who[0]; 2 -> "${who[0]} and ${who[1]}"; else -> "${who[0]}, ${who[1]} and ${who.size - 2} more" }
    }
}
