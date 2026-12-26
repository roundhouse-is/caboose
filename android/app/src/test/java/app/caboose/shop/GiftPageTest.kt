package app.caboose.shop

import app.caboose.agent.FoundLinks
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** The rules of a gift idea's row and page, against the vectors that the iPhone app reads too. */
class GiftPageTest {
    private val v = Json.parseToJsonElement(javaClass.getResource("/gift-idea.json")!!.readText()).jsonObject
    private val today = v.getValue("today").jsonPrimitive.content
    private fun cases(key: String) = v.getValue(key).jsonArray.map { it.jsonObject }.also { assertTrue(it.isNotEmpty()) }
    private fun JsonObject.s(key: String) = this[key]?.jsonPrimitive?.content.orEmpty()
    private fun ms(text: String) = if (text.isEmpty()) 0L else LocalDateTime.parse(text).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun product(o: JsonObject, at: Long) = GiftProduct(o.s("name"), o.s("host"), o.s("url").ifEmpty { "https://${o.s("host")}/${o.s("name")}" }, o["cents"]!!.jsonPrimitive.long, o["delivery"]!!.jsonPrimitive.long, at = at)
    private fun look(o: JsonObject?): GiftLook {
        if (o == null) return GiftLook()
        val at = ms(o.s("at"))
        return GiftLook(at = at, tried = ms(o.s("tried")).takeIf { it > 0 } ?: at.takeIf { it > 0 } ?: 1, fault = o.s("fault"), byHand = o["byHand"]?.jsonPrimitive?.boolean ?: false, read = o["read"]?.jsonPrimitive?.int ?: 0, keptFault = o.s("keptFault"),
            found = o["found"]?.jsonArray.orEmpty().map { p -> product(p.jsonObject, at).copy(doubt = p.jsonObject["doubt"]?.jsonPrimitive?.boolean ?: false) }, kept = o["kept"]?.jsonObject?.let { product(it, at) })
    }
    private fun gift(o: JsonObject) = ShopGift(folderId = 1, occasion = o.s("occasion").ifEmpty { ShopGift.OTHER }, title = o.s("title"), day = o.s("day"), eventKey = "", person = o.s("person"), idea = o.s("idea").ifEmpty { "glass teapot" },
        price = o.s("price"), link = o.s("link"), state = o.s("state").ifEmpty { ShopGift.IDEA }, createdAt = 1, look = o["look"]?.jsonObject?.let { look(it).encode() }.orEmpty())

    @Test fun onlyTheWordsOfTheIdeaAreLeft() = cases("words").forEach { c ->
        assertEquals(c.s("name"), c.s("expect"), GiftPage.words(c.s("idea"), c.getValue("names").jsonArray.map { it.jsonPrimitive.content }))
    }

    @Test fun noNameOfTheGiftIsInTheWords() = cases("asked").forEach { c -> assertEquals(c.s("name"), c.s("expect"), GiftPage.words(c.s("idea"), GiftPage.names(gift(c)))) }

    @Test fun aStrangersWordsAreOneShortLine() = cases("clean").forEach { c -> assertEquals(c.s("name"), c.s("expect"), GiftPage.clean(c.s("text"), c.getValue("max").jsonPrimitive.int)) }

    @Test fun theRowSaysTheOneThingKnown() = cases("rows").forEach { c ->
        val row = GiftPage.row(gift(c), c["watched"]?.jsonObject?.let { GiftPage.Watched(it.s("kind"), it.getValue("count").jsonPrimitive.int) }, today)
        assertEquals(c.s("name"), c.s("expect") to c.s("lamp"), row.line.replace(' ', ' ') to row.lamp.name.lowercase())
    }

    @Test fun thePageShowsWhatIsThere() = cases("views").forEach { c ->
        val want = c.getValue("expect").jsonObject
        val got = GiftPage.view(gift(c), c["searchOn"]?.jsonPrimitive?.boolean ?: true)
        fun names(key: String) = want[key]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }
        assertEquals(c.s("name"), listOf(want.s("kind"), want.s("first"), want.s("card"), names("others"), names("doubts")),
            listOf(got.kind.name.lowercase(), got.firstIs.name.lowercase(), got.first?.name.orEmpty(), got.others.map { it.name }, got.doubts.map { it.name }))
    }

    @Test fun theLineSaysFromWhenThePricesAre() = cases("lookedUp").forEach { c -> assertEquals(c.s("name"), c.s("expect"), GiftPage.lookedUp(look(c.getValue("look").jsonObject), today)) }

    @Test fun aPriceOfAnotherDaySaysSo() = cases("ownDay").forEach { c -> assertEquals(c.s("name"), c.s("expect"), GiftPage.ownDay(GiftProduct(cents = 100, at = ms(c.s("at"))), ms(c.s("said")), today)) }

    @Test fun theHeadSaysForWhomAndWhen() = cases("heads").forEach { c -> assertEquals(c.s("name"), c.s("expect"), GiftPage.forWhom(gift(c))) }

    @Test fun aPageOfSearchResultsIsTold() = cases("searchPages").forEach { c -> assertEquals(c.s("link"), c.getValue("expect").jsonPrimitive.boolean, ShopLinks.isSearch(c.s("link"), c.flag("priced"))) }

    @Test fun aLinkOfTheAssistantIsAPageThatWasFound() = cases("given").forEach { c ->
        assertEquals(c.s("name"), c.getValue("expect").jsonPrimitive.boolean, ShopLinks.given(c.s("link"), FoundLinks.Known(listOf(FoundLinks.Found(c.s("found"), FoundLinks.From.valueOf(c.s("from").uppercase()), c.flag("priced"))))) != null)
    }

    private fun JsonObject.flag(k: String) = this[k]?.jsonPrimitive?.boolean ?: false

    @Test fun anIdeaFromBeforeIsThePersonsUnlessACardNamesIt() = cases("typedBefore").forEach { c ->
        val cards = c.getValue("cards").jsonArray.map { it.jsonObject }.map { ShopIdeasNote.Idea(it.s("idea"), "", it.s("link"), kept = true, giftId = it.s("giftId")) }
        assertEquals(c.s("name"), c.getValue("expect").jsonPrimitive.boolean, GiftPage.typedBefore(c.s("id"), c.s("idea"), c.s("link"), cards))
    }

    @Test fun theCardSaysWhatAPriceRestsOn() = cases("priceLines").forEach { c ->
        val idea = ShopIdeasNote.Idea("Teapot", c.s("price"), c.s("link"), from = c.s("from"))
        assertEquals(c.s("name"), c.s("expect") to c.getValue("opens").jsonPrimitive.boolean, idea.priceLine to idea.opens.isNotEmpty())
    }

    @Test fun onlyWebLinksOpen() {
        assertTrue(GiftPage.web("https://teehaus-nord.example/a")); assertTrue(GiftPage.web("http://teehaus-nord.example/a"))
        for (bad in listOf("", "javascript:alert(1)", "intent://x#Intent;end", "file:///data/x", "caboose://shop", "teehaus-nord.example")) assertFalse(bad, GiftPage.web(bad))
    }

    /** What stands in a restored file is a stranger's text as well. */
    @Test fun aLookThatCannotBeReadIsNoLook() {
        assertEquals(GiftLook(), GiftLook.of("")); assertEquals(GiftLook(), GiftLook.of("{broken"))
        val bad = GiftLook(tried = 5, kept = GiftProduct("Lumi‮", "millstreet.example", "javascript:alert(1)", 100), bought = GiftProduct("Al⁦ma", "teehaus-nord.example", "https://teehaus-nord.example/a", 100))
        val read = GiftLook.of(bad.encode())
        assertEquals(null, read.kept); assertEquals("Alma", read.bought?.name); assertEquals(5L, read.tried)
        assertEquals("a field of a later version is left out", 7L, GiftLook.of("""{"tried":7,"later":1}""").tried)
    }
}
