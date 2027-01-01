package app.caboose.folders

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId

/** What a chat reads of a folder about health besides its entries. Both apps read health-facts.json. All data is invented. */
class HealthFactsTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/health-facts.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.on(k: String, or: Boolean) = this[k]?.jsonPrimitive?.booleanOrNull ?: or
    private val at = 1_770_000_000_000L; private val zone = ZoneId.of("Europe/Berlin")

    private fun whole(c: JsonObject): FolderWhole {
        val mails = c["mails"]!!.jsonArray.map { it.jsonObject }.map { m -> FolderMail(id = m.s("id").toLong(), folderId = 1, account = "", box = "", uid = m.s("id").toLong(), sender = "post@clinic.example", senderName = m.s("name"), subject = m.s("subject"),
            at = at + m.s("id").toLong() * 1000, text = m.s("text"), place = FolderMail.IN, readAt = 1, paper = if (m.on("paper", false)) FolderMail.ATTACHED else "") }
        val entries = c["entries"]!!.jsonArray.map { it.jsonObject }.map { e -> FolderEntry(id = e.s("id").toLong(), folderId = 1, kind = e.s("kind"), label = e.s("label"), words = e.s("words"), value = e.s("value"), quote = e.s("quote"),
            source = if (e.s("mail") == "0") FolderEntry.ADDED else FolderEntry.MAIL, sourceId = e.s("mail").toLong(), at = at, plan = e.s("plan"), doubt = if (e.on("sure", true)) "" else FolderEntry.AWAITS, fix = if (e.on("gone", false)) FolderEntry.GONE else "") }
        return FolderWhole(Folder(id = 1, name = "Your health", state = Folder.KEPT, kind = c.s("kind").ifEmpty { Folder.HEALTH }, createdAt = 1), mails, entries, zone)
    }

    @Test fun aChatGetsMedicinesAllergiesAndDiagnoses() {
        for (c in doc["cases"]!!.jsonArray.map { it.jsonObject }) {
            val got = HealthFacts.lines(whole(c), c.s("room").toInt())
            assertEquals(c.s("name"), c["lines"]!!.jsonArray.joinToString("\n") { it.jsonPrimitive.content }, got.joinToString("\n"))
        }
    }
    @Test fun thePageOfTheFolderHasThemBeforeItsEntries() {
        val w = whole(doc["cases"]!!.jsonArray[0].jsonObject)
        for (room in listOf(900, 1_500, 6_000)) { val p = FolderAsk.page(w, room); assertTrue("$room: $p", "Simvastatin, 20 mg, 1 a day" in p && p.length <= room) }
        val p = FolderAsk.page(w, 6_000); for (x in listOf("penicillin and hazelnuts", "High blood pressure", "Laktose, Ibuprofen")) assertTrue(p, x in p)
    }
    @Test fun aChatIsToldOnceWhereTheHealthOfTheUserStands() {
        val all = doc["cases"]!!.jsonArray.map { whole(it.jsonObject) }; val w = all[0]; val hint = doc.s("hint"); val name = HealthFacts.own(all)!!.folder.shown
        assertEquals(hint, FolderTail(emptyList(), health = name).of(emptyList()))
        assertEquals("not twice", "", FolderTail(emptyList(), health = name).of(listOf("Hello$hint")))
        FolderTail(listOf(FolderTail.card(w, FolderTail.Why.Named, "", 32_000, true)), health = name).of(emptyList()).let { assertTrue("the folder itself is there: $it", hint !in it && "Simvastatin" in it && "Ramipril" in it) }
        assertNull("the folder of somebody else", HealthFacts.own(all.filter { it.state.patient.isNotBlank() })); assertNull(HealthFacts.own(listOf(FolderWhole(w.folder, emptyList(), emptyList(), zone))))
    }

    /** In a middle window there is no room for the folder tool. Then the decision model says when the card has to come, and else the words. */
    @Test fun withoutTheToolTheCardComesWithAQuestionAboutTheHealthOfTheUser() {
        for (c in doc["asked"]!!.jsonArray.map { it.jsonArray }) assertEquals(c[0].jsonPrimitive.content, c[1].jsonPrimitive.boolean, HealthFacts.asked(c[0].jsonPrimitive.content))
        fun said(p: Double) = app.caboose.agent.Sensor.verdict(Json.parseToJsonElement("""{"needs_tools":{"noul":0.1},"own_health":{"noul":$p}}""").jsonObject, emptyList())
        assertTrue(said(0.9).health); assertTrue(said(0.65).health); assertFalse(said(0.4).health)
        for (c in doc["card"]!!.jsonArray.map { it.jsonArray }) {
            val other = c[2].jsonPrimitive.doubleOrNull?.let { ""","other_health":{"noul":$it}""" }.orEmpty()
            val v = app.caboose.agent.Sensor.verdict(Json.parseToJsonElement("""{"own_health":{"noul":${c[1]}}$other}""").jsonObject, emptyList(), text = c[0].jsonPrimitive.content)
            assertEquals(c[0].jsonPrimitive.content, c[3].jsonPrimitive.boolean, v.health)
        }
        assertEquals(doc["other"]!!.jsonPrimitive.content, app.caboose.agent.Sensor.questions(emptyList(), health = true)["other_health"]!!.jsonObject["instructions"]!!.jsonPrimitive.content)
        val own = whole(doc["cases"]!!.jsonArray[0].jsonObject)
        for (c in doc["names"]!!.jsonArray.map { it.jsonArray }) assertEquals(c[0].jsonPrimitive.content, c[1].jsonPrimitive.boolean, HealthFacts.names(own, c[0].jsonPrimitive.content))
        assertEquals(doc["question"]!!.jsonPrimitive.content, app.caboose.agent.Sensor.questions(emptyList(), health = true)["own_health"]!!.jsonObject["instructions"]!!.jsonPrimitive.content)
        assertEquals(doc["from_here"]!!.jsonPrimitive.content, HealthWords.FROM_HERE)
        assertTrue("own_health" in app.caboose.agent.Sensor.questions(emptyList(), health = true)); assertFalse("asked only where it counts", "own_health" in app.caboose.agent.Sensor.questions(emptyList()))
        val t = FolderTail(listOf(FolderTail.card(whole(doc["cases"]!!.jsonArray[0].jsonObject), FolderTail.Why.Named, "", 61_440, false))).of(emptyList())
        for (x in listOf("Simvastatin, 20 mg, 1 a day", "Metformin, 500 mg, 2 a day", "penicillin and hazelnuts", HealthWords.FROM_HERE)) assertTrue("$x in $t", x in t)
    }

    @Test fun healthGuidanceKeepsInteractionAndExtraDoseRules() {
        assertEquals(doc["from_here"]!!.jsonPrimitive.content, HealthWords.FROM_HERE)
        assertEquals(doc["from_here_small"]!!.jsonPrimitive.content, HealthWords.FROM_HERE_SMALL)
        for (p in listOf(HealthWords.FROM_HERE, HealthWords.FROM_HERE_SMALL)) {
            val low = p.lowercase()
            assertFalse("cannot tell" in low)
            for (need in listOf("safe or fine", "no known interaction", "pharmacy", "never \"safe\"", "missed", "extra dose", "plain no", "no double dose", "no more than prescribed", "leaflet", "not dangerous")) {
                assertTrue("$need in $p", need in low)
            }
        }
        assertTrue("FROM_HERE_SMALL length ${HealthWords.FROM_HERE_SMALL.length}", HealthWords.FROM_HERE_SMALL.length <= 620)
        val allergy = FolderMail(id = 11, folderId = 1, account = "", box = "", uid = 11, sender = "post@clinic.example", senderName = "Practice Dr. Weidmann", subject = "Allergy pass", at = at + 11_000, text = "Allergy pass\nMia Berg is allergic to penicillin and hazelnuts.\nKeep it with you.", place = FolderMail.IN, readAt = 1, paper = FolderMail.ATTACHED)
        val meds = listOf(
            FolderEntry(id = 1, folderId = 1, kind = "medicine", words = "20 mg", value = "Simvastatin", quote = "Added by you", source = FolderEntry.ADDED, sourceId = 0, at = at, plan = """{"per_day":"1"}"""),
            FolderEntry(id = 2, folderId = 1, kind = "medicine", words = "500 mg", value = "Metformin", quote = "Added by you", source = FolderEntry.ADDED, sourceId = 0, at = at, plan = """{"per_day":"2"}"""),
        )
        val folder = Folder(id = 1, name = "Your health", state = Folder.KEPT, kind = Folder.HEALTH, createdAt = 1, checkedAt = at)
        val w = FolderWhole(folder, listOf(allergy), meds, zone)
        val room = app.caboose.agent.Budget.forCtx(8_192).toolResultChars
        val foot = app.caboose.agent.StepText.forModel(HealthWords.FROM_HERE_SMALL + " Name where it comes from: the sender and the day of the mail, or that the user said it. Say so when an entry is not confirmed, not checked or undecided. If the answer is not in here, say that, or call this again with words to search for in its mails. The folder is on the screen and opens with a tap.")
        val head = FolderAsk.about(w, "", app.caboose.ui.FolderWords.checked(at, now = at)) + "\n"
        val left = room - head.length - foot.length
        val page = FolderAsk.page(w, left - 1)
        assertTrue("page length ${page.length} > ${left - 1}", page.length <= left - 1)
        for (x in listOf("Metformin, 500 mg, 2 a day", "Simvastatin, 20 mg, 1 a day", "penicillin and hazelnuts")) assertTrue("$x in $page", x in page)
        val waiting = FolderMail(id = 12, folderId = 1, account = "", box = "", uid = 12, sender = "post@clinic.example", senderName = "Practice", subject = "Follow-up", at = at + 12_000, text = "Please call.", place = FolderMail.WAITS)
        val wWait = FolderWhole(folder, listOf(allergy, waiting), meds, zone)
        val headWait = FolderAsk.about(wWait, "", app.caboose.ui.FolderWords.checked(at, now = at)) + "\n"
        val linesWait = HealthFacts.lines(wWait, (room - headWait.length - foot.length - 1) * 2 / 3).joinToString("\n")
        assertFalse(linesWait, HealthFacts.CUT in linesWait)
        for (x in listOf("Metformin, 500 mg, 2 a day", "Simvastatin, 20 mg, 1 a day", "penicillin and hazelnuts")) assertTrue("$x in $linesWait", x in linesWait)
    }

    /** What the start says goes where: a chat sends what it needs, and to a server that is not always the one that reads papers. */
    @Test fun theStartSaysWhatLeavesThePhone() = assertEquals(doc["start"]!!.jsonPrimitive.content, HealthWords.startLine("Example AI"))
}
