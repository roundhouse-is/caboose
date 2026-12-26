package app.caboose.folders

import app.caboose.weather.Units
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The shared cases of `packing.json`, which the iPhone reads too, and what a tick keeps. */
class PackingTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/packing.json")!!.readText()).jsonObject
    private val json = Json { ignoreUnknownKeys = true }
    private fun cases(k: String) = doc[k]!!.jsonArray.map { it.jsonObject }
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.b(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull == true
    private fun JsonObject.d(k: String) = s(k).takeIf { it.isNotEmpty() }?.let(LocalDate::parse)
    private fun JsonObject.l(k: String) = this[k] as? JsonArray ?: JsonArray(emptyList())
    private fun JsonElement.at(i: Int) = jsonArray.getOrNull(i)?.takeIf { it !is JsonNull }?.jsonPrimitive
    private fun data(o: JsonObject) = o["data"]?.let { json.decodeFromJsonElement(PackData.serializer(), it) } ?: PackData()
    private fun closed(o: JsonObject) = o.l("closed").map { HealthOrders.Closed(LocalDate.parse(it.at(0)!!.content), LocalDate.parse(it.at(1)!!.content)) }

    private fun input(o: JsonObject): Packing.Input {
        val first = o.d("first"); val last = o.d("last"); val today = o.d("today")!!
        val stops = o.l("stops").map { s -> TripTown(s.at(0)!!.content, s.at(1)?.let { LocalDate.parse(it.content) }, s.at(2)?.let { LocalDate.parse(it.content) }, "", emptyList(), s.at(3)?.boolean == true) }
        return Packing.Input(today, first, last, data(o), o.s("home"), o.l("lands").map { Packing.Land(it.at(0)!!.content, it.at(1)!!.content) }, o.b("flight"),
            o.l("cars").map { Packing.Car(it.at(0)!!.long, LocalDate.parse(it.at(1)!!.content)) },
            o.l("brings").map { it.jsonObject }.map { Packing.Bring(it["entry"]!!.jsonPrimitive.long, it["booking"]!!.jsonPrimitive.long, it.s("text"), it.s("what"), it.d("day")!!, it.s("from")) },
            o.l("ways").map { Packing.Way(it.at(0)!!.content, it.at(1)!!.content == "flight", it.at(2)!!.boolean) },
            o.l("meds").map { it.jsonObject }.map { Packing.Med(it["id"]!!.jsonPrimitive.long, it.s("name"), it.s("strength"), HealthOrders.parseInfo("$it")) }, closed(o), o.b("locked"),
            Packing.days(TripFrame(stops, first, last, false, "", emptyList(), "", emptyList(), emptyList(), today)),
            o["sky"]?.jsonObject.orEmpty().mapValues { (_, v) -> v.jsonObject.let { p -> Packing.Sky(p.b("found"), p.s("at").takeIf { it.isNotEmpty() }?.let(Instant::parse), p["days"]!!.jsonObject.entries.associate { (d, x) ->
                LocalDate.parse(d) to Packing.Day(x.at(0)!!.double, x.at(1)!!.double, x.at(2)?.int, x.at(3)?.double ?: 0.0, x.at(4)?.boolean == true) }) } },
            Packing.Net.valueOf(o.s("net").ifEmpty { "fine" }.uppercase()), Units.valueOf(o.s("units").ifEmpty { "METRIC" }), ZoneId.of(o.s("zone").ifEmpty { "UTC" }),
            o.l("things").map { Packing.Thing(it.at(0)!!.content, it.at(1)!!.content, it.at(2)!!.boolean) })
    }

    private fun text(s: Packing.Sheet): List<String> = Packing.Kind.entries.flatMap { k ->
        val g = s.group(k); fun info(i: Packing.Info?) = listOfNotNull(i?.let { "> " + listOf(it.title, it.note).filter(String::isNotEmpty).joinToString(". ") })
        val lines = when (k) { Packing.Kind.MEDICINES -> s.runsOut.map { (if (it.collect) "!c " else "! ") + "${it.title}. ${it.text}" }; Packing.Kind.CLOTHES -> info(s.early); else -> emptyList() } +
            g?.lines.orEmpty().map { l -> "[${if (l.ticked) "x" else " "}] ${l.key} ${l.number}: " + listOf(l.title, l.note).filter { it.isNotEmpty() }.joinToString(". ") } +
            (if (g?.foot.isNullOrEmpty()) emptyList() else listOf("- ${g!!.foot}")) +
            when (k) { Packing.Kind.PAPERS -> info(s.tickets); Packing.Kind.MEDICINES -> if (s.locked) listOf("> locked") else info(s.abroad); else -> emptyList() }
        if (lines.isEmpty()) lines else listOf("# " + (g?.title ?: s.title(k))) + lines
    }

    private fun check(c: JsonObject) {
        val name = c.s("name"); val s = Packing.of(input(c["in"]!!.jsonObject))
        c["list"]?.let { l -> assertEquals(name, l.jsonArray.joinToString("\n") { it.jsonPrimitive.content }, text(s).joinToString("\n")) }
        c["row"]?.let { assertEquals(name, it.jsonPrimitive.content, s.row) }
        c["still"]?.let { assertEquals(name, it.jsonPrimitive.content, s.still) }
        c["out"]?.let { l -> assertEquals(name, l.jsonArray.map { it.jsonPrimitive.content }, s.out.map { it.title }) }
        c["spoken"]?.jsonObject?.forEach { (k, w) -> assertEquals(name, w.jsonPrimitive.content, s.groups.flatMap { it.lines }.first { it.key == k }.spoken) }
    }

    @Test fun eachCaseHasItsLines() = cases("cases").forEach(::check)
    @Test fun tenTripsHaveTheirClothes() = cases("trips").forEach(::check)

    @Test fun theRowStandsWhereItBelongs() = cases("at").forEach { c ->
        assertEquals(c.s("name"), c.s("at"), Packing.at(data(c), c.d("first"), c.d("last"), c.d("today")!!, c.b("dead")).name.lowercase())
    }

    @Test fun aTripMovesTheOrderDay() = cases("orders").forEach { c ->
        val trips = c.l("trips").map { HealthOrders.Away(LocalDate.parse(it.at(0)!!.content), LocalDate.parse(it.at(1)!!.content)) }
        val o = HealthOrders.order("Ramipril", HealthOrders.parseInfo("${c["medicine"]}"), "GB", trips = trips)
        assertEquals(c.s("name"), c.s("order_by"), o.orderBy?.toString().orEmpty())
        assertEquals(c.s("name"), c.s("line"), o.turn?.line.orEmpty())
    }

    private fun line(key: String, title: String, n: Int, ticked: Boolean = false) = Packing.Line(key, title, "", n, ticked)

    @Test fun aTickKeepsItsNumberAndNoNameOfAMedicine() {
        val d = PackData().tick(line("wear:warm", "Warm clothes for 3 days", 3)).tick(line("med:7", "Ramipril 5 mg: 10", 10))
        assertEquals(mapOf("wear:warm" to 3, "med:7" to 10), d.ticks)
        assertEquals(mapOf("wear:warm" to "Warm clothes for 3 days"), d.words)
        assertFalse("Ramipril" in TripData(pack = d).text)
        assertEquals(PackData(), d.tick(line("wear:warm", "", 3, true)).tick(line("med:7", "", 10, true)))
        assertEquals(d, TripData.of(TripData(pack = d).text).pack)
    }

    @Test fun aTripWithoutAListIsWrittenAsBefore() {
        assertEquals("", TripData().text)
        assertFalse("pack" in TripData(from = "2027-04-12").text)
        assertEquals(PackData(), TripData.of("{\"from\":\"2027-04-12\"}").pack)
    }

    /** Undo takes back one step, and what was done since then stays. */
    @Test fun undoTakesBackOnlyItsStep() {
        val d = PackData().add("Tripod").tick(line("own:1", "Tripod", 1)); val later = line("paper:id", "Passport or ID card", 1)
        fun back(act: (PackData) -> PackData, since: (PackData) -> PackData = { it.tick(later) }) = since(act(d)).undo(d, act(d))
        val same = d.tick(later)
        assertEquals(same, back({ it.takeOut("own:1") })); assertEquals(same, back({ it.copy(on = PackData.NO) })); assertEquals(same, back({ it.change(1, "Small tripod") }))
        assertEquals(same, back({ it.always(1, "44") })); assertEquals(same, back({ it.copy(ticks = emptyMap(), words = emptyMap()) }))
        assertEquals(listOf("Adapter", "Tripod"), back({ it.always(1, "44") }, { it.add("Adapter") }).run { assertEquals(setOf("own:2"), ticks.keys); assertEquals("Tripod", own.last().text); own.map { it.text } })
    }

    /** What a backup does not hold takes its tick along, so that it never stands on another thing that gets the number. */
    @Test fun ticksGoWithTheirThings() {
        val d = PackData(ticks = mapOf("med:7" to 10, "med:9" to 0, "bring:41" to 1, "me:1" to 1, "me:2" to 1, "own:1" to 1, "wear:warm" to 3), words = mapOf("bring:41" to "Licence", "me:2" to "Charger"), out = listOf("me:1", "bring:50"))
        val r = d.renumbered(entry = { n -> n.takeIf { it == 7L || it == 41L } }, thing = { n -> 5L.takeIf { n == 1L } })
        assertEquals(mapOf("med:7" to 10, "bring:41" to 1, "me:5" to 1, "own:1" to 1, "wear:warm" to 3), r.ticks); assertEquals(mapOf("bring:41" to "Licence"), r.words); assertEquals(listOf("me:5"), r.out)
    }

    @Test fun ownThingsKeepTheirNumbers() {
        val d = PackData().add("Tripod\n\n  Boots for Mia \n" + "x".repeat(300))
        assertEquals(listOf(1 to "Tripod", 2 to "Boots for Mia", 3 to "x".repeat(200)), d.own.map { it.id to it.text })
        val ticked = d.tick(line("own:1", "Tripod", 1))
        assertEquals("Small tripod", ticked.change(1, "Small tripod").run { assertEquals("Small tripod", words["own:1"]); own.first().text })
        val moved = ticked.always(1, "44")
        assertEquals(mapOf("me:44" to 1), moved.ticks); assertEquals(mapOf("me:44" to "Tripod"), moved.words); assertEquals(listOf(2, 3), moved.own.map { it.id })
        assertTrue("own:2" in d.takeOut("own:2").out); assertEquals(d, d.takeOut("own:2").bringBack("own:2"))
    }
}
