package app.caboose.folders

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import app.caboose.place.Spot as Point

/** The planned stops of a day, in stops.json, which the iPhone app reads too. */
class TripStopsTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/stops.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.all(k: String) = getValue(k).jsonArray.map { it.jsonObject }
    private fun rows(c: JsonObject, k: String) = c.all(k).map { VectorEntries.of(it).copy(fix = it.s("fix")) }
    private val oslo = ZoneId.of("Europe/Oslo")

    @Test fun eachDayHasItsOrderWaysAndRoutes() {
        val wrong = ArrayList<String>()
        for (c in doc.all("days")) {
            val phone = ZoneId.of(c.s("phone")); val now = LocalDateTime.parse(c.s("now")).atZone(oslo).toInstant(); val day = LocalDate.parse(c.s("day")); val town = c.s("town")
            val booked = rows(c, "bookings"); val state = FolderState(emptyList(), booked + rows(c, "stops"), phone); val trip = state.dayTrip
            val spots = c.getValue("spots").jsonObject.mapValues { (_, v) -> v.jsonArray.map { it.jsonPrimitive.double }.let { Point(it[0], it[1]) } }
            val zones = c["zones"]?.jsonObject.orEmpty().mapValues { it.value.jsonPrimitive.content }
            val d = TripStops.day(day, trip?.days?.firstOrNull { it.day == day }?.rows.orEmpty(), TripStops.of(rows(c, "stops")), trip, Leave.Known(spots, last = Leave.By.entries.firstOrNull { it.name == c.s("last") }, zones = zones, ways = c["ways"]?.let { Json.decodeFromJsonElement<Map<String, Leave.Go>>(it) }.orEmpty()), town)
            val got = buildJsonObject {
                putJsonArray("lines") { d.items.forEach { i ->
                    i.way?.let { add("  " + it.words) }
                    val time = i.stop?.about?.let { "about $it" } ?: i.row?.let { r -> if (r.ends) r.stop.endTime else r.stop.time }?.toString()
                    add(listOfNotNull(time, i.name, if (d.past(i, now, phone)) "(past)" else null).joinToString(" "))
                } }
                put("sunset", d.sunset()?.toString().orEmpty())
                putJsonObject("steps") { d.items.mapNotNull { it.stop }.forEach { s -> putJsonArray("${s.entry.id}") { add(d.step(s.entry.id, false)); add(d.step(s.entry.id, true)) } } }
                putJsonArray("routes") { d.routes(now, phone, c.s("most").toInt(), town).forEach { r -> add("${r.first} ${r.by.ifEmpty { "any" }}: ${(listOf(r.from).filter { it.isNotEmpty() }.map { "from $it" } + r.places).joinToString(" > ")}") } }
            }
            for (k in got.keys) if (got[k] != c[k]) wrong += "${c.s("name")} $k\n  want ${c[k]}\n  got  ${got[k]}"
        }
        assertTrue(wrong.joinToString("\n", "\n"), wrong.isEmpty())
    }

    @Test fun theSunSetsAsTheAlmanacSays() {
        for (c in doc.all("sunsets")) {
            val at = TripStops.sunset(LocalDate.parse(c.s("day")), Point(c.s("lat").toDouble(), c.s("lon").toDouble()), ZoneId.of(c.s("zone")))
            assertEquals("$c", c.s("at"), at?.toString().orEmpty())
        }
    }

    private val stored = doc.getValue("stored").jsonObject
    private fun restored() = FakeFolders().also { dao -> runBlocking { FolderWork.replace(dao, Json.decodeFromJsonElement(FolderCopy.serializer(), stored.getValue("copy"))) } }
    private fun work(dao: FakeFolders) = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, _ -> "{}" } }, { 1_790_000_100_000 }, oslo, "English")
    private fun state(l: List<FolderEntry>) = FolderState(emptyList(), l, oslo)

    /**
     * What version 0.20.0 does with a planned stop in a backup: it knows the kind and reads nothing else of it, so a stop is an address among the
     * numbers. It is no booking, has no moment and no notice. A stop kept as a booking with one more mark had all three there.
     */
    @Test fun anOlderVersionShowsAnAddressThatNeverRings() = runBlocking {
        val rows = restored().allEntries(); assertEquals(3, rows.size)
        // What the app writes now has the form of the backup above, so what holds for those rows holds for each stop.
        fun form(e: FolderEntry) = listOf(e.kind, e.label, e.words, e.value, e.quote, e.source, e.plan)
        val day = LocalDate.parse("2027-04-13")
        assertEquals(rows.filter { it.id == 10L }.map(::form), listOf(form(TripStops.entry(7, "Tarn Lighthouse", "9 Cliff Road, Tarn", day, "11:10", 0))))
        // It does not know the mark, so it stands here without it.
        val older = rows.map { if (it.kind == Leg.KIND) it else it.copy(plan = "") }; val s = state(older)
        assertEquals(stored.getValue("numbers").jsonArray.map { it.jsonPrimitive.content }.sorted(), s.numbers.map { "${it.words}: ${it.value}" }.sorted())
        assertEquals("what an older version reads in that field", listOf(NumberFor()), rows.filter { it.kind == "number" }.map(NumberFor::of).distinct())
        assertEquals(listOf("Table at Tangmoor"), Ahead.of(s, oslo).map { it.card.title }); assertEquals(1, s.dayTrip!!.stops.size)
        assertTrue("a second address is no doubt when the person wrote it", FolderState.settle(older, emptyList(), oslo).all { it.replacedBy == null && it.sure })
    }

    @Test fun aBackupKeepsTheStopsAsBothPhonesWriteThem() = runBlocking {
        val dao = restored(); val stops = TripStops.of(dao.allEntries())
        assertEquals(listOf("Tarn Lighthouse", "Old mill"), stops.map { it.name }); assertEquals(listOf("9 Cliff Road, Tarn", ""), stops.map { it.address })
        val again = Json.decodeFromString(FolderCopy.serializer(), Json.encodeToString(FolderCopy.serializer(), dao.copy()))
        assertEquals(dao.allEntries(), again.entries)
        val plans = stored.getValue("plans").jsonArray.map { it.jsonPrimitive.content }
        assertEquals(plans, stops.map { it.entry.plan }); assertEquals(plans, stops.map { it.mark.text })
    }

    /** Only the days of the trip show a stop: no number, no timeline, no frame, no search, no notice, no booking and nothing for the model. */
    @Test fun nothingOfTheTripFollowsFromAPlannedStop() {
        val rows = runBlocking { restored().allEntries() }; val booked = rows.filter { it.kind == Leg.KIND }; val a = state(rows); val b = state(booked)
        assertEquals(b.given, a.given); assertEquals(emptyList<FolderEntry>(), a.numbers); assertEquals(b.timeline, a.timeline)
        val today = LocalDate.parse("2027-04-01"); val f = a.frame(TripData(), "Olsund trip", today); val g = b.frame(TripData(), "Olsund trip", today)
        assertEquals(listOf(g?.first, g?.last, g?.places), listOf(f?.first, f?.last, f?.places))
        assertEquals(Ahead.of(b, oslo).map { it.key }, Ahead.of(a, oslo).map { it.key }); assertEquals(1, a.dayTrip!!.stops.size)
        assertNull(state(rows - booked.toSet()).dayTrip)
    }

    /** A mail with the same address stays a number of its own, and the stop stays on its day. */
    @Test fun aMailWithTheSameAddressTakesNothingFromTheStop() {
        val rows = runBlocking { restored().allEntries() }
        val mail = FolderEntry(id = 20, folderId = 7, kind = "number", label = "address", words = "Lighthouse office", value = "9 Cliff Road, Tarn", quote = "9 Cliff Road, Tarn", sourceId = 0, source = FolderEntry.SAID, at = 1_790_000_200_000)
        val l = FolderState.settle(rows + mail, emptyList(), oslo)
        assertEquals(listOf(mail.id), state(l).numbers.map { it.id }); assertEquals(rows.filter { it.kind == "number" }.toSet(), TripStops.of(l).map { it.entry }.toSet())
    }

    @Test fun foldersPutTogetherAndMovedKeepTheStops() = runBlocking {
        val dao = restored(); dao.insert(Folder(id = 9, name = "Kornmark trip", state = Folder.KEPT, createdAt = 2, kind = Folder.TRIP)); val w = work(dao)
        fun marks(id: Long) = runBlocking { TripStops.of(dao.entriesOnce(id)).map { it.name to it.mark } }
        val all = marks(7); assertEquals(2, all.size)
        assertNotNull(w.join(9, 7)); assertEquals(all, marks(9))
        dao.insert(Folder(id = 11, name = "Tarn trip", state = Folder.KEPT, createdAt = 3)); val one = TripStops.of(dao.entriesOnce(9)).first()
        assertNotNull(w.move(9, entries = listOf(one.entry.id), to = 11)); assertEquals(all.take(1), marks(11)); assertEquals(all.drop(1), marks(9))
    }

    @Test fun aStepAndAnotherTimeCanBeUndone() = runBlocking {
        val dao = restored(); val w = work(dao); val before = dao.entriesOnce(7).toSet()
        val s = TripStops.of(dao.entriesOnce(7)).first()
        val old = w.plan(7, mapOf(s.entry.id to s.mark.copy(about = "12:40")))
        assertEquals(listOf("12:40", ""), TripStops.of(dao.entriesOnce(7)).map { it.mark.about }); assertEquals(1, old.size)
        w.undo(7, entries = old); assertEquals(before, dao.entriesOnce(7).toSet())
        val out = w.takeOut(7, s.entry.id); assertEquals(listOf("Old mill"), TripStops.of(dao.entriesOnce(7)).map { it.name })
        w.undo(7, entries = out); assertEquals(before, dao.entriesOnce(7).toSet())
        assertTrue("nothing else of the folder is changed by it", w.plan(7, mapOf(4L to s.mark)).isEmpty())
    }

    /** A plan of a day goes on it, takes the place of an earlier one, and comes off again. What the person put there stays. */
    @Test fun aPlanGoesOnTheDayAndComesOffIt() = runBlocking {
        val dao = restored(); val w = work(dao); val before = dao.entriesOnce(7).toSet(); val day = "2027-04-13"
        fun made(name: String, about: String) = TripStops.entry(7, name, "", LocalDate.parse(day), about, 1).let { it.copy(plan = StopMark(day, about, made = true, stay = 45).text) }
        suspend fun names() = TripStops.of(dao.entriesOnce(7)).map { "${it.mark.about} ${it.name}".trim() }.toSet()
        val mill = TripStops.of(dao.entriesOnce(7)).first { it.name == "Old mill" }.entry.id
        val one = w.usePlan(7, day, listOf(made("Grenna Point", "09:30")), mapOf(mill to "12:20"))
        assertEquals(setOf("09:30 Grenna Point", "11:10 Tarn Lighthouse", "12:20 Old mill"), names())
        val two = w.usePlan(7, day, listOf(made("Glass Museum", "15:00")), emptyMap()); assertEquals(setOf("15:00 Glass Museum", "11:10 Tarn Lighthouse", "12:20 Old mill"), names())
        // The card of the first plan has nothing to take back while the second one is on the day.
        val old = DayCard(7, 1, day, state = DayCard.USED, added = one.added, old = one.entries); val new = old.copy(added = two.added, old = two.entries)
        assertEquals(listOf(true, false), listOf(old, new).map { it.replaced(dao.entriesOnce(7)) })
        assertEquals(old.copy(state = DayCard.NEWER, added = emptyList(), old = emptyList()), old.after(new)); assertNull("another day", old.after(new.copy(day = "2027-04-14"))); assertNull("not used", old.copy(state = DayCard.LEFT).after(new))
        val off = w.clearPlan(7, day); assertEquals(setOf("11:10 Tarn Lighthouse", "12:20 Old mill"), names())
        w.undo(7, entries = off); assertEquals(setOf("15:00 Glass Museum", "11:10 Tarn Lighthouse", "12:20 Old mill"), names())
        w.undoWas(7, two); assertEquals(setOf("09:30 Grenna Point", "11:10 Tarn Lighthouse", "12:20 Old mill"), names())
        w.undoWas(7, one); assertEquals(before, dao.entriesOnce(7).toSet())
    }

    /** A chat about the folder and the lookup of a day know what is planned, and that it is not booked. */
    @Test fun aChatKnowsWhatIsPlanned() = runBlocking {
        val dao = restored(); val f = dao.one(7)!!; val l = dao.entriesOnce(7); val told = doc.getValue("told").jsonObject
        assertEquals(told.getValue("page").jsonArray.map { it.jsonPrimitive.content }, FolderAsk.page(FolderWhole(f, emptyList(), l, oslo), 8_000).lines().filter { "planned by the user" in it })
        assertEquals(told.getValue("days").jsonArray.map { it.jsonPrimitive.content }, app.caboose.calendar.DayLookup.planned(f, state(l), l).map { "${it.words} | ${it.value} | ${it.shown}" })
    }

    /** The tap on **Make a plan** is a call that the app makes, so no model has to understand it. */
    @Test fun theCallOfTheTapHasTheDayAndTheWish() {
        val day = LocalDate.parse("2027-04-13"); fun call(wish: String) = Json.parseToJsonElement(FolderTool.planCall(FolderTool.planRef(day), FolderTool.planWords(day, wish))!!.args).jsonObject
        assertEquals(listOf("plan", "2027-04-13", "the coast: slowly"), call(" the coast: slowly ").let { listOf(it.s("action"), it.s("day"), it.s("words")) }); assertEquals("", call("").s("words"))
        assertNull(FolderTool.planCall("mode:search", "Plan Tuesday 13 April")); assertNull(FolderTool.planCall(null, "Plan Tuesday 13 April"))
        val c = DayCard(3, 5, "$day", sum = "a\nb"); assertEquals(c, DayCard.of(c.text))
    }

    @Test fun aChangeKeepsWhatThePersonDidNotTouch() {
        for (c in doc.all("changes")) {
            val e = FolderEntry(id = 10, folderId = 7, kind = "number", label = "address", words = c.s("words"), value = c.s("value"), quote = "", source = FolderEntry.ADDED, sourceId = 0, at = 1, plan = c.s("plan"))
            val s = TripStops.of(listOf(e)).single(); val to = c.getValue("to").jsonObject
            val new = TripStops.changed(s, to.s("name"), to.s("address"), LocalDate.parse(to.s("day")), to.s("about"), c.s("stands").toInt())
            assertEquals(c.s("name"), c.getValue("got").jsonArray.map { it.jsonPrimitive.content }, listOf(new.words, new.value, new.plan)); assertEquals(c.s("name"), c.s("said"), TripStops.said(s, new))
        }
    }

    @Test fun anotherDayCanBeUndone() = runBlocking {
        val dao = restored(); val w = work(dao); val before = dao.entriesOnce(7).toSet(); val s = TripStops.of(dao.entriesOnce(7)).first()
        val old = w.correct(7, TripStops.changed(s, "Tarn Light", "", LocalDate.parse("2027-04-14"), "", 40_200)); val now = TripStops.of(dao.entriesOnce(7)).first { it.entry.id == s.entry.id }
        assertEquals(listOf("Tarn Light", "", "2027-04-14"), listOf(now.name, now.address, "${now.day}")); assertEquals(emptyList<FolderEntry>(), state(dao.entriesOnce(7)).numbers)
        w.undo(7, entries = old); assertEquals(before, dao.entriesOnce(7).toSet())
    }

    @Test fun aTripWithNothingBookedHasItsDays() {
        fun plan(l: List<TripStated>, from: String, to: String) = TripPlan.bare(state(emptyList()).frame(TripData(l, from = from, to = to), "Coast trip", LocalDate.parse("2027-03-20"))!!)
        val one = plan(listOf(TripStated("Kornmark")), "2027-04-11", "2027-04-13").sections.single()
        assertEquals("Kornmark, Sun 11 to Tue 13 Apr", one.title); assertEquals(listOf(11, 12, 13), one.days.map { it.day.dayOfMonth })
        assertEquals("Sun 11 to Tue 13 Apr", plan(listOf(TripStated("Kornmark"), TripStated("Olsund")), "2027-04-11", "2027-04-13").sections.single().title)
        assertTrue(plan(listOf(TripStated("Kornmark")), "", "").sections.isEmpty())
    }

    @Test fun theMapsAppGetsTheStopsInOrder() = doc.getValue("links").jsonArray.map { it.jsonObject }.forEach { c ->
        fun s(k: String) = c.getValue(k).jsonPrimitive.content
        assertEquals(s("google"), app.caboose.place.MapLinks.route(c.getValue("places").jsonArray.map { it.jsonPrimitive.content }, s("from"), s("by")))
    }
}
