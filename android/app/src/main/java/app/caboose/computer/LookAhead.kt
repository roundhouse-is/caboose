package app.caboose.computer

import kotlinx.coroutines.CancellationException
import java.util.concurrent.atomic.AtomicLong

/** What is known of one PDF or photo before a new one is made of it. The iPhone app has the same rules, held by `computer/look.json` and `computer/works.json`. */
sealed interface BeforeStart {
    /** The new file will not have these things of it. */
    data class WillLose(val what: Set<LeftBehind>) : BeforeStart
    data object NothingIsLost : BeforeStart
    /** Nothing can be made of it. */
    data class InTheWay(val why: ComputerWhy) : BeforeStart
    /** Never the same as [NothingIsLost]: the page says [ComputerWords.BEFORE_A_PDF] or [ComputerWords.BEFORE_A_PHOTO]. */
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
                if (what.isEmpty()) NothingIsLost else WillLose(what)
            }
            is ComputerLook.InTheWay -> InTheWay(look.content.why)
            ComputerLook.NotLookedAt, null -> NotKnown
        }
    }
}

/** Asks what new PDFs and photos will lose while the person still decides. The start does not wait for it. The computer has one look at a time for a phone. */
class LookAhead(private val call: suspend (ComputerCall) -> ComputerCallResult?) {
    private val newest = AtomicLong()

    /** One for each file of [job], in its order. Null when a newer look has begun: that one counts, and this answer is for files of before. */
    suspend fun into(job: ComputerWhatJobInner, can: List<String>): List<BeforeStart>? {
        val mine = newest.incrementAndGet()
        val asks = ComputerCan.LookInto in ComputerCan.read(can) && job.job.canLose
        val answer = if (!asks) null else try { call(ComputerCall.LookInto(ComputerCallLookIntoInner(job.job, job.from))) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        return if (newest.get() == mine) BeforeStart.read(job.from.size, answer) else null
    }
}

/** Of a zip the computer knows nothing. */
private val ComputerJob.canLose get() = when (this) {
    is ComputerJob.JoinPdfs, is ComputerJob.SplitPdf, is ComputerJob.SmallerPhotos, is ComputerJob.TurnPhotos, is ComputerJob.PhotosTo -> true
    is ComputerJob.Zip, ComputerJob.Unzip -> false
}
