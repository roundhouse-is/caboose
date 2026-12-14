package app.caboose.bills

import app.caboose.agent.AgentEvent
import app.caboose.agent.ToolDef
import app.caboose.agent.ToolEnv
import app.caboose.agent.obj
import app.caboose.data.Message
import app.caboose.docs.DocMessage
import app.caboose.docs.DocText
import app.caboose.net.RhException
import java.io.File

/** Lets a chat ask for the card of a bill that is in it. The model learns that the card is there and nothing that is on it, so it cannot change a number or repeat one from memory. */
object BillTool {
    const val NAME = "bill_read"
    const val LABEL = "bill.read"
    private const val BACK = 12
    internal const val SHOWN = "The app read the bill and shows a card with its payment details under your answer. You do not see the details and cannot change them. " +
        "Tell the user in one sentence to check the card there. Do not repeat or add payment details, and never say that the bill is right, safe or paid: only the user and their bank know that."
    internal const val NONE = "No payment details were found in the files and messages of this chat, and no card is shown. Ask the user for a photo in good light or the PDF, or to pick Scan a bill in the plus menu."

    val def = ToolDef(NAME, LABEL, "Show the user a card to pay a bill with their own bank app. Use it when the user wants to pay a bill or an invoice that is in this chat as a photo, a PDF or text. " +
        "The app reads the bill itself and pays nothing. Never type out bank details for a transfer yourself.", obj(required = emptyList()), "read", "auto", "Phone") { _, env -> run(env) }

    private suspend fun run(env: ToolEnv): String {
        val users = env.db.dao().messagesOnce(env.chat).filter { it.role == "user" }.takeLast(BACK)
        // Photos of one message are rows of their own with the same time.
        for (group in users.groupBy { it.createdAt }.values.reversed()) {
            val from = source(env, group) ?: continue
            env.progress("Reading the bill")
            val made = try { BillRun.read(env.ctx, from, env.prefs.value, if (env.temporary) null else env.db.bills(), env.mediaDir()) { p, n -> } } catch (_: java.io.IOException) { null } ?: continue
            env.show(AgentEvent.Bill(made.note, made.file?.path))
            return SHOWN
        }
        throw RhException(NONE)
    }

    private fun source(env: ToolEnv, group: List<Message>): BillSource? {
        val refs = group.flatMap { DocMessage.refs(it.content) }
        fun original(name: String) = BillOriginals.of(env.ctx, env.tempDir, name)
        val files = (group.filter { it.kind == "image" }.mapNotNull { m -> m.mediaPath?.let { p -> original(p.substringAfterLast('/')) ?: File(p).takeIf(File::isFile) } } + refs.mapNotNull { original(it.id) })
            // The pages of one PDF all point to the same file.
            .distinctBy { it.length() }
        val words = refs.filter { original(it.id) == null }.mapNotNull { r -> File(env.mediaDir(), r.id).takeIf(File::isFile)?.let { DocText.decode(it.readText())?.pages?.joinToString("\n") } } +
            group.map { it.content.substringBefore(DocMessage.MARK) }.filter { BillCheck.accounts(it).let { a -> a.good.isNotEmpty() || a.wrong.isNotEmpty() } }
        return if (files.isEmpty() && words.isEmpty()) null else BillSource(files, words.joinToString("\n"))
    }
}
