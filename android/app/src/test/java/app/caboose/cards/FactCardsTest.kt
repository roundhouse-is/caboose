package app.caboose.cards

import app.caboose.agent.StepText
import app.caboose.agent.ToolStep
import app.caboose.net.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** The rules of `answer-cards.json`, which the iPhone runs too. */
class FactCardsTest {
    private val v = Json.parseToJsonElement(javaClass.getResource("/answer-cards.json")!!.readText()).jsonObject
    private val zone = ZoneId.of(v.s("zone"))
    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content
    private fun JsonObject.maybe(k: String) = this[k]?.jsonPrimitive?.content
    private fun JsonObject.list(k: String) = this[k]?.jsonArray?.map { it.jsonPrimitive.content }
    private fun cases(k: String) = v[k]!!.jsonArray.map { it.jsonObject }
    private fun JsonObject.card() = Json.decodeFromJsonElement<FactCard>(this["card"]!!)
    private fun JsonObject.now() = LocalDateTime.parse(s("now"))

    @Test fun freeTimeLiesBetweenTwoEntries() = cases("free").forEach { c ->
        assertEquals(c.s("name"), c["free"]!!.jsonArray.map { it.jsonObject }.map { Triple(it["after"]!!.jsonPrimitive.int, it.s("from"), it.s("to")) },
            FactCards.free(c.card(), c.now(), zone).map { Triple(it.after, it.from.toString(), it.to.toString()) })
    }

    @Test fun freeTimeHasItsWords() {
        val c = cases("free").first(); val f = FactCards.free(c.card(), c.now(), zone).first(); val w = v["freeWords"]!!.jsonObject
        assertEquals(w.s("words"), FactCards.freeWords(f)); assertEquals(w.s("chip"), FactCards.freeChip(f, LocalDate.parse("2026-12-25")))
    }

    @Test fun aCardFoldsWhenTheAnswerListsItsRows() = cases("folds").forEach { c ->
        assertEquals(c.s("name"), c["folds"]!!.jsonPrimitive.boolean, FactCards.folds(c.card(), c.s("said")))
    }

    @Test fun cardsStandInOrder() = cases("arrange").forEach { c ->
        val drawn = c["drawn"]!!.jsonArray.map { it.jsonObject }.map { d -> FactCards.Drawn(d.s("id"), d.s("kind"), d["card"]?.let { Json.decodeFromJsonElement<FactCard>(it) }) }
        assertEquals(c.s("name"), c["placed"]!!.jsonArray.map { it.jsonObject }.map { it.s("id") to it["open"]!!.jsonPrimitive.boolean }, FactCards.arrange(drawn, c.s("said")).map { it.id to it.open })
    }

    @Test fun cardsHaveTheirWords() = cases("words").forEach { c ->
        val card = c.card(); val n = c.s("name"); val now = c.now()
        assertEquals(n, c.s("head"), FactCards.head(card, now)); assertEquals(n, c.s("asOf"), FactCards.asOf(card, now, zone))
        c.maybe("sentence")?.let { assertEquals(n, it, FactCards.sentence(card, now, zone)) }
        c.maybe("due")?.let { assertEquals(n, it, FactCards.dueWords(card.due, now, zone)) }
        c.list("days")?.let { assertEquals(n, it, card.rows.map { r -> FactCards.dayHead(r, card, now.toLocalDate()) }) }
        c.list("times")?.let { assertEquals(n, it, card.rows.map(FactCards::times)) }
        c.list("lines")?.let { assertEquals(n, it, FactCards.lines(card, now, zone)) }
        c.maybe("aloud")?.let { assertEquals(n, it, FactCards.aloud(listOf(card))) }
        c.maybe("search")?.let { assertEquals(n, it, FactCards.words(card, false)) }
    }

    @Test fun whatWasTakenOutSinceSaysSo() = cases("gone").forEach { c ->
        val gone = c["gone"]!!.jsonArray.map { it.jsonObject }.map { FactCards.Gone(it.maybe("ref").orEmpty(), it.s("title"), it.s("start")) }; val rows = FactCards.marked(c.card(), gone).rows
        assertEquals(c.s("name"), c["marked"]!!.jsonArray.map { it.jsonPrimitive.int }, rows.indices.filter { rows[it].sub == FactCards.OUT }); assertEquals(c.s("name"), rows.filter { it.sub == FactCards.OUT }, rows.filter { it.free })
    }

    @Test fun aLongListSaysHowManyMoreThereAre() { assertEquals("Show 8 more", FactCards.moreWords(8)) }

    @Test fun aMailSaysWhoAndWhen() = cases("bylines").forEach { c -> assertEquals(c.s("name"), c.list("bylines"), c.card().rows.map { FactCards.byline(it, LocalDate.parse(c.s("today"))) }) }

    @Test fun mailsThatTheAnswerNamesComeFirst() = cases("ordered").forEach { c -> assertEquals(c.s("name"), c.list("rows"), FactCards.ordered(c.card(), c.s("said")).map { it.ref }) }

    @Test fun mailsThatWereFoundComeAsACard() {
        fun h(uid: Long, name: String, from: String, subject: String, at: Long) = app.caboose.mail.Header(uid = uid, from = from, fromName = name, subject = subject, dateMs = at)
        val c = app.caboose.mail.MailFound.card(listOf("1-i57" to h(57, "Harbour Ferries", "tickets@harbour.example", "What to bring on board", 1798009080000), "2-a9" to h(9, "", "jo@post.example", " ", 0)), zone)!!
        assertEquals(listOf(FactRow("What to bring on board", "Harbour Ferries", "2026-12-23", kind = "mail", ref = "1-i57"), FactRow("No subject", "jo@post.example", kind = "mail", ref = "2-a9")), c.rows)
        assertEquals(null, app.caboose.mail.MailFound.card(emptyList()))
    }

    @Test fun theLockClosesARow() = cases("lock").forEach { c ->
        val card = c.card(); val n = c.s("name")
        assertEquals(n, c.list("locked"), FactCards.seen(card, true).rows.map { it.text }); assertEquals(n, c.list("open"), FactCards.seen(card, false).rows.map { it.text })
        assertEquals(n, c.s("lockedSearch"), FactCards.words(card, true)); assertEquals(n, c.s("openSearch"), FactCards.words(card, false))
    }

    @Test fun theModelHearsWhatChangedOnACard() = cases("tail").forEach { c ->
        assertEquals(c.s("name"), c.s("text"), FactCards.tail(c["cards"]!!.jsonArray.map { Json.decodeFromJsonElement<FactCard>(it) }, c["since"]!!.jsonPrimitive.long, zone))
    }

    @Test fun theButtonSaysWhatItDoes() = cases("back").forEach { c -> assertEquals(c.s("name"), c.s("word"), FactCards.back(c.card(), c["now"]!!.jsonPrimitive.long)) }

    @Test fun theNoteIsForTheModelOnly() {
        assertEquals(v.s("note"), FactCards.NOTE)
        assertEquals("Found 1 contact.", StepText.shown("contacts.read", "Found 1 contact." + StepText.forModel(FactCards.NOTE)))
    }

    /** A chat of 0.20.0 has no card, and that version reads a step with one: it ignores what it does not know. */
    @Test fun oldAndNewStepsAreRead() {
        assertEquals(null, Json.decodeFromString<ToolStep>("""{"id":"1","name":"calendar.read","status":"done"}""").card)
        val card = cases("words").first().card()
        assertEquals(card, Json.decodeFromString<ToolStep>(Json.encodeToString(ToolStep.serializer(), ToolStep("1", "calendar.read", card = card))).card)
    }

    @Test fun aPersonAndAPlaceComeAsCards() {
        val nadia = app.caboose.contacts.ContactRecord("Nadia Brandt", phones = listOf(app.caboose.contacts.LabeledValue("mobile", "+41 79 555 01 20"), app.caboose.contacts.LabeledValue("", "+41 79 555 01 20")))
        val nobody = app.caboose.contacts.ContactRecord("Only a name")
        val c = app.caboose.contacts.ContactsRead.card(listOf(nadia, nobody))!!
        assertEquals(listOf("Nadia Brandt" to listOf(FactValue("phone", "+41 79 555 01 20", "mobile"))), c.rows.map { it.text to it.values })
        assertEquals(null, app.caboose.contacts.ContactsRead.card(listOf(nobody)))
        val there = app.caboose.place.Target(app.caboose.place.Spot(47.1, 8.4), "Tarn Lighthouse, North Path 1, Tarn Island")
        assertEquals("Tarn Lighthouse" to "North Path 1, Tarn Island", app.caboose.place.PlaceTools.card("tarn lighthouse", there)!!.let { it.title to it.sub })
        assertEquals("the old light", app.caboose.place.PlaceTools.card("the old light", there)!!.title)
    }
}
