package app.caboose.computer

import app.caboose.mail.PlainBox
import kotlinx.coroutines.runBlocking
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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.time.ZoneOffset

/** Held by `computer/websites.json`, which the iPhone app reads too. */
class ComputerWebsitesTest {
    @get:Rule val tmp = TemporaryFolder()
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

    /** Each tap asks once with an id of its own, and nobody asks again when no answer comes: a window comes to the front there. */
    @Test fun theCardWithTheLinksToBrowsers() = runBlocking {
        cases("browsers").forEachIndexed { i, c ->
            val name = c.word("name")!!; val note = SignInNote("c-1", "Studio", "library.example", now + i, ComputerSystem.entries.first { it.string == c.word("system") })
            assertEquals(name, note, SignInNote.of(note.encode()))
            val ids = mutableListOf<String>()
            val line = object : ComputerLine {
                override suspend fun hello() = ComputerHello(ComputerVersions(1, 3), "0.4.0", "c-1", "Studio", "en", ComputerStanding.In, listOf("showBrowsers"))
                override suspend fun state(contract: Int): ComputerState? = null
                override suspend fun call(contract: Int, call: ComputerCall, id: String): ComputerCallResult? {
                    if (call != ComputerCall.ShowBrowsers) return ComputerCallResult.Done
                    ids += id; return c["answer"]!!.let { if (it is JsonNull) throw IOException("The line broke.") else ContractReading.read<ComputerCallResult>(it.toString()) }
                }
            }
            val store = ComputerStore(File(tmp.newFolder(), "computer"), PlainBox()); store.connected("c-1", store.meets("c-1", "key-1", typed = false), line.hello(), now)
            val desk = ComputerDesk(store, "c-1", { _, _ -> line }) { now }
            fun face() = ComputerWebsites.browserFace(note, BrowserLinks.said.value[note], c.yes("connected"))
            assertEquals(name, 0, ids.size)
            if ("answer" in c) { assertEquals(name, "Show it on Studio", face().show); BrowserLinks.tap(note, desk, now); assertEquals(name, 1, ids.size) }
            assertEquals(name, ComputerWebsites.Face(c.word("title")!!, c["lines"]!!.words(), c.yes("again"), c["ready"]?.jsonPrimitive?.boolean == true, c.word("show")!!), face())
            if ("answer" in c) { BrowserLinks.tap(note, desk, now); assertEquals("$name, once more", 2, ids.toSet().size) }
        }
        val old = SignInNote.of("""{"computer":"c-1","name":"Studio","website":"bank.example","signedIn":5}"""); assertEquals("a card of before", SignInNote("c-1", "Studio", "bank.example", 5), old); assertNull(old!!.noBrowser)
        cases("noBrowser").forEach { assertEquals(it.word("says"), ComputerWebsites.noBrowser(it.yes("card"), "Studio", it["tried"]?.jsonPrimitive?.boolean == true, it["signedIn"]?.jsonPrimitive?.boolean == true)) }
    }

    /** Where the phone reads the page in place of a browser, the first line says so, and the model is told what reading cannot do. */
    @Test fun aPageThatThePhoneReadSaysSoFirst() = cases("readHere").forEach { c ->
        assertEquals(c.word("name"), c.word("head"), ComputerWebsites.readHere("Studio", c.word("by")!!))
        assertEquals(c.word("name"), c.word("model"), ComputerWebsites.readOnly(c.yes("card"), "Studio", ComputerSystem.entries.first { it.string == c.word("system") }))
    }

    /** The mark that a password waits in a field holds only for the page that was typed into, while it has that field. */
    @Test fun thePasswordWaitsOnlyWhereItWasTyped() = cases("filledStill").forEach { c ->
        assertEquals(c.word("name"), c.yes("still"), ComputerWebsites.stillFilled(c.yes("typed"), c.word("before"), c.word("now")!!, c.yes("password")))
    }

    @Test fun whatTheModelHears() {
        val yesterday = 1_798_538_400L
        cases("tells").forEach { c -> assertEquals(c.word("name"), c.word("says"), ComputerWebsites.told(ComputerWebsites.May.entries.first { it.name.lowercase() == c.word("may") }, yesterday, "Studio", now, ZoneOffset.UTC)) }
    }

    /** No word of it says that a website still knows the person, because the computer does not know that. */
    @Test fun nothingSaysMoreThanIsKnown() {
        fun texts(e: JsonElement): List<String> = when (e) { is JsonObject -> e.values.flatMap(::texts); is JsonNull -> emptyList(); else -> runCatching { e.jsonArray.flatMap(::texts) }.getOrElse { listOf(e.jsonPrimitive.content) } }
        val said = listOf("rows", "lists", "secrets", "cards", "tells", "browsers", "noBrowser", "readHere").flatMap { texts(all[it]!!) } + listOf(ComputerWebsites.NONE, ComputerWebsites.NONE_HOW, ComputerWebsites.ADD, ComputerWebsites.AGAIN_HOW, ComputerWebsites.opensWith(null))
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
