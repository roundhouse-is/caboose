package app.caboose.computer

import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

/** What is known of one PDF before a new one is made of it. The iPhone app has the same rules, held by `computer/look.json` and `computer/works.json`. */
sealed interface BeforeStart {
    /** The new PDF will not have these things of it. */
    data class WillLose(val what: Set<LeftBehind>) : BeforeStart
    data object NothingIsLost : BeforeStart
    /** Nothing can be made of it. */
    data class InTheWay(val why: ComputerWhy) : BeforeStart
    /** Never the same as [NothingIsLost]: the page says [ComputerWords.BEFORE_A_PDF]. */
    data object NotKnown : BeforeStart

    companion object {
        /** One for each of [count] files. [answer] is null when none came. */
        fun read(count: Int, answer: ComputerCallResult?): List<BeforeStart> {
            val files = (answer as? ComputerCallResult.Looked)?.content?.files.orEmpty()
            return List(count) { i -> read(files.getOrNull(i)) }
        }

        private fun read(look: ComputerLook?): BeforeStart = when (look) {
            is ComputerLook.WillLose -> {
                val what = LeftBehind.read(look.content.leftBehind)
                // Something is lost that this app has no word for.
                if (look.content.leftBehind.isEmpty()) NothingIsLost else if (what.isEmpty()) NotKnown else WillLose(what)
            }
            is ComputerLook.InTheWay -> InTheWay(look.content.why)
            ComputerLook.NotLookedAt, null -> NotKnown
        }
    }
}

/** Asks what new PDFs will lose while the person still decides. The start does not wait for it. The computer has one look at a time for a phone. */
class LookAhead(private val call: suspend (ComputerCall) -> ComputerCallResult?) {
    private val newest = AtomicLong()

    /** One for each file of [job], in its order. Null when a newer look has begun: that one counts, and this answer is for files of before. */
    suspend fun into(job: ComputerWhatJobInner, can: List<String>): List<BeforeStart>? {
        val mine = newest.incrementAndGet()
        val asks = ComputerCan.LookInto in ComputerCan.read(can) && (job.job is ComputerJob.JoinPdfs || job.job is ComputerJob.SplitPdf)
        val answer = if (asks) try { call(ComputerCall.LookInto(ComputerCallLookIntoInner(job.job, job.from))) } catch (_: IOException) { null } else null
        return if (newest.get() == mine) BeforeStart.read(job.from.size, answer) else null
    }
}
