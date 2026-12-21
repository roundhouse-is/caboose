package app.caboose.folders

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** The cases in trip-numbers.json, which the iPhone app reads too. */
class TripNumbersTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/trip-numbers.json")!!.readText()).jsonObject
    private val json = Json { ignoreUnknownKeys = true }
    private val zone = ZoneId.of("Europe/Berlin")
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.l(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonObject }
    private fun ms(day: String) = LocalDate.parse(day).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()

    private fun mails(o: JsonObject) = o.l("mails").map { m ->
        FolderMail(id = m.s("id").toLong(), folderId = 1, account = "a", box = "INBOX", uid = m.s("id").toLong(), sender = m.s("sender"), senderName = m.s("name"), subject = "Booking", at = ms(m.s("at")), text = "", place = FolderMail.IN)
    }
    private fun at(mails: List<FolderMail>, o: JsonObject) = mails.first { it.id == o.s("mail").toLong() }.at
    private fun numbers(o: JsonObject, mails: List<FolderMail>) = o.l("numbers").map { n ->
        val day = n["day"]?.jsonPrimitive?.booleanOrNull
        FolderEntry(id = n.s("id").toLong(), folderId = 1, kind = n.s("kind"), label = n.s("label"), words = n.s("words"), value = n.s("value"), quote = n.s("value"), sourceId = n.s("mail").toLong(),
            at = at(mails, n), doubt = n.s("doubt"), plan = NumberFor(n.s("for"), day).text)
    }
    private fun rows(l: List<NumberLine>) = l.map { listOf(it.label, it.value, it.look.name.lowercase()) }
    private fun want(a: JsonArray?) = a.orEmpty().map { r -> r.jsonArray.map { it.jsonPrimitive.content } }

    @Test fun eachDayShowsWhatTheCaseSays() {
        val t = doc["trip"]!!.jsonObject; val mails = mails(t)
        val plans = t.l("plans").map { p -> FolderEntry(id = p.s("id").toLong(), folderId = 1, kind = Leg.KIND, value = p.s("start"), quote = p.s("start"), sourceId = p.s("mail").toLong(), at = at(mails, p), plan = json.decodeFromJsonElement<Leg>(p["leg"]!!).text) }
        val state = FolderState(mails, plans + numbers(t, mails), zone)
        val trip = FolderTrip.of(state, zone)!!
        for (d in doc.l("days")) {
            val today = d.s("today"); val n = TripNumbers.of(state, trip, LocalDate.parse(today))
            assertEquals("$today titles", d.l("groups").map { it.s("title") }, n.groups.map { it.title })
            d.l("groups").zip(n.groups).forEach { (w, g) ->
                assertEquals("$today ${g.title} line", w.s("line"), g.line)
                assertEquals("$today ${g.title} shown", want(w["shown"]?.jsonArray), rows(g.shown))
                assertEquals("$today ${g.title} rest", want(w["rest"]?.jsonArray), rows(g.rest))
                assertEquals("$today ${g.title} more", w.s("more"), g.more)
            }
            assertEquals("$today over", d["over"]!!.jsonArray.map { it.jsonPrimitive.content }, n.over.map { it.title })
            val loose = d["loose"]!!.jsonObject
            assertEquals("$today loose", want(loose["rows"]?.jsonArray), rows(n.loose?.shown.orEmpty()))
            assertEquals("$today loose title", TripNumbers.LOOSE, n.loose?.title)
            assertEquals("$today loose line", loose.s("line"), n.loose?.line)
        }
    }

    @Test fun aNumberJoinsTheBookingItNames() {
        val f = doc["for"]!!.jsonObject
        val legs = f.l("bookings").map { Leg(Leg.TRAIN, number = it.s("number"), booking = it.s("booking")) }
        for (c in f.l("cases")) assertEquals(c.s("for"), c["joins"]?.jsonPrimitive?.intOrNull, TripNumbers.joins(c.s("for"), legs))
    }

    @Test fun theDecisionModelSaysWhatIsNeededOnTheDay() {
        val n = doc["need"]!!.jsonObject
        assertEquals(n.s("question"), TripNumbers.NEED)
        assertEquals(n["enough"]!!.jsonPrimitive.double, TripNumbers.NEED_ENOUGH, 0.0)
        for (a in n.l("answers")) assertEquals(a.toString(), a["day"]?.jsonPrimitive?.booleanOrNull, TripNumbers.needed(a["p"]?.jsonPrimitive?.doubleOrNull))
    }

    @Test fun anotherFolderHasOneGroupWithMoreAfterThree() {
        val p = doc["plain"]!!.jsonObject; val mails = mails(p)
        val numbers = numbers(p, mails)
        val g = TripNumbers.plain(FolderState(mails, numbers, zone), numbers)
        assertEquals(want(p["shown"]?.jsonArray), rows(g.shown))
        assertEquals(want(p["rest"]?.jsonArray), rows(g.rest))
        assertEquals(p.s("more"), g.more)
    }

    @Test fun theQuestionIsAskedAtReadingForAnOtherNumberOfABooking() = kotlinx.coroutines.runBlocking {
        val plan = FolderEntry(id = 1, kind = Leg.KIND, value = "2027-01-08T12:30", quote = "q", sourceId = 7, plan = Leg(Leg.CAR, name = "Kestrel Cars", booking = "1210 5583").text)
        val code = FolderEntry(id = 2, kind = "number", label = "other", words = "Key box code", value = "4471", quote = "The key box code is 4471.", sourceId = 7)
        val booking = FolderEntry(id = 3, kind = "number", label = "booking", value = "1210 5583", quote = "q", sourceId = 7)
        val asked = ArrayList<JsonObject>()
        val out = TripNumbers.asked(listOf(plan, code, booking)) { asked += it; 0.8 }
        assertEquals(listOf("4471"), asked.map { it["number"]?.jsonPrimitive?.content })
        assertEquals(true, NumberFor.of(out[1]).day)
        assertEquals(NumberFor(), NumberFor.of(out[2]))
        assertNull("no answer", NumberFor.of(TripNumbers.asked(listOf(plan, code)) { null }[1]).day)
        val loose = code.copy(sourceId = 8)
        assertEquals("no booking in its mail", listOf(plan, loose), TripNumbers.asked(listOf(plan, loose)) { error("not asked") })
    }

    @Test fun whatTheReadingSaidOfANumberIsKeptAsText() {
        val n = NumberFor("IC 2417", true)
        assertEquals("""{"for":"IC 2417","day":true}""", n.text)
        assertEquals(n, NumberFor.of(FolderEntry(kind = "number", quote = "q", plan = n.text)))
        assertEquals("", NumberFor().text)
        assertEquals(NumberFor(), NumberFor.of(FolderEntry(kind = "number", quote = "q", plan = "not json")))
    }
}
