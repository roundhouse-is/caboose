package app.caboose.folders

import app.caboose.mail.MailData
import app.caboose.mail.MailFile
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** What a trip is made of besides its bookings: the data in a mail, tickets, passes and calendar events. */
class TripPartsTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun bookingDataIsFoundInBothFormsAndNothingElseIs() {
        val json = """<script type="application/ld+json">[{"@context":"http://schema.org","@type":"Organization","name":"X"},{"@type":"FlightReservation","reservationNumber":"NV8K2P"}]</script>"""
        assertTrue(MailData.of(json).contains("NV8K2P")); assertFalse(MailData.of(json).contains("Organization"))
        val micro = """<div itemscope itemtype="http://schema.org/LodgingReservation"><meta itemprop="checkinTime" content="2027-03-19T15:00"/><meta itemprop="reservationNumber" content="CA-5521"/><div itemprop="reservationFor" itemscope itemtype="http://schema.org/LodgingBusiness"><span itemprop="name">Casa Azulina</span></div></div>"""
        val l = Bookings.of(MailData.of(micro), "").single()
        assertEquals(listOf("CA-5521", "Casa Azulina", "2027-03-19T15:00"), listOf(l.leg.booking, l.leg.name, l.start))
        for (broken in listOf("", "<p>Hello</p>", """<script type="application/ld+json">{"@type":"FlightReservation",</script>""", "<div itemscope", "<script type=\"application/ld+json\">" + "[".repeat(5000)))
            assertEquals(broken.take(40), 0, Bookings.of(MailData.of(broken), "").size)
    }

    private fun file(vararg b: Int) = tmp.newFile().apply { writeBytes(ByteArray(64).also { a -> b.forEachIndexed { i, v -> a[i] = v.toByte() } }) }
    private fun zip(name: String) = tmp.newFile().apply { ZipOutputStream(outputStream()).use { it.putNextEntry(ZipEntry(name)); it.write("{}".toByteArray()); it.closeEntry() } }

    @Test fun theFirstBytesSayWhatATicketIs() {
        assertEquals(FolderFile.PDF, FolderFiles.kind(tmp.newFile().apply { writeText("%PDF-1.4 ticket ticket") }))
        assertEquals("image/jpeg", FolderFiles.kind(file(0xff, 0xd8, 0xff))); assertEquals("image/png", FolderFiles.kind(file(0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a)))
        assertEquals(FolderFile.PASS, FolderFiles.kind(zip("pass.json"))); assertNull(FolderFiles.kind(zip("classes.dex")))
        assertNull(FolderFiles.kind(tmp.newFile().apply { writeText("<html>not a ticket</html>") })); assertNull(FolderFiles.kind(tmp.newFile()))
    }

    @Test fun aLogoIsNoTicket() {
        fun f(name: String, mime: String, inline: Boolean = false, size: Long = 1000) = FolderFiles.wanted(MailFile("2", name, mime, "base64", size, inline))
        assertTrue(f("ticket.pdf", "application/octet-stream")); assertTrue(f("Mara.pkpass", "application/vnd.apple.pkpass", inline = true)); assertTrue(f("pass.png", "image/png"))
        assertFalse(f("logo.png", "image/png", inline = true)); assertFalse(f("invite.ics", "text/calendar")); assertFalse(f("huge.pdf", FolderFile.PDF, size = 900_000_000))
    }

    @Test fun aPassGivesItsWordsAndItsCode() {
        val json = """{"organizationName":"NordVia","description":"pass_title","barcode":{"format":"PKBarcodeFormatQR","message":"M1LINDQVIST","altText":"NV8K2P"},"boardingPass":{"headerFields":[{"label":"gate","value":"B12"}],"primaryFields":[{"label":"Berlin","value":"BER"}],"backFields":[{"label":"Terms","value":"Long"}]}}"""
        val p = Pass.parse(json, mapOf("gate" to "Tor", "pass_title" to "Bordkarte"))!!
        assertEquals(listOf("NordVia", "Bordkarte", "NV8K2P"), listOf(p.from, p.title, p.alt)); assertEquals(listOf("Tor" to "B12", "Berlin" to "BER"), p.fields); assertNotNull(p.code())
        assertNull(Pass.parse("""{"organizationName":"X"}""")!!.code()); assertNull(Pass.parse("not a pass")); assertNull(Pass.of(File(tmp.root, "none")))
    }

    private val zone = ZoneId.of("Europe/Berlin")
    private fun plan(id: Long, start: String, l: Leg) = FolderEntry(id = id, folderId = 1, kind = Leg.KIND, words = l.title(), value = start, quote = "", sourceId = 1, at = 1, plan = l.text)

    @Test fun anEventHasTheClocksOfItsPlaceAndGuessesNone() {
        val flight = Leg(type = Leg.FLIGHT, number = "NV 412", booking = "NV8K2P", from = Spot("Berlin", "BER", zone = "Europe/Berlin"), to = Spot("Lisbon", "LIS", zone = "Europe/Lisbon"), end = "2027-03-19T10:05")
        val stay = Leg(type = Leg.STAY, name = "Casa Azulina", from = Spot("Casa Azulina", address = "Rua das Flores 14"), end = "2027-03-23T11:00")
        val table = Leg(type = "table", name = "Tasca Violeta", from = Spot("Tasca Violeta"))
        val mail = FolderMail(id = 1, folderId = 1, account = "1", box = "all", uid = 1, sender = "a@nordvia.example", senderName = "NordVia", subject = "", at = 1, text = "", place = FolderMail.IN, readAt = 1)
        val all = listOf(plan(1, "2027-03-19T07:20", flight), plan(2, "2027-03-19T15:00", stay), plan(3, "2027-03-20T20:00", table))
        val e = TripEvents.call(FolderState(listOf(mail), all, zone).trip!!.stops)["events"]!!.jsonArray.map { it.jsonObject }
        fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.content
        assertEquals("in the time of Berlin, where it starts", listOf("2027-03-19T07:20", "2027-03-19T11:05", "Europe/Berlin"), listOf(e[0].s("start"), e[0].s("end"), e[0].s("zone")))
        assertEquals(listOf("2027-03-19", "2027-03-23", null), listOf(e[1].s("start"), e[1].s("end"), e[1].s("zone")))
        assertEquals("2027-03-20" to null, e[2].s("start") to e[2].s("zone")); assertTrue(e[2].s("title")!!, e[2].s("title")!!.endsWith("20:00 local time"))
    }

    @Test fun aChatGetsTheWholeBooking() {
        val mail = FolderMail(id = 1, folderId = 1, account = "1", box = "all", uid = 1, sender = "a@casa-azulina.example", senderName = "Casa Azulina", subject = "", at = 1, text = "", place = FolderMail.IN, readAt = 1)
        val stay = Leg(type = Leg.STAY, name = "Casa Azulina", booking = "CA-5521", from = Spot("Casa Azulina", address = "Rua das Flores 14", phone = "+351 210 000 914"), end = "2027-03-23T11:00", people = listOf(Rider("Mara Lindqvist")))
        val p = FolderAsk.page(FolderWhole(Folder(id = 1, name = "Lisbon", createdAt = 1), listOf(mail), listOf(plan(1, "2027-03-19T15:00", stay)), zone), 8_000)
        for (s in listOf("- booking: ", "CA-5521", "Rua das Flores 14", "+351 210 000 914", "Mara Lindqvist")) assertTrue(p, s in p)
        assertFalse("data has no sentence to show", "Sentence: \"\"" in p)
    }

    @Test fun theCardAtTheTailHasTheBookingsThatFit() {
        val mail = FolderMail(id = 1, folderId = 1, account = "1", box = "all", uid = 1, sender = "a@nordvia.example", senderName = "NordVia", subject = "", at = 1, text = "", place = FolderMail.IN, readAt = 1)
        fun card(n: Int, room: Int) = FolderAsk.card(FolderWhole(Folder(id = 1, name = "Lisbon", createdAt = 1), listOf(mail), (1..n).map { i ->
            plan(i.toLong(), "2027-03-%02dT07:20".format(i), Leg(type = Leg.FLIGHT, number = "NV ${400 + i}", from = Spot("Berlin", "BER", zone = "Europe/Berlin"), to = Spot("Lisbon", "LIS", zone = "Europe/Lisbon")))
        }, zone), room)
        card(2, 1_200).let { t -> assertTrue(t, "NV 401" in t && "NV 402" in t && t.indexOf("NV 401") < t.indexOf("NV 402") && "more bookings" !in t && "Next: " !in t) }
        for (room in listOf(600, 1_200)) card(28, room).let { t -> assertTrue("${t.length} $t", t.length <= room && "NV 401" in t && "NV 428" !in t && t.endsWith("[The folder has more bookings]")) }
    }
}
