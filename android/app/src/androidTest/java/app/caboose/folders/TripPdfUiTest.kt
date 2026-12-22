package app.caboose.folders

import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.docs.PdfWords
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The four invented tickets, read through the app's own PDF reader and FolderWork, on a phone. */
@RunWith(AndroidJUnit4::class)
class TripPdfUiTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val base = Instant.parse("2026-12-22T09:00:00Z").toEpochMilli()

    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.obj(k: String) = this[k]!!.jsonObject
    private fun JsonObject.arr(k: String) = this[k]!!.jsonArray.map { it.jsonObject }

    private fun readPdf(name: String): String {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val bytes = javaClass.getResourceAsStream("/papers/$name")!!.use { it.readBytes() }
        val file = File(ctx.cacheDir, "trip-$name").also { it.writeBytes(bytes) }
        return try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfWords.read(fd) { _, _ -> }.pages.joinToString("\n") }
        } finally { file.delete() }
    }

    @Test fun allFourInventedPdfsReadThroughTheAppsReaderGiveTheirTrainsAndCards() = runBlocking {
        val doc = Json.parseToJsonElement(javaClass.getResource("/tickets.json")!!.readText()).jsonObject
        val pairs = doc.arr("pairs")
        for ((pairId, outName, backName) in listOf(Triple("early", "way-out.pdf", "way-back.pdf"), Triple("late", "way-out-late.pdf", "way-back-late.pdf"))) {
            val pair = pairs.first { it.s("id") == pairId }
            val outText = readPdf(outName)
            val backText = readPdf(backName)
            assertTrue("$outName opened with its table columns: ${outText.take(160)}", "Ammerfeld Hbf" in outText && "13:14" in outText && "ICE 9903" in outText)
            assertTrue("$backName opened with its table columns", "Tindvik" in backText && "11:03" in backText && "ICE 9598" in backText)
            val dao = FakeFolders()
            val folder = dao.insert(Folder(name = "Trip $pairId", kind = Folder.TRIP, state = Folder.KEPT, createdAt = base, checkedAt = base, said = Folder.NONE))
            val out = FolderPapers.added(folder, FolderMail.SHARED, outName, base, outText)
            val back = FolderPapers.added(folder, FolderMail.SHARED, backName, base + 1_000, backText)
            dao.insertMail(out); dao.insertMail(back)
            val outRead = pair.obj("outRead").toString()
            val backRead = pair.obj("backRead").toString()
            val outTerms = pair.obj("outTerms").toString()
            val backTerms = pair.obj("backTerms").toString()
            val work = FolderWork(dao, { emptyList() }, {
                FolderModel(8_000) { system, user ->
                    val backPaper = "Rückfahrt" in user
                    when {
                        system.startsWith("You read an agreement") -> if (backPaper) backTerms else outTerms
                        system == FolderRead.entries("English") -> if (backPaper) backRead else outRead
                        else -> """{"entries":[]}"""
                    }
                }
            }, { base + 2_000 }, zone, "English")
            work.read(folder)
            val state = FolderState(dao.mailsOnce(folder), dao.entriesOnce(folder), zone)
            assertEquals("$pairId: four trains from the four PDFs: ${dao.entriesOnce(folder).map { e -> "${e.kind}:${e.value}:${e.doubt}:${Leg.of(e)?.number}:${e.quote.take(40)}" }}",
                4, state.plans.count { Leg.of(it)?.moves == true })
            val agreements = AgreementTerms.of(dao.entriesOnce(folder), dao.mailsOnce(folder), zone).agreements.filter { it.kind == "train" }
            assertEquals("$pairId: two ticket card agreements: ${agreements.map { it.key }}", 2, agreements.size)
            val titles = agreements.map { TermsView.card(it, it.kind, LocalDate.of(2026, 12, 22)).title }.sorted()
            val cards = pair.arr("cards").map { it.s("title") }.sorted()
            assertEquals("$pairId: cards named from the papers", cards, titles)
            assertTrue("$pairId: uncovered trains have open steps: ${state.openSteps.map { it.words }}", state.openSteps.count { it.label == "cover" } >= 1)
            val trip = FolderTrip.of(state, zone, least = 1)!!
            val firstUncovered = state.plans.first { Leg.of(it)?.notCovered == true && Leg.of(it)?.number == "RE96" }
            val now = java.time.LocalDateTime.parse(firstUncovered.value).atZone(zone).minusMinutes(30).toInstant()
            val next = trip.next(now).map { it.words }
            assertTrue("$pairId: uncovered line has a full stop before its sentence: $next", next.any { "18:09. This ticket does not cover" in it })
        }
    }
}
