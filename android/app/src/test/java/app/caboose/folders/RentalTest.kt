package app.caboose.folders

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** A rental in a trip folder, from rental.json, which the iPhone reads too: its reading, its words, Directions, the branch lookup and the terms title. */
class RentalTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/rental.json")!!.readText()).jsonObject
    private val zone = ZoneId.of(doc.s("zone"))
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.content.orEmpty()
    private fun JsonObject.o(k: String) = this[k]!!.jsonObject
    private fun JsonObject.l(k: String) = this[k]!!.jsonArray.map { it.jsonObject }

    private fun trip(c: JsonObject): FolderTrip {
        val mail = FolderMail(id = 1, folderId = 1, account = "1", box = "all", uid = 1, sender = c.s("sender"), senderName = c.s("senderName"), subject = "Your booking",
            at = Instant.parse(c.s("at")).toEpochMilli(), text = c.s("text"), place = FolderMail.IN)
        val read = FolderRead.parsed(c.o("reply").toString(), listOf(FolderRead.Piece(mail, c.s("text"))), zone)!!
        val place = c["place"]?.let { Json.decodeFromString<TripPlace>(it.toString()) }
        val entries = read.mapIndexed { i, e -> e.copy(id = i + 1L, sourceId = 1, place = TripPlace.text(place)) }
        return FolderTrip.of(FolderState(listOf(mail), entries, zone), zone, least = 1)!!
    }

    @Test fun aRentalIsReadWithItsBranchAndShownByIt() {
        for (c in doc.l("reading")) {
            val id = c.s("id"); val x = c.o("expect"); val t = trip(c); val s = t.stops.single(); val l = s.leg
            assertEquals(id, Leg.CAR, l.type)
            assertEquals(id, x.s("name"), l.name); assertEquals(id, x.s("booking"), l.booking)
            assertEquals(id, x.s("start"), s.start); assertEquals(id, x.s("end"), l.end)
            assertEquals(id, x.s("branch"), l.from.name); assertEquals(id, x.s("address"), l.from.address); assertEquals(id, x.s("hours"), l.from.hours)
            assertEquals(id, x.s("pickUp"), l.pickUp()); assertEquals(id, x.s("giveBack"), l.giveBack())
            assertEquals(id, x.s("directions"), l.directions()); assertEquals(id, x.s("returnDirections"), l.directions(end = true))
            assertEquals(id, x.s("source"), t.from(s))
            assertEquals(id, x.s("found"), RentalBranch.found(l.from))
            val next = x["next"]!!.jsonArray.map { it.jsonPrimitive.content }
            assertEquals(id, next[0], t.next(Instant.parse(doc.s("now"))).first().words)
            assertEquals(id, next[1], t.next(Instant.parse("2026-12-28T12:00:00Z")).first().words)
            x["wanted"]?.let { assertEquals(id, it.jsonPrimitive.boolean, RentalBranch.wanted(l, s.entry)) }
        }
    }

    private class Fake(val c: JsonObject) : RentalBranch.Web {
        val asked = ArrayList<String>(); val read = ArrayList<String>()
        private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.content.orEmpty()
        override suspend fun search(q: String) = c["hits"]!!.jsonArray.map { it.jsonObject }.map { RentalBranch.Hit(it.s("url"), it.s("title")) }.also { asked += q }
        override suspend fun page(url: String) = c["pages"]!!.jsonObject[url]?.jsonPrimitive?.content?.also { read += url }
        override suspend fun ask(system: String, user: String): String? {
            val url = c["pages"]!!.jsonObject.entries.firstOrNull { it.value.jsonPrimitive.content == user }?.key ?: return null
            return c["replies"]!!.jsonObject[url]?.jsonPrimitive?.content
        }
        override suspend fun country(town: String) = c.s("country").ifEmpty { null }
        override suspend fun listings(q: String) = c["listings"]!!.jsonArray.map { it.jsonObject }.map { RentalBranch.Listing(it.s("name"), it.s("address"), it["lat"]!!.jsonPrimitive.double, it["lon"]!!.jsonPrimitive.double) }
        override suspend fun coords(address: String) = c["coords"]!!.jsonObject[address]?.jsonArray?.let { it[0].jsonPrimitive.double to it[1].jsonPrimitive.double }
    }

    @Test fun aBranchIsKeptOnlyFromTheCompanysOwnSiteOrAMapListing() = runBlocking {
        for (c in doc.l("lookup")) {
            val id = c.s("id"); val x = c.o("expect"); val web = Fake(c)
            val got = RentalBranch.find(c.s("company"), c.s("town"), c.s("domain"), LocalDate.parse(c.s("today")), web)
            assertEquals(id, listOf(x.s("query")), web.asked)
            assertEquals(id, x["read"]!!.jsonArray.map { it.jsonPrimitive.content }, web.read)
            assertEquals(id, Json.decodeFromString<TripPlace>(x.o("place").toString()), got)
            x["found"]?.let { assertEquals(id, it.jsonPrimitive.content, RentalBranch.found(Spot(address = got.address, site = got.site, seen = got.on))) }
        }
    }

    @Test fun aLookedForBranchIsStoredOnceOnTheBooking() = runBlocking {
        val c = doc.l("reading").first { it.s("id") == "town-only" }; val look = doc.l("lookup").first { it.s("id") == "own-site" }
        val dao = FakeFolders(); val now = Instant.parse(doc.s("now")).toEpochMilli()
        val fid = dao.insert(Folder(name = "Brightwater trip", state = Folder.KEPT, kind = Folder.TRIP, createdAt = now, checkedAt = now, said = Folder.NONE))
        val mail = FolderMail(folderId = fid, account = "1", box = "all", uid = 1, sender = c.s("sender"), senderName = c.s("senderName"), subject = "Your booking", at = Instant.parse(c.s("at")).toEpochMilli(), text = c.s("text"), place = FolderMail.IN)
        dao.insertMails(listOf(mail)); val m = dao.mailsOnce(fid).single()
        dao.insertEntries(FolderRead.parsed(c.o("reply").toString(), listOf(FolderRead.Piece(m, c.s("text"))), zone)!!.map { it.copy(folderId = fid, sourceId = m.id) })
        val w = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, _ -> "{}" } }, { now }, zone, "English")
        val web = Fake(look); w.branches(fid, web); w.branches(fid, web)
        assertEquals("one search for one booking, also when the look runs again", 1, web.asked.size)
        val t = FolderTrip.of(FolderState(dao.mailsOnce(fid), dao.entriesOnce(fid), zone), zone, least = 1)!!
        assertEquals("4 Harbour Road, 7410 Brightwater", t.stops.single().leg.from.address)
        assertEquals("Pick up the car at Kestrel Cars, 4 Harbour Road", t.stops.single().leg.pickUp())
    }

    @Test fun ownedDomains() { for (p in doc["owned"]!!.jsonArray) p.jsonArray.let { assertEquals(it[1].jsonPrimitive.content, RentalBranch.owned(it[0].jsonPrimitive.content)) } }

    @Test fun theTermsCardIsNamedForItsKind() { for ((k, v) in doc.o("terms")) assertEquals(k, v.jsonPrimitive.content, TermsView.title(k)) }

    @Test fun theReadingAsksForTheRentalBranch() {
        val p = FolderRead.entries("English")
        assertEquals(true, "For a rental car: at is the rental company" in p && "to_address" in p && "hours" in p)
    }
}
