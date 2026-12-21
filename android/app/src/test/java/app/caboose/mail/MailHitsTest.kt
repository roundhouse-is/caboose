package app.caboose.mail

import app.caboose.agent.StepText
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** What a mail search gives the model of each hit: enough to answer from, so it needs no other tool to tell two bookings apart. */
class MailHitsTest {
    private val now = 1_800_000_000_000L
    private fun args(s: String) = Json.parseToJsonElement(s).jsonObject
    private val filler = "Hello Sam, thank you for choosing Example Trips. Manage your booking online at any time. "

    @Test fun theTextAroundTheWordsIsCutAsOnTheIphone() {
        val cases = Json.parseToJsonElement(javaClass.getResource("/mail-hits.json")!!.readText()).jsonObject["cases"]!!.jsonArray
        assertEquals(7, cases.size)
        for (c in cases.map { it.jsonObject }) {
            val got = MailText.around(c["text"]!!.jsonPrimitive.content, c["words"]!!.jsonArray.map { it.jsonPrimitive.content }, c["most"]!!.jsonPrimitive.int)
            assertEquals(c["name"]!!.jsonPrimitive.content, c["want"]!!.jsonPrimitive.content, got)
            assertTrue(got.length <= c["most"]!!.jsonPrimitive.int)
        }
    }

    @Test fun aHitCarriesTheSenderTheWholeSubjectTheDayAndTheWordsAroundTheMatch() = runBlocking<Unit> {
        val subject = "Thanks! Your car rental with Northwind Cars at North Airport is confirmed, booking NW-20417"
        val text = filler.repeat(4) + "Your car rental with Northwind Cars at North Airport is confirmed. Pick-up Thu 8 Jan 2026 10:00, return Mon 12 Jan 2026. " + filler.repeat(3)
        val hit = Full(Header(4, "bookings@trips.example", "Example Trips", subject, now - 40L * 86_400_000), "", Parsed(emptyMap(), text, emptyList(), emptyList()))
        val other = Full(Header(3, "news@air.example", "Example Air", "Thanks for booking with Example Air", now - 50L * 86_400_000), "", Parsed(emptyMap(), filler.repeat(5), emptyList(), emptyList()))
        val ops = MailOps({ listOf(linked(FakeBackend(listOf(hit, other)))) }, MailSecrets { now }, { now })
        val out = ops.search(args("""{"text":"car rental","all":true}"""))
        assertTrue(out, "from: Example Trips <bookings@trips.example>" in out)
        assertTrue("the whole subject", "subject: $subject\n" in out)
        assertTrue("the sent day", "date: 2026-12-06T08:00:00Z" in out)
        assertTrue("the words around the match, with the day of the pick-up", "Pick-up Thu 8 Jan 2026 10:00" in out)
        assertTrue("a hit with no match starts at the top", "---\nHello Sam, thank you" in out)
        val bodies = Regex("---\n(.*)\n</email_data>").findAll(out).map { it.groupValues[1] }.toList()
        assertEquals(2, bodies.size); assertTrue(bodies.all { it.length <= MailOps.SNIPPET })
    }

    @Test fun theSearchToolSaysOnceThatAHitAnswersMostQuestions() {
        val d = MailTools.all.first { it.name == "email_search" }.description
        assertTrue(d, "A hit's own words answer most questions; read a message only for what they leave out." in d)
    }

    @Test fun aStepShowsWhatHappenedAndLeavesOutWhatIsForTheModel() {
        val result = "2 folders fit:\nf1: Lisbon trip\nf2: Lisbon flat" + StepText.forModel("Ask the user which one is meant, and then call this again with its id.")
        assertTrue(StepText.FOR_MODEL in result)
        assertEquals("2 folders fit:\nf1: Lisbon trip\nf2: Lisbon flat", StepText.shown("folder", StepText.mail("folder", result)))
        assertEquals("No folders yet.", StepText.shown("folder", "No folders yet."))
    }
}
