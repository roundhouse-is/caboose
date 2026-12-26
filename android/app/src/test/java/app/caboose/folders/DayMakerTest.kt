package app.caboose.folders

import app.caboose.place.PlaceText
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.random.Random
import app.caboose.place.Spot as Point

/** The plan of a day, in day-maker.json, which the iPhone app reads too. */
class DayMakerTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/day-maker.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.all(k: String) = getValue(k).jsonArray.map { it.jsonObject }
    private fun rows(c: JsonObject, k: String) = c.all(k).map { VectorEntries.of(it).copy(fix = it.s("fix")) }
    private val json = Json { ignoreUnknownKeys = true }
    private val oslo = ZoneId.of("Europe/Oslo")
    private fun wrong(l: List<String>) = assertTrue(l.joinToString("\n", "\n"), l.isEmpty())

    @Test fun hoursSayWhetherADayIsOpen() = wrong(doc.all("hours").mapNotNull { c ->
        val o = OpenHours.of(c.s("text"), LocalDate.parse(c.s("on")), c.s("holiday") == "2")
        val got = if (!o.known) "?" + o.about?.let { ", between ${TripStops.clock(it.first)} and" + if (it.last <= 1440) " ${TripStops.clock(it.last)}" else "" }.orEmpty() + (if (o.shuts) ", shut" else "") else if (o.closed) "closed" else o.words + (o.last?.let { ", last ${TripStops.clock(it)}" }.orEmpty())
        if (got == c.s("got")) null else "${c.s("text")} on ${c.s("on")}: want ${c.s("got")}, got $got"
    })

    @Test fun aHolidayIsOneOfTheCountry() = wrong(doc.getValue("holidays").jsonArray.map { it.jsonArray }.mapNotNull { (country, day, want) ->
        val got = Holidays.near(country.jsonPrimitive.content, LocalDate.parse(day.jsonPrimitive.content)); if (got == want.jsonPrimitive.int) null else "$country on $day: want $want, got $got"
    })

    @Test fun thePersonsOwnWordsComeFirst() {
        val l = doc.all("about_me").map { o -> app.caboose.data.Memory(text = o.s("text"), source = o.s("source"), key = o.s("key"), pinned = o.s("pinned") == "true", topic = o.s("topic"), createdAt = o.s("at").toLong()) }
        assertEquals(doc.getValue("about_lines").jsonArray.map { it.jsonPrimitive.content }, DayDesk.goesBy(l).map(DayDesk::words))
    }

    /** What is not read stands on the card in the words of the page, on three lines at most. */
    @Test fun theWordsOfAPageStayShort() = wrong(doc.getValue("quotes").jsonArray.map { q -> q.jsonArray.map { it.jsonPrimitive.content } }.mapNotNull { (words, site, want) ->
        val got = DayCard.hours(words, site, LocalDate.parse("2027-04-13")); if (got == want) null else "want $want\n  got  $got"
    })

    private val spots = doc.getValue("spots").jsonObject.mapValues { (_, v) -> v.jsonArray.map { it.jsonPrimitive.double }.let { Point(it[0], it[1]) } }
    private fun wishOf(c: JsonObject) = json.decodeFromJsonElement(DayWish.serializer(), c.getValue("wish"))
    private fun plan(c: JsonObject): TripStops.DayPlan {
        val day = LocalDate.parse(c.s("day")); val booked = rows(c, "bookings"); val state = FolderState(emptyList(), booked + rows(c, "stops"), oslo); val trip = state.dayTrip
        return TripStops.day(day, trip?.days?.firstOrNull { it.day == day }?.rows.orEmpty(), TripStops.of(rows(c, "stops")), trip, Leave.Known(spots, last = Leave.By.entries.firstOrNull { it.name == c.s("last") }), c.s("town"))
    }
    private fun now(c: JsonObject) = LocalDateTime.parse(c.s("now")).let { if ("${it.toLocalDate()}" == c.s("day")) it.hour * 60 + it.minute else null }
    private fun wet(c: JsonObject) = c.getValue("wet").jsonArray.map { it.jsonPrimitive.int }.toSet()
    private fun frame(c: JsonObject) = DayMaker.frame(plan(c), wishOf(c), now(c), wet(c))
    private val folder = Folder(id = 7, name = "Olsund trip", createdAt = 1)

    @Test fun eachDayGetsItsPlan() = wrong(doc.all("days").flatMap { c ->
        val f = frame(c); val pool = c.all("pool").map { json.decodeFromJsonElement(DayPlace.serializer(), it) }
        val made = DayMaker.make(f, pool, c.s("most").toInt().takeIf { it > 0 } ?: DayMaker.MOST, c.getValue("was").jsonArray.map { it.jsonPrimitive.int }, c["core"]?.jsonPrimitive?.int ?: pool.size); val card = DayCard.of(folder, f, wishOf(c), pool, made)
        assertEquals("a clash in ${c.s("name")}", emptyList<String>(), DayMaker.faults(f, DayMaker.stands(made, pool), true).map { it.words })
        val got = buildJsonObject {
            putJsonArray("lines") { card.lines.forEach { l -> if (l.way.isNotEmpty()) add("  ${l.way}"); add("${l.time} ${l.name}".trim() + if (l.booked) " (booked)" else ""); if (!l.booked) l.said.forEach { add("    $it") } } }
            putJsonArray("left") { card.left.forEach { add("${it.name}: ${it.why}") } }
            put("sum", card.sum); put("why", card.why); putJsonArray("notes") { (card.notes + DayCard.unmet(card)).forEach { add(it) } }
        }
        System.getenv("DAY_MAKER_GOT")?.let { java.io.File(it).appendText("${JsonPrimitive(c.s("name"))}: $got,\n") }
        got.keys.mapNotNull { k -> if (got[k] == c[k]) null else "${c.s("name")} $k\n  want ${c[k]}\n  got  ${got[k]}" }
    })

    /** Any day with any bookings and places: the check, which goes another way than the maker, finds nothing. */
    @Test fun noPlanHasAClash() {
        val r = Random(232); var stops = 0
        val hours = listOf("", "daily 10-17", "Tue-Sun 11:00-16:00, last entry 15:30", "Tue 9-12, 14-18", "by appointment", "Tue 17:00-23:00")
        repeat(400) { n ->
            fun p() = Point(62.0 + r.nextInt(300) / 1000.0, 7.0 + r.nextInt(300) / 1000.0)
            var t = r.nextInt(540, 900); val car = r.nextBoolean()
            val fixed = List(r.nextInt(4)) { i -> val at = t; val until = at + r.nextInt(20, 120); t = until + r.nextInt(0, 300); val s = p().takeIf { r.nextInt(8) > 0 }; DayMaker.Fixed("Booking $i", at, minOf(until, 1440), s, s, r.nextInt(4) > 0, 30, car, car) }.filter { it.at < 1300 }
            val f = DayMaker.Frame(LocalDate.parse("2027-04-13"), 570, 1110, p(), fixed.filter { it.at >= 570 }, 1200, null, car)
            val pool = List(r.nextInt(1, 7)) { i -> val s = p(); DayPlace("Place $i", "", s.lat, s.lon, r.nextInt(4, 30) * 5, r.nextInt(5) == 0, r.nextBoolean(), hours.random(r)) }
            val made = DayMaker.make(f, pool); stops += made.stops.size
            assertEquals("run $n", emptyList<String>(), DayMaker.faults(f, DayMaker.stands(made, pool), true).map { it.words })
        }
        assertTrue("$stops stops", stops > 400)
    }

    /** A plan that is on the day: what no longer fits, rain, what is next, long drives, and what stands over the button. */
    @Test fun aPlanInUseIsLookedAfter() = wrong(doc.all("held").flatMap { c ->
        val d = plan(c); val now = now(c); val r = DayMaker.rain(d, wet(c), now)
        val got = buildJsonObject {
            putJsonArray("broken") { DayMaker.broken(d).forEach { (s, w) -> add("${s.name}: $w") } }
            put("rain", r?.let { "${it.stop.name} ${it.hour}: " + it.times.entries.sortedBy { e -> e.value }.joinToString(", ") { (id, t) -> "${d.items.first { x -> x.stop?.entry?.id == id }.name} $t" } }.orEmpty())
            put("next", now?.let { DayMaker.next(d, it, DayMaker.minutes(c.s("booked"))) }?.name.orEmpty())
            putJsonArray("drives") { DayMaker.drives(d).forEach { (to, n) -> add("$to $n") } }
            put("electric", DayMaker.electric(d, FolderState(emptyList(), rows(c, "bookings"), oslo).dayTrip?.stops.orEmpty())); put("gap", DayMaker.gap(DayMaker.frame(d, DayWish(), now), d.items.any { it.row != null })); put("begun", DayMaker.begun(d))
        }
        System.getenv("DAY_MAKER_GOT")?.let { java.io.File(it).appendText("${c["name"]}: $got,\n") }
        got.keys.mapNotNull { k -> if (got[k] == c[k]) null else "${c.s("name")} $k\n  want ${c[k]}\n  got  ${got[k]}" }
    })

    private val kornmark = Point(62.737, 7.16)
    private fun day(food: List<String> = listOf("Celiac disease"), about: List<String> = emptyList(), booked: List<PlaceAlike.Booking> = emptyList()) = DayFinder.Day(LocalDate.parse("2027-04-13"), "Kornmark", kornmark, 25_000.0, about, about + food, LocalDate.parse("2027-04-10"), booked)
    private fun JsonObject.words(k: String) = getValue(k).jsonArray.map { it.jsonPrimitive.content }

    @Test fun whatTheModelReadsIsCheckedAgainstTheWords() = wrong(doc.all("asks").mapNotNull { c ->
        val got = DayFinder.ask(c["raw"]!!.jsonPrimitive.contentOrNull, c.s("words"), day(about = c.words("about")), c.words("plan")); val want = json.decodeFromJsonElement(DayFinder.Ask.serializer(), c.getValue("got"))
        if (got == want) null else "${c.s("name")}: want $want, got $got"
    })

    /** The web of the cases. A search or a question that they do not have is a fault of the test. */
    private inner class Web : DayFinder.Web {
        val w = doc.getValue("web").jsonObject; val asked = ArrayList<String>()
        override suspend fun search(q: String) = w.getValue("searches").jsonObject.getValue(q).jsonArray.map { h -> h.jsonArray.map { it.jsonPrimitive.content }.let { RentalBranch.Hit(it[0], it[1]) } }.also { asked += q }
        override suspend fun page(url: String) = w.getValue("pages").jsonObject[url]?.jsonPrimitive?.content
        override suspend fun ask(system: String, user: String): String? { asked += "$system\n$user"; return w.getValue("answers").jsonArray.map { a -> a.jsonArray.map { it.jsonPrimitive.content } }.firstOrNull { it[0] in system && it[1] in user }?.get(2) }
        override suspend fun sure(question: String, state: JsonObject) = w.getValue("sures").jsonArray.map { it.jsonArray }.firstOrNull { it[0].jsonPrimitive.content in question && it[1].jsonPrimitive.content in "$state" }?.get(2)?.jsonPrimitive?.double
        override suspend fun country(town: String) = w.s("country")
        override suspend fun listings(q: String) = w.getValue("listings").jsonObject[q]?.jsonArray.orEmpty().map { l -> l.jsonArray.map { it.jsonPrimitive }.let { RentalBranch.Listing(it[0].content, it[1].content, it[2].double, it[3].double) } }
        override suspend fun coords(address: String) = w.getValue("coords").jsonObject[address]?.jsonArray?.let { it[0].jsonPrimitive.double to it[1].jsonPrimitive.double }
    }

    @Test fun aPlaceCountsOnlyWhenAPageNamesItAndTheMapKnowsIt() = wrong(doc.all("finds").flatMap { c ->
        val web = Web(); val had = c.words("had").map { DayPlace(it, "", 62.738, 7.158) }
        val legs = c.all("booked").map { json.decodeFromJsonElement(Leg.serializer(), it) }; val day = day(booked = legs.map { PlaceAlike.Booking(it, it.name) })
        val got = kotlinx.coroutines.runBlocking { DayFinder.find(json.decodeFromJsonElement(DayFinder.Ask.serializer(), c.getValue("ask")), day, web, had) }
        val pool = got.pool.map { p -> listOf(p.name, p.address, listOf("${p.stay}", if (p.meal) "eat" else "", if (p.outside) "outside" else "", if (p.must) "must" else "").filter { it.isNotEmpty() }.joinToString(" "), p.hours, p.site).joinToString(" | ") }
        assertTrue("an illness goes to the model that reads a page about places, and into no search", web.asked.filter { "Celiac" in it }.all { "names places in" in it })
        listOf(pool to c.words("pool"), got.lost to c.words("lost"), got.none to c.words("none")).mapNotNull { (a, b) -> if (a == b) null else "${c.s("name")}\n  want $b\n  got  $a" }
    })

    /** "museum" as a name beside a search for museums is a kind of place. Its own name stays, and when nobody can say it stays too. */
    @Test fun aKindOfPlaceIsNoNameThatIsMissed() = kotlinx.coroutines.runBlocking {
        fun web(p: Double?) = object : DayFinder.Web {
            override suspend fun search(q: String) = emptyList<RentalBranch.Hit>(); override suspend fun page(url: String): String? = null; override suspend fun ask(system: String, user: String): String? = null
            override suspend fun country(town: String): String? = null; override suspend fun listings(q: String) = emptyList<RentalBranch.Listing>(); override suspend fun coords(address: String): Pair<Double, Double>? = null
            override suspend fun sure(question: String, state: JsonObject) = if ("Net Loft" in "$state") 0.9 else p
        }
        val d = DayFinder.Day(LocalDate.parse("2027-04-13"), "Kornmark", null, 25_000.0, today = LocalDate.parse("2027-04-10")); val ask = DayFinder.Ask(listOf("museums Kornmark"), listOf("museum", "Net Loft"))
        assertEquals(listOf("Net Loft"), DayFinder.named(ask, d, web(0.1)).places); assertEquals(ask, DayFinder.named(ask, d, web(0.9))); assertEquals(ask, DayFinder.named(ask, d, web(null)))
        assertEquals(listOf("lunch Kornmark", "museum Kornmark"), DayFinder.named(ask.copy(search = listOf("lunch Kornmark")), d, web(0.1)).search)
    }

    /** The phone's look-up calls a place by its house number, and answers with the town where it knows none. */
    @Test fun aHouseToAQuestionForAPlaceIsThatPlace() {
        fun ask(q: String, vararg n: String) = DayDesk.named(q, n.map { RentalBranch.Listing(it, "$it, Kornmark", 62.7, 7.1) }).map { it.name }
        assertEquals(listOf("Marienkirche", "4"), ask("Marienkirche, Kornmark", "1", "4")); assertEquals(listOf("Lower Mill"), ask("Lower Mill, Kornmark", "2-6")); assertEquals(listOf("Net Loft"), ask("Net Loft, Kornmark", "5a"))
        assertEquals(listOf("Kornmark"), ask("Zwonkelhaus, Kornmark", "Kornmark")); assertEquals(listOf("Mill Lane"), ask("Mill, Kornmark", "Mill Lane")); assertEquals(listOf("8"), ask("8 Mill Lane, Kornmark", "8"))
    }

    /** One place under two names is found, and two places in one house stay two. What the rules cannot tell they leave to the decision model. */
    @Test fun aBookingIsFoundUnderAnotherName() = wrong(doc.getValue("same").jsonArray.map { it.jsonArray }.mapNotNull { c ->
        fun s(i: Int) = c[i].jsonPrimitive.content
        fun p(i: Int) = (c[i] as? JsonArray)?.let { Point(it[0].jsonPrimitive.double, it[1].jsonPrimitive.double) }
        val b = PlaceAlike.Booking(Leg(type = s(6), name = s(3), from = Spot(address = s(4))), s(3), p(5)); val got = "${b.says(s(0), s(1), p(2))}"; if (got == s(7)) null else "$c: got $got"
    })

    /** Code says what a change did and what it did not do. */
    @Test fun theChatSaysWhatHappened() = wrong(doc.all("told").mapNotNull { c ->
        val day = doc.all("days").first { it.s("name") == c.s("day") }; val f = frame(day); val pool = day.all("pool").map { json.decodeFromJsonElement(DayPlace.serializer(), it) }
        val card = DayCard.of(folder, f, wishOf(day), pool, DayMaker.make(f, pool)); val now = card.stops.map { card.pool[it.place].name to it.about }; val same = (c["was"] as? JsonPrimitive)?.isString == true
        val was = if (same) now else (c["was"] as? JsonArray)?.map { l -> l.jsonArray.map { it.jsonPrimitive.content }.let { it[0] to it[1] } }
        val silent = c.s("silent") == "true"; val full = card.copy(notes = card.notes + c.words("none").map { "Nothing was found for \"$it\"." }, changes = was?.let { w -> DayCard.changes(w, now).ifEmpty { listOf(DayCard.SAME) } }.orEmpty())
        val got = DayCard.told(full, json.decodeFromJsonElement(DayFinder.Ask.serializer(), c.getValue("ask")), c.s("words"), was?.map { w -> DayPlace(w.first, "", 62.7, 7.1) }, f.fixed, silent)
        System.getenv("DAY_MAKER_GOT")?.let { java.io.File("$it.told").appendText("${JsonPrimitive(c.s("name"))}: ${JsonPrimitive(got)},\n") }
        if (got == c.s("want")) null else "${c.s("name")}\n  want ${c.s("want")}\n  got  $got"
    })

    /** Wikipedia alone is no answer of the web search, so the card can say that it does not answer. */
    @Test fun aRefusedSearchIsNoEmptyOne() {
        fun hit(only: Boolean) = app.caboose.agent.Builtins.Hit("Kornmark", "https://kornmark.example/", "", wikipediaOnly = only)
        assertEquals(1, DayDesk.answered(listOf(hit(false))).size); assertEquals(0, DayDesk.answered(emptyList()).size)
        org.junit.Assert.assertThrows(app.caboose.agent.SearchRefused::class.java) { DayDesk.answered(listOf(hit(true))) }
    }

    @Test fun aChangeKeepsWhatNobodySpokeOf() = wrong(doc.all("next").mapNotNull { c ->
        fun l(k: String) = c.words(k).map { DayPlace(it, "", 62.738, 7.158) }
        val n = DayCard.next(json.decodeFromJsonElement(DayFinder.Ask.serializer(), c.getValue("ask")), "", wishOf(c), l("now"), l("rest"), l("found"), c.s("from"))
        val got = listOf(n.pool.map { it.name + if (it.must) "!" else "" }, n.wish.start, n.most, n.was, n.core); val want = listOf(c.words("pool"), c.s("start"), c.s("most").toInt(), c.getValue("was").jsonArray.map { it.jsonPrimitive.int }, c.s("core").toInt())
        if (got == want) null else "${c.s("name")}: want $want, got $got"
    })

    /** What the card says goes to the folder and comes back as the same places, and what the person had put there keeps its entry. */
    @Test fun aPlanGoesIntoTheFolderAndComesBack() {
        val c = doc.all("days").first(); val f = frame(c); val pool = c.all("pool").map { json.decodeFromJsonElement(DayPlace.serializer(), it) }.mapIndexed { i, p -> if (i == 2) p.copy(own = 44) else p }
        val card = DayCard.of(folder, f, DayWish(), pool, DayMaker.make(f, pool)); assertEquals(card, DayCard.of(card.text)); assertEquals(7L, FolderTool.folder(card.text))
        val rows = DayCard.entries(card, 5).mapIndexed { i, e -> e.copy(id = 60L + i) }
        assertEquals(listOf("Tarn Lighthouse", "Grenna Point"), rows.map { it.words }); assertEquals(mapOf(44L to card.stops[2].about), DayCard.times(card))
        val back = DayCard.places(TripStops.of(rows)) { s -> pool.first { it.name == s.name }.spot }
        assertEquals(pool.take(2).map { it.copy(url = "") }, back)
    }
}
