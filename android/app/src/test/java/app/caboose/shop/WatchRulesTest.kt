package app.caboose.shop

import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Test

/** The rules of a price watch, by the cases that the iPhone app reads too. */
class WatchRulesTest {
    private val v = Json.parseToJsonElement(javaClass.getResource("/price-watch.json")!!.readText()).jsonObject
    private fun cases(k: String) = v.getValue(k).jsonArray.map { it.jsonObject }.also { check(it.isNotEmpty()) }
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.n(k: String, none: Long = 0) = this[k]?.jsonPrimitive?.long ?: none
    private fun JsonObject.b(k: String) = this[k]?.jsonPrimitive?.boolean ?: false
    private fun plain(s: String) = s.replace(' ', ' ')

    @Test fun aDropIsMeasuredAgainstTheRightPrice() = cases("drops").forEach { c ->
        val pages = c.getValue("pages").jsonArray.map { it.jsonObject }.map { p ->
            WatchRules.Page(p.s("id"), p.getValue("rows").jsonArray.map { it.jsonObject }.map { WatchRules.Check(it.s("day"), it.n("cents"), it.b("sold"), it.n("item", it.n("cents")), !it.b("open"), it.s("currency").ifEmpty { "EUR" }) },
                p["told"]?.jsonArray.orEmpty().map { it.jsonPrimitive.long }, p.b("void"))
        }
        val want = c.getValue("expect").jsonArray.map { it.jsonObject }.map { WatchRules.Drop(it.s("id"), it.n("cents"), it.n("low"), it.s("why") == "price", !it.b("open")) }
        assertEquals(c.s("name"), want, WatchRules.drops(c.s("kind"), pages, c.n("target"), c.s("today"), c.s("targetCurrency").ifEmpty { "EUR" }))
    }

    @Test fun onlyOneCurrencyIsCompared() = cases("units").forEach { c ->
        assertEquals(c.s("name"), c.s("expect"), WatchRules.unit(c.s("target"), c.getValue("pages").jsonArray.map { it.jsonPrimitive.content }))
    }

    @Test fun theNoticeNamesTheBiggestDrop() = cases("notices").forEach { c ->
        val got = WatchRules.notice(c.getValue("drops").jsonArray.map { it.jsonObject }.map { WatchRules.Told(it.s("name"), it.s("shop"), it.n("cents"), it.n("low"), it.s("currency").ifEmpty { "EUR" }, target = it.n("target", -1), piece = it.s("piece"), sent = !it.b("open"), page = it.s("page")) })
        assertEquals(c.s("name"), c.s("title") to c.s("body"), plain(got.first) to plain(got.second))
    }

    @Test fun aPageIsNamedWhenItIsNotWhatWasAsked() = cases("titles").forEach { c -> assertEquals(c.s("name"), c.s("expect"), WatchRules.title(c.s("asked"), c.s("title"), c.s("host"))) }

    @Test fun shopsThatAllowACheckComeFirst() = cases("choose").forEach { c ->
        val got = WatchRules.choose(c.getValue("finds").jsonArray.map { it.jsonObject }.map { WatchRules.Find(it.s("url"), it.n("cents"), it.b("closed")) }, c.n("have").toInt())
        assertEquals(c.s("name"), c.getValue("expect").jsonArray.map { "https://${it.jsonPrimitive.content}.example/p" }, got)
    }

    @Test fun oneWatchLooksForMoreOnADay() = cases("turn").forEach { c ->
        assertEquals(c.s("name"), c.s("expect"), WatchRules.turn(c.getValue("watches").jsonArray.map { it.jsonObject }.map { WatchRules.Waits(it.s("id"), it.s("next"), it.b("bare"), it.b("gap")) }, c.s("today")))
    }

    @Test fun theNextLookIsInAWeekOrTomorrow() = cases("next").forEach { c ->
        assertEquals(c.s("name"), c.s("next") to c.n("left").toInt(), WatchRules.next(c.s("outcome"), c.n("empty").toInt(), c.s("today")))
    }

    @Test fun thePageSaysWhyNothingIsWatched() = cases("states").forEach { c ->
        val got = WatchRules.shows(c.n("on").toInt(), c.n("doubts").toInt(), c.b("live"), c.s("fault"), c["searchOn"]?.jsonPrimitive?.boolean ?: true, c.b("link"))
        assertEquals(c.s("name"), c.s("expect"), got.name.lowercase())
    }

    @Test fun theRowSaysTheCheapest() {
        cases("rows").forEach { c ->
            val price = if (c.n("cents") < 0) "" else ShopText.money(c.n("cents"))
            assertEquals(c.s("name"), c.s("expect"), plain(WatchRules.row(c.s("kind"), c.n("count").toInt(), price, c.s("shop"))))
            assertEquals(c.s("name"), c.s("chat"), plain(WatchRules.chat(c.s("kind"), c.n("count").toInt(), price, c.s("shop"))))
        }
        cases("heads").forEach { c -> assertEquals("$c", c.s("head") to c.s("rest"), WatchRules.head(c.s("kind"), c.n("count").toInt()) to WatchRules.rest(c.s("kind"))) }
        cases("looking").forEach { c -> assertEquals("$c", c.s("expect"), WatchRules.looking(c.n("read").toInt(), c.n("pages").toInt())) }
    }

    @Test fun aPageLeavesOnTheSecondDayItIsGone() = cases("gone").forEach { c -> assertEquals(c.s("name"), c.b("expect"), WatchRules.leaves(c.s("since"), c.s("today"))) }

    @Test fun withoutAnAnswerEachFindStandsForItself() = cases("kinds").forEach { c -> assertEquals("$c", c.s("expect"), WatchRules.kind(c["chance"]?.jsonPrimitive?.doubleOrNull)) }
}
