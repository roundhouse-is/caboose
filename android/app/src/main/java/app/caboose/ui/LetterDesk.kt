package app.caboose.ui

import android.content.Context
import android.net.Uri
import app.caboose.agent.ToolStep
import app.caboose.bills.BillSay
import app.caboose.calendar.CalendarAdd
import app.caboose.data.Message
import app.caboose.data.Prefs
import app.caboose.folders.FolderDesk
import app.caboose.letters.*
import app.caboose.scan.PaperSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime

/** What a person does with the letters of a chat. They come in through [BillDesk], which tells bills and letters apart. */
class LetterDesk(
    private val ctx: Context, private val scope: CoroutineScope, private val prefs: Prefs, private val say: (String) -> Unit, private val here: () -> BillDesk.Place,
    /** Asks for and runs one step of a tool, as after "Ask again". Gives the step as it ended, null when something else is running. */
    private val tool: (String, ToolStep, (ToolStep) -> Unit) -> Boolean,
    private val send: (String, List<Attachment>) -> Boolean,
) {
    private fun change(m: Message, then: (LetterNote, LetterNote) -> Unit = { _, _ -> }, f: suspend (LetterNote) -> LetterNote) { val db = here().db; scope.launch { withContext(NonCancellable) { LetterKeep.change(ctx, db, m.id, f) }?.let { (a, b) -> then(a, b) } } }

    /** One card lists all the days, and one OK saves them. In auto mode the tap is the OK. */
    fun calendar(m: Message, n: LetterNote) {
        val step = ToolStep("letter-${m.id}", CalendarAdd.LABEL, LetterSteps.events(n.letter).toString(), "running", risk = "phone")
        if (!tool(m.conversationId, step) { if (it.status == "failed") say(it.result.removePrefix("Error: ")) else if (it.result.startsWith(CalendarAdd.THERE)) say("${CalendarAdd.THERE}.") }) say("Wait for the answer first.")
    }

    /** Every day of the card gets its notices. Those that an earlier tap made, and that are over or were deleted, count no more. */
    fun remind(m: Message) = change(m) { it.copy(since = LocalDateTime.now().toString(), reminders = emptyList()) }

    /** The notices follow a day that was put right. */
    fun fix(m: Message, f: (LetterNote) -> LetterNote) = change(m, { a, b -> if (a.reminders != b.reminders) say(if (b.reminders.isEmpty()) "Nothing reminds you of this letter any more." else "The reminders follow the change.") }) { f(it) }

    fun done(m: Message, i: LetterItem? = null) = change(m) { n -> LocalDate.now().let { if (i == null) n.copy(doneOn = "$it") else n.did(i, it) } }
    /** The notices that are still ahead come back too. */
    fun undone(m: Message, i: LetterItem? = null) = change(m) { if (i == null) it.undone() else it.undid(i) }

    /** The answer is written in the chat, where it can be changed, copied, or made a draft in the mailbox. Nothing is sent. */
    fun answer(m: Message, n: LetterNote) {
        val words = if (n.here) null else LetterRun.words(m, n)
        // Only the app's own words are in the message. What the letter says stays in the file, which is marked as data.
        val ask = if (words != null) "Write my answer to this letter" else "Write my answer to the letter above"
        if (!send("$ask, in the language of the letter. Leave a gap in square brackets for what you do not know. Only write it, do not send it.", listOfNotNull(words?.let { Attachment.Doc("letter", it) }))) say("Wait for the answer first.")
    }

    /** Puts what the letter says into the folder that has its number. */
    fun keep(m: Message) = change(m) { n ->
        if (n.folder == 0L || n.kept) return@change n
        val all = LetterSteps.entries(n.letter, n.folder, m.id, System.currentTimeMillis())
        FolderDesk.word(ctx, n.folder) { it.add(n.folder, all) }
        n.copy(kept = true)
    }
}
