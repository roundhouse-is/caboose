package app.caboose.computer

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

/** Held by `computer/websites.json`, which the iPhone app reads too. */
class ComputerWebsitesTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/computer/websites.json")!!.readText()).jsonObject
    private val now = all["now"]!!.jsonPrimitive.long
    private fun of(k: String) = all[k]!!.jsonArray.also { assertTrue(k, it.isNotEmpty()) }
    private fun cases(k: String) = of(k).map { it.jsonObject }
    private fun JsonObject.word(k: String) = this[k]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.yes(k: String) = this[k]!!.jsonPrimitive.boolean
    private fun JsonElement.words() = jsonArray.map { it.jsonPrimitive.content }
    private fun JsonObject.sites() = this["sites"]?.let { Json.decodeFromJsonElement<List<ComputerSignIn>>(it) }

    @Test fun theDaysTheRowAndTheList() {
        of("days").forEach { c -> val (at, says) = c.jsonArray; assertEquals("$at", says.jsonPrimitive.content, ComputerWebsites.day(at.jsonPrimitive.long, now, ZoneOffset.UTC)) }
        cases("rows").forEach { assertEquals(it.word("shown"), ComputerWebsites.row(it.sites()!!)) }
        cases("lists").forEach { c -> assertEquals(c.word("name"), c["shown"]!!.jsonArray.map { it.words() }, ComputerWebsites.lines(c.sites()!!, now, ZoneOffset.UTC).map { listOf(it.host, it.signedIn, it.asks) }) }
    }

    @Test fun aPageBelongsToTheWebsiteThatWasSignedInTo() {
        val sites = listOf(ComputerSignIn("library.example", signedIn = 1), ComputerSignIn("192.168.1.20:8123", signedIn = 1))
        cases("at").forEach { assertEquals(it.word("address"), it.word("site"), ComputerWebsites.at(it.word("address")!!, sites)?.host) }
    }

    @Test fun thePasswordCardSaysWhyItComes() = cases("secrets").forEach { c ->
        val since = c["since"]?.jsonPrimitive?.long?.let { ComputerWebsites.day(it, now, ZoneOffset.UTC) }
        assertEquals(c.word("name"), c["says"]!!.words(), JobWords.secret(c.yes("code"), "library.example", "Password", "Studio", since).lines())
    }

    @Test fun theCardWithTryAgain() {
        cases("cards").forEach { c ->
            val note = SignInNote.of(c["note"].toString())!!; assertEquals(note, SignInNote.of(note.encode()))
            assertEquals(c.word("name"), ComputerWebsites.Face(c.word("title")!!, c["lines"]!!.words(), c.yes("again"), c.yes("ready")), ComputerWebsites.face(note, c.sites(), c.yes("connected"), now, ZoneOffset.UTC))
        }
        assertNull(SignInNote.of("{}"))
    }

    @Test fun whatTheModelHears() {
        val yesterday = 1_798_538_400L
        cases("tells").forEach { c -> assertEquals(c.word("name"), c.word("says"), ComputerWebsites.told(ComputerWebsites.May.entries.first { it.name.lowercase() == c.word("may") }, yesterday, "Studio", now, ZoneOffset.UTC)) }
    }

    /** No word of it says that a website still knows the person, because the computer does not know that. */
    @Test fun nothingSaysMoreThanIsKnown() {
        fun texts(e: JsonElement): List<String> = when (e) { is JsonObject -> e.values.flatMap(::texts); is JsonNull -> emptyList(); else -> runCatching { e.jsonArray.flatMap(::texts) }.getOrElse { listOf(e.jsonPrimitive.content) } }
        val said = listOf("rows", "lists", "secrets", "cards", "tells").flatMap { texts(all[it]!!) } + listOf(ComputerWebsites.NONE, ComputerWebsites.NONE_HOW, ComputerWebsites.ADD, ComputerWebsites.AGAIN_HOW)
        said.forEach { s -> listOf("you are signed in", "still signed in", "has ended", "signed out", "expired").forEach { assertTrue("$it in: $s", it !in s.lowercase()) } }
    }

    /** The times are seconds, brought into the limits of every other time, and a name is one line. */
    @Test fun whatTheComputerSaysIsReadInItsLimits() {
        val read = ContractReading.read<ComputerSignIns>("""{"sites":[{"host":"library.example\u202e\n","signedIn":999999999999999,"asksAgain":-5}]}""")!!
        assertEquals(ComputerSignIns(listOf(ComputerSignIn("library.example", signedIn = 253_402_300_799, asksAgain = 0))), read)
        assertTrue("signIns" in ComputerCan.USES)
    }

    @Test fun afterThePasswordTheModelHearsThatItIsFilledIn() = assertEquals(all["filled"]!!.jsonPrimitive.content, ComputerWebsites.FILLED)

    @Test fun aNameStaysWholeUnlessItIsLongerThanALine() {
        assertEquals("fernwood-bank.example", ComputerWebsites.whole("fernwood-bank.example").replace("\u2060", ""))
        assertFalse(ComputerWebsites.whole("fernwood-bank.example").contains("\u200B"))
    }

    /** Each letter is one wide here. */
    @Test fun aNameBreaksAfterADotOrGetsSmaller() {
        fun fit(text: String, room: Int) = ComputerWebsites.fitted(text, room.toFloat()) { it.length.toFloat() }
        val ask = "Type the password for library.example"
        assertEquals(ComputerWebsites.Fit(ask, 1f), fit(ask, 15)); assertEquals("before it is measured", ComputerWebsites.Fit(ask, 1f), fit(ask, 0))
        val near = fit(ask, 14); assertEquals("a little too wide", ask, near.text); assertTrue("$near", 15 * near.scale in 13f..14f)
        assertEquals("much too wide", ComputerWebsites.Fit("Type the password for library.\u200Bexample", 1f), fit(ask, 11))
        val small = fit("fernwood-bank.example", 12); assertEquals("fernwood-\u2060bank.\u200Bexample", small.text); assertTrue("$small", 14 * small.scale in 11f..12f)
        assertEquals("a part that is far too long", ComputerWebsites.LEAST, fit("averyveryverylongname.example", 8).scale)
        assertEquals("the end of a sentence is no name", 1f, fit("Extraordinarily.", 8).scale)
    }
}

class TheSignInOfAPageTest {
    private val sites = listOf(ComputerSignIn("pages.example", signedIn = 1), ComputerSignIn("login.pages.example", signedIn = 2))
    @Test fun theClosestSignInCounts() = assertEquals(2L, ComputerWebsites.at("https://login.pages.example/", sites)!!.signedIn)
    @Test fun aNeighbourIsNotSaidToBeTheSame() {
        val site = ComputerWebsites.at("https://stranger.pages.example/", sites)!!; val website = "stranger.pages.example"
        assertTrue("You signed in to pages.example on Monday." in JobWords.secret(false, website, "Password", "Studio", "on Monday", site.host.takeUnless { ComputerWebsites.isAt("https://$it/", website) }))
        for (same in listOf("library.example", "www.library.example")) assertNull(same.takeUnless { ComputerWebsites.isAt("https://$it/", "library.example") })
    }
}
