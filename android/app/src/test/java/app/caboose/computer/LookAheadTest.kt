package app.caboose.computer

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

/** What the phone may say about PDFs before a new one is made. The iPhone app reads the same cases. */
class LookAheadTest {
    private fun vector(name: String) = Json.parseToJsonElement(javaClass.getResource("/computer/$name.json")!!.readText())
    private fun words(e: JsonElement?) = e?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
    private fun file(path: String) = ComputerPick("f-1", path)
    private val join = ComputerJob.JoinPdfs(ComputerJobJoinPdfsInner("All"))
    private val word = listOf("lookInto")

    private fun said(b: BeforeStart) = when (b) {
        is BeforeStart.WillLose -> b.what.joinToString(" ") { it.word }
        BeforeStart.NothingIsLost -> "nothingIsLost"
        is BeforeStart.InTheWay -> "inTheWay ${b.why.string}"
        BeforeStart.NotKnown -> "notKnown"
    }

    /** What the desktop project says each file counts as, in our words. */
    private fun meant(e: JsonElement): String {
        val content = e.jsonObject["content"]?.jsonObject
        return when (val type = e.jsonObject["type"]!!.jsonPrimitive.content) {
            "willLose" -> words(content!!["leftBehind"]).joinToString(" ").ifEmpty { "nothingIsLost" }
            "inTheWay" -> "inTheWay ${content!!["why"]!!.jsonPrimitive.content}"
            else -> { assertEquals("notLookedAt", type); "notKnown" }
        }
    }

    @Test fun whatNobodyKnowsIsNeverSaidToBeWithoutLoss() = runBlocking {
        val cases = vector("look").jsonArray.map { it.jsonObject }
        assertEquals(7, cases.size)
        for (c in cases) {
            val from = c["from"]!!.jsonArray.map { Json.decodeFromJsonElement<ComputerPick>(it) }
            val asked = mutableListOf<ComputerCall>()
            val answer = c["answer"].takeIf { it is JsonObject }?.let { ContractReading.read<ComputerCallResult>("$it")!! }
            val each = LookAhead { asked += it; answer }.into(ComputerWhatJobInner(join, from), words(c["can"]))!!
            assertEquals("$c", c["each"]!!.jsonArray.map(::meant), each.map(::said))
            assertEquals("$c", if ("lookInto" in words(c["can"])) listOf(ComputerCall.LookInto(ComputerCallLookIntoInner(join, from))) else emptyList(), asked)
        }
    }

    @Test fun aLookThatIsNotUnderstoodIsNotKnown() = runBlocking {
        val cases = vector("works").jsonObject["looks"]!!.jsonArray.map { it.jsonObject }
        assertEquals(10, cases.size)
        for (c in cases) {
            val job = when (val name = c["job"]!!.jsonPrimitive.content) {
                "joinPdfs" -> join
                "splitPdf" -> ComputerJob.SplitPdf(ComputerJobSplitPdfInner(listOf("1")))
                "smallerPhotos" -> ComputerJob.SmallerPhotos(ComputerJobSmallerPhotosInner(1600))
                "turnPhotos" -> ComputerJob.TurnPhotos(ComputerJobTurnPhotosInner(90))
                "photosTo" -> ComputerJob.PhotosTo(ComputerJobPhotosToInner("jpeg"))
                "unzip" -> ComputerJob.Unzip
                else -> { assertEquals("zip", name); ComputerJob.Zip(ComputerJobZipInner("All")) }
            }
            var asks = false
            val says = words(c["says"])
            val each = LookAhead { asks = true; ContractReading.read("""{"type":"looked","content":{"files":${c["files"]}}}""") }.into(ComputerWhatJobInner(job, says.indices.map { file("$it.pdf") }), word)
            assertEquals("$c", says, each!!.map(::said))
            assertEquals("$c", c["asks"]!!.jsonPrimitive.boolean, asks)
        }
    }

    @Test fun aLineThatBreaksIsNotKnownAndAPageThatClosesEndsTheLook() = runBlocking {
        val job = ComputerWhatJobInner(join, listOf(file("One.pdf"), file("Two.pdf")))
        assertEquals(listOf(BeforeStart.NotKnown, BeforeStart.NotKnown), LookAhead { throw IOException() }.into(job, word))
        assertEquals(listOf(BeforeStart.NotKnown, BeforeStart.NotKnown), LookAhead { throw IllegalStateException() }.into(job, word))
        assertTrue(runCatching { LookAhead { throw CancellationException() }.into(job, word) }.exceptionOrNull() is CancellationException)
    }

    /** The answer to the first look comes late, and for other files. */
    @Test fun onlyTheNewestLookCounts() = runBlocking {
        fun looked(vararg what: String) = ComputerCallResult.Looked(ComputerLooked(listOf(ComputerLook.WillLose(ComputerLookWillLoseInner(what.toList())))))
        val answers = List(2) { CompletableDeferred<ComputerCallResult>() }
        var calls = 0
        val ahead = LookAhead { answers[calls++].await() }
        val first = async { ahead.into(ComputerWhatJobInner(join, listOf(file("One.pdf"))), word) }
        yield()
        val second = async { ahead.into(ComputerWhatJobInner(join, listOf(file("Two.pdf"))), word) }
        yield()
        answers[0].complete(looked())
        assertNull(first.await())
        answers[1].complete(looked("signatures"))
        assertEquals(listOf(BeforeStart.WillLose(setOf(LeftBehind.Signatures))), second.await())
        assertEquals(2, calls)
    }
}
