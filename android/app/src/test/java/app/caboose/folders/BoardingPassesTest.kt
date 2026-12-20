package app.caboose.folders

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Shared boarding pass and ticket rules from boarding-passes.json, read by iPhone too. */
class BoardingPassesTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/boarding-passes.json")!!.readText()).jsonObject
    private val json = Json { ignoreUnknownKeys = true }
    private val zone = ZoneId.of("Europe/Oslo")

    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.b(k: String, default: Boolean = false) = this[k]?.jsonPrimitive?.booleanOrNull ?: default
    private fun JsonObject.i(k: String, default: Int = 0) = this[k]?.jsonPrimitive?.intOrNull ?: default
    private fun JsonObject.l(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonObject }

    private fun mails(c: JsonObject): List<FolderMail> = c.l("mails").map { m ->
        val at = Instant.parse(m.s("at")).toEpochMilli()
        FolderMail(
            id = m.s("id").toLong(),
            folderId = 1L,
            account = "",
            box = FolderPapers.BOX,
            uid = 0,
            sender = "",
            subject = m.s("subject"),
            at = at,
            text = m.s("subject"),
            place = m.s("place"),
            paper = m.s("paper"),
            part = m["part"]?.jsonPrimitive?.longOrNull ?: 0L,
            readAt = at,
            filesAt = at,
        )
    }

    private fun entries(c: JsonObject): List<FolderEntry> = c.l("entries").map { e ->
        FolderEntry(
            id = e.s("id").toLong(),
            folderId = 1L,
            kind = e.s("kind"),
            words = e.s("words"),
            value = e.s("value"),
            quote = e.s("words"),
            source = FolderEntry.MAIL,
            sourceId = e.s("mail").toLong(),
            at = Instant.parse(e.s("at")).toEpochMilli(),
            plan = e["leg"]?.toString().orEmpty(),
        )
    }

    private fun codes(c: JsonObject): Map<Long, List<DetectedCode>> =
        (c["codes"]?.jsonObject ?: JsonObject(emptyMap())).entries.associate { (k, v) ->
            k.toLong() to v.jsonArray.map { item ->
                val o = item.jsonObject
                DetectedCode(
                    page = o.i("page"),
                    format = o.s("format"),
                    value = o.s("value"),
                    cropPath = o.s("cropPath"),
                    blurry = o.b("blurry"),
                    isPass = o.b("isPass"),
                    pkpassBoarding = o.b("pkpassBoarding"),
                    alt = o.s("alt"),
                )
            }
        }

    @Test fun paymentCodesAreFilteredOut() {
        for (c in doc.l("payment_filter")) {
            assertEquals(c.s("id"), c.b("payment"), TravelCodeFilter.isPaymentCode(c.s("value")))
        }
    }

    @Test fun papersQualifyAndExtractFactsFromLegs() {
        val cases = doc.l("papers")
        assertTrue(cases.size >= 10)
        for (c in cases) {
            val id = c.s("id")
            val today = LocalDate.parse(c.s("today"))
            val state = FolderState(mails(c), entries(c), zone)
            val trip = state.dayTrip
            val frameObj = c["frame"]?.jsonObject
            val frame = frameObj?.let { fo ->
                val stated = json.decodeFromJsonElement<TripData>(fo["stated"]!!)
                TripFrame.of(stated, trip?.booked().orEmpty(), "", emptyList(), today)
            } ?: state.frame(TripData(), "", today)
            val deck = BoardingPasses.of(trip, frame, state, codes(c), today)
            val expect = c["expect"]!!.jsonObject
            assertEquals("$id visible", expect.b("visible"), deck.visible)
            val wantPasses = expect.l("passes")
            assertEquals("$id count", wantPasses.size, deck.passes.size)
            for ((idx, wp) in wantPasses.withIndex()) {
                val got = deck.passes[idx]
                assertEquals("$id[$idx] paperId", wp.s("paperId").toLong(), got.paperId)
                assertEquals("$id[$idx] kindLabel", wp.s("kindLabel"), got.kindLabel)
                assertEquals("$id[$idx] title", wp.s("title"), got.title)
                assertEquals("$id[$idx] who", wp.s("who"), got.who)
                assertEquals("$id[$idx] seat", wp.s("seat"), got.seat)
                assertEquals("$id[$idx] whenLine", wp.s("whenLine"), got.whenLine)
                assertEquals("$id[$idx] placeLine", wp.s("placeLine"), got.placeLine)
            }
        }
    }

    @Test fun cardShowsFromDayBeforeUntilTravelEnds() {
        val cases = doc.l("window")
        assertTrue(cases.size >= 8)
        for (c in cases) {
            val id = c.s("id")
            val today = LocalDate.parse(c.s("today"))
            val start = LocalDate.parse(c.s("start"))
            val end = LocalDate.parse(c.s("end"))
            val monthOnly = c.b("monthOnly")
            val hasPass = c.b("hasPass")
            val paper = FolderMail(
                id = 1L, folderId = 1L, account = "", box = FolderPapers.BOX, uid = 0,
                sender = "", subject = "Ticket", at = Instant.parse("2026-12-10T10:00:00Z").toEpochMilli(),
                text = "", place = FolderMail.IN, paper = FolderMail.SHARED,
            )
            val entry = if (monthOnly) emptyList() else listOf(
                FolderEntry(
                    id = 2L, folderId = 1L, kind = Leg.KIND, words = "Flight", value = "${start}T09:00",
                    quote = "Flight", source = FolderEntry.MAIL, sourceId = 1L,
                    at = Instant.parse("2026-12-10T10:00:00Z").toEpochMilli(),
                    plan = Leg(type = Leg.FLIGHT, number = "NV 1", from = Spot("Berlin", "BER", zone = "Europe/Berlin"), to = Spot("Selvhaven", "SLV", zone = "Europe/Oslo"), end = "${end}T12:00").text,
                )
            )
            val state = FolderState(listOf(paper), entry, zone)
            val trip = state.dayTrip
            val frame = if (monthOnly) {
                TripFrame.of(TripData(), emptyList(), "Selvhaven December 2026", emptyList(), today)
            } else {
                TripFrame.of(TripData(from = start.toString(), to = end.toString(), stops = listOf(TripStated("Selvhaven", start.toString(), end.toString()))), trip?.booked().orEmpty(), "", emptyList(), today)
            }
            val codeMap = if (hasPass) mapOf(1L to listOf(DetectedCode(0, TravelCodeFormat.AZTEC, "TEST-PASS", "", false))) else emptyMap()
            val deck = BoardingPasses.of(trip, frame, state, codeMap, today)
            assertEquals(id, c.b("visible"), deck.visible)
        }
    }

    @Test fun passesOrderByTimeAndPickUpcomingInitialIndex() {
        val c = doc["order"]!!.jsonObject
        val state = FolderState(mails(c), entries(c), zone)
        val trip = state.dayTrip
        val frame = state.frame(TripData(), "", LocalDate.parse("2026-12-22"))
        val codeMap = codes(c)
        val expectedOrder = c["expectedOrder"]!!.jsonArray.map { it.jsonPrimitive.content }
        for (check in c.l("initialIndex")) {
            val today = LocalDate.parse(check.s("today"))
            val deck = BoardingPasses.of(trip, frame, state, codeMap, today)
            assertTrue("visible on $today", deck.visible)
            assertEquals("order on $today", expectedOrder, deck.passes.map { it.value })
            assertEquals("initialIndex on $today", check.i("expect"), deck.initialIndex)
        }
    }

    @Test fun sharpnessDistinguishesCrispTinyAndBlurry() {
        // Tiny image is blurry.
        val tiny = ByteArray(60 * 60) { 255.toByte() }
        assertTrue(TravelCodeSharpness.isBlurry(tiny, 60, 60, TravelCodeFormat.QR))
        assertTrue(TravelCodeSharpness.isBlurry(ByteArray(120 * 30) { 255.toByte() }, 120, 30, TravelCodeFormat.PDF417))
        // Flat low-contrast image is blurry.
        val flat = ByteArray(200 * 200) { 180.toByte() }
        assertTrue(TravelCodeSharpness.isBlurry(flat, 200, 200, TravelCodeFormat.QR))
        // Crisp high-contrast checkerboard (like a real barcode) is sharp.
        val w = 200; val h = 200
        val crisp = ByteArray(w * h) { i ->
            val x = (i % w) / 8; val y = (i / w) / 8
            if ((x + y) % 2 == 0) 0 else 255.toByte()
        }
        assertFalse(TravelCodeSharpness.isBlurry(crisp, w, h, TravelCodeFormat.QR))
    }
}
