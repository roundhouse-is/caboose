package app.caboose.letters

import app.caboose.agent.AgentEvent
import app.caboose.agent.ToolDef
import app.caboose.agent.ToolEnv
import app.caboose.agent.obj
import app.caboose.mail.MailFiles
import app.caboose.net.RhException
import app.caboose.scan.PaperFind
import app.caboose.scan.PaperSource
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Lets a chat ask for the card of a letter that is in it or came with a mail. The card is the app's: the model learns that it is there, and cannot change a day on it. */
object LetterTool {
    const val NAME = "letter_read"
    const val LABEL = "letter.read"
    /** A typed message as long as this can be a letter itself. */
    private const val LONG = 300
    internal const val SHOWN = "The app read the letter and shows a card under your answer: what it wants, by when, and the next steps as buttons. The app checked each day against the letter and counted where only a period is given. You do not see the card and cannot change it. " +
        "Say in one or two sentences what the letter is about and point to the card. Name no day and count none, never say that the letter is genuine, and give no legal advice."
    internal const val NONE = "No letter was found in the files and messages of this chat, and no card is shown. Ask the user for a photo in good light or the PDF, or to pick Scan a bill or letter in the plus menu."

    val def = ToolDef(NAME, LABEL, "Show the user a card that says what a letter wants from them, by when, and what to do next. Use it when the user asks that about a letter, a notice, a form or another paper that is in this chat as a photo, a PDF or text, or that came with a mail. " +
        "The app reads the paper itself and counts the days, so do not count them yourself.", obj("attachment" to "Only for a file of a mail, after email_read opened it: its name", required = emptyList()), "read", "auto", "Phone") { a, env -> run(a, env) }

    private suspend fun run(a: JsonObject, env: ToolEnv): String {
        val name = (a["attachment"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
        val all = if (name.isNotEmpty()) listOf(MailFiles.paper(name) ?: throw RhException("No attachment \"${name.take(80)}\" is open. Open it with email_read first.")) else PaperFind.of(env) { it.length >= LONG }
        var why = ""
        for (from in all) {
            env.progress("Reading the letter")
            when (val made = read(from, env, here = name.isEmpty() && !from.card)) {
                is LetterRun.Letter -> { env.show(AgentEvent.Letter(made.note, made.path)); return SHOWN }
                is LetterRun.No -> { if (made.why == LetterSay.NO_SERVER || made.why == LetterSay.NOT_SET_UP) throw RhException(made.why); why = made.why }
                else -> {}
            }
        }
        throw RhException(if (why.isEmpty()) NONE else "$why No card is shown.")
    }

    private suspend fun read(from: PaperSource, env: ToolEnv, here: Boolean) = try { LetterRun.letter(env.ctx, from, env.prefs.value, LetterRun.Place(env.db, env.mediaDir(), env.temporary), here) } catch (_: java.io.IOException) { LetterRun.No(LetterSay.NOTHING) }
}
