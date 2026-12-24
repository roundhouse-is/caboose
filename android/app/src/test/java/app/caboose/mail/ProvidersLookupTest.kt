package app.caboose.mail

import app.caboose.MockWebServer
import app.caboose.ui.AddressRoute
import app.caboose.ui.MailLogic
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

class ProvidersLookupTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun vectors(): JsonObject {
        val path = listOf("src/test/resources/mail-providers.json", "app/src/test/resources/mail-providers.json")
            .map(::File)
            .first(File::exists)
        return json.parseToJsonElement(path.readText()).jsonObject
    }

    @Test
    fun sharedAddressVectors() {
        val cases = vectors()["addresses"]!!.jsonArray
        assertTrue(cases.isNotEmpty())
        for (item in cases) {
            val o = item.jsonObject
            val address = o["address"]!!.jsonPrimitive.content
            val expectRoute = o["route"]!!.jsonPrimitive.content
            val got = MailLogic.route(address)
            when (expectRoute) {
                "invalid" -> assertEquals(address, AddressRoute.Invalid, got)
                "microsoft" -> assertEquals(address, AddressRoute.Microsoft, got)
                "lookup" -> assertEquals(address, AddressRoute.Other, got)
                "known" -> {
                    assertTrue(address, got is AddressRoute.Known)
                    val p = (got as AddressRoute.Known).provider
                    assertEquals(address, o["provider"]!!.jsonPrimitive.content, p.name)
                    assertEquals(address, o["imap"]!!.jsonPrimitive.content, p.imap)
                    assertEquals(address, o["imap_port"]!!.jsonPrimitive.int, p.imapPort)
                    assertEquals(address, o["smtp"]!!.jsonPrimitive.content, p.smtp)
                    assertEquals(address, o["smtp_port"]!!.jsonPrimitive.int, p.smtpPort)
                    assertEquals(address, o["starttls"]!!.jsonPrimitive.boolean, p.starttls)
                }
                "unsupported" -> {
                    assertTrue(address, got is AddressRoute.Unsupported)
                    val u = (got as AddressRoute.Unsupported).service
                    assertEquals(address, o["provider"]!!.jsonPrimitive.content, u.name)
                    val needle = o["reason_contains"]!!.jsonPrimitive.content
                    assertTrue("$address: ${u.reason}", u.reason.contains(needle, ignoreCase = true))
                }
                else -> fail("Unknown expected route: $expectRoute")
            }
        }
    }

    @Test
    fun sharedLookupVectors() {
        val cases = vectors()["lookups"]!!.jsonArray
        assertTrue(cases.isNotEmpty())
        for ((idx, item) in cases.withIndex()) {
            val o = item.jsonObject
            val domain = o["domain"]!!.jsonPrimitive.content
            val mx = o["mx"]!!.jsonArray.map { it.jsonPrimitive.content }
            val srvImap = o["srv_imap"]!!.jsonArray.map { SrvRecord(it.jsonObject["host"]!!.jsonPrimitive.content, it.jsonObject["port"]!!.jsonPrimitive.int) }
            val srvSmtps = o["srv_submissions"]!!.jsonArray.map { SrvRecord(it.jsonObject["host"]!!.jsonPrimitive.content, it.jsonObject["port"]!!.jsonPrimitive.int) }
            val srvSmtp = o["srv_submission"]!!.jsonArray.map { SrvRecord(it.jsonObject["host"]!!.jsonPrimitive.content, it.jsonObject["port"]!!.jsonPrimitive.int) }
            val xml = o["autoconfig_xml"]?.jsonPrimitive?.contentOrNull
            val got = MailLookup.resolve(domain, mx, srvImap, srvSmtps, srvSmtp, xml)
            when (val expectRoute = o["route"]!!.jsonPrimitive.content) {
                "microsoft" -> assertTrue("case $idx", got is LookupResult.Microsoft)
                "known" -> {
                    assertTrue("case $idx", got is LookupResult.Known)
                    val p = (got as LookupResult.Known).provider
                    assertEquals("case $idx", o["provider"]!!.jsonPrimitive.content, p.name)
                    assertEquals("case $idx", o["imap"]!!.jsonPrimitive.content, p.imap)
                    assertEquals("case $idx", o["imap_port"]!!.jsonPrimitive.int, p.imapPort)
                    assertEquals("case $idx", o["smtp"]!!.jsonPrimitive.content, p.smtp)
                    assertEquals("case $idx", o["smtp_port"]!!.jsonPrimitive.int, p.smtpPort)
                    assertEquals("case $idx", o["starttls"]!!.jsonPrimitive.boolean, p.starttls)
                }
                "unsupported" -> {
                    assertTrue("case $idx", got is LookupResult.Unsupported)
                    val u = (got as LookupResult.Unsupported).service
                    assertEquals("case $idx", o["provider"]!!.jsonPrimitive.content, u.name)
                    assertTrue("case $idx", u.reason.contains(o["reason_contains"]!!.jsonPrimitive.content, ignoreCase = true))
                }
                "other" -> {
                    assertTrue("case $idx", got is LookupResult.Other)
                    val p = (got as LookupResult.Other).provider
                    assertEquals("case $idx", o["imap"]!!.jsonPrimitive.content, p.imap)
                    assertEquals("case $idx", o["imap_port"]!!.jsonPrimitive.int, p.imapPort)
                    assertEquals("case $idx", o["smtp"]!!.jsonPrimitive.content, p.smtp)
                    assertEquals("case $idx", o["smtp_port"]!!.jsonPrimitive.int, p.smtpPort)
                    assertEquals("case $idx", o["starttls"]!!.jsonPrimitive.boolean, p.starttls)
                }
                else -> fail("Unknown expected route: $expectRoute")
            }
        }
    }

    @Test
    fun aHostThatOnlyTheDomainNamedIsAskedAbout() {
        val all = json.parseToJsonElement(javaClass.getResource("/mail-host-ask.json")!!.readText()).jsonObject
        fun JsonObject.text(k: String) = getValue(k).jsonPrimitive.content
        fun JsonObject.texts(k: String) = getValue(k).jsonArray.map { it.jsonPrimitive.content }
        for (v in all["named"]!!.jsonArray.map { it.jsonObject })
            assertEquals(v.text("name"), v.texts("named"), MailAsk.named(Provider("Other", v.text("imap"), v.text("smtp"), 465, false, emptySet()), v.text("domain")))
        for (v in all["ask"]!!.jsonArray.map { it.jsonObject })
            assertEquals(v.text("name"), v.texts("hosts"), MailAsk.of("alex@studio.example", v.texts("use"), v.texts("named"), v.texts("agreed"))?.hosts.orEmpty())
        val one = MailAsk("alex@studio.example", listOf("mail.host.example"))
        assertEquals("Send your mail password to mail.host.example?", one.title)
        assertEquals("studio.example names this server for its mail. Caboose does not know it, so this may be another company. To read and send mail there, Caboose has to send it the password of alex@studio.example.", one.line)
        val two = MailAsk("alex@studio.example", listOf("mail.host.example", "out.host.example"))
        assertEquals("Send your mail password to mail.host.example and out.host.example?", two.title)
        assertEquals("studio.example names these servers for its mail. Caboose does not know them, so this may be another company. To read and send mail there, Caboose has to send them the password of alex@studio.example.", two.line)
    }

    @Test
    fun kagiMailUsesAppPasswordAndEncryptedPorts() {
        val k = Providers.kagi
        assertEquals("Kagi Mail", k.name)
        assertEquals("mail.kagimail.com", k.imap)
        assertEquals(993, k.imapPort)
        assertEquals("mail.kagimail.com", k.smtp)
        assertEquals(465, k.smtpPort)
        assertFalse(k.starttls)
        assertTrue(k.page.startsWith("https://"))
    }

    @Test
    fun dnsWireParserHandlesMxAndSrvWithCompressionAndRejectsLoops() {
        // Build DNS packet with 1 question (work.example) and 2 MX answers (pref 20 -> mx2.example, pref 10 -> mx1.work.example via compression pointer)
        val qNameOffset = 12
        val mxPacket = buildDnsPacket(qName = "work.example", qType = 15) { out, nameOffset ->
            // Answer 1: pointer to qName, type MX(15), class IN(1), ttl 60, rdlen, pref 20, "mx2.example"
            writePointer(out, nameOffset); writeU16(out, 15); writeU16(out, 1); writeU32(out, 60)
            val rdata1 = encodeName("mx2.example")
            writeU16(out, 2 + rdata1.size); writeU16(out, 20); out.write(rdata1)
            // Answer 2: pointer to qName, type MX(15), class IN(1), ttl 60, rdlen, pref 10, "mx1" + pointer to qName
            writePointer(out, nameOffset); writeU16(out, 15); writeU16(out, 1); writeU32(out, 60)
            val label = byteArrayOf(3) + "mx1".toByteArray()
            writeU16(out, 2 + label.size + 2); writeU16(out, 10); out.write(label); writePointer(out, qNameOffset)
        }
        assertEquals(listOf("mx1.work.example", "mx2.example"), MailLookup.parseDnsMx(mxPacket))

        // SRV packet with priority 10 -> mail.host.example:993 and priority 0 -> "." (unavailable)
        val srvPacket = buildDnsPacket(qName = "_imaps._tcp.host.example", qType = 33) { out, nameOffset ->
            writePointer(out, nameOffset); writeU16(out, 33); writeU16(out, 1); writeU32(out, 60)
            writeU16(out, 7); writeU16(out, 0); writeU16(out, 0); writeU16(out, 993); out.write(0)
            writePointer(out, nameOffset); writeU16(out, 33); writeU16(out, 1); writeU32(out, 60)
            val target = encodeName("mail.host.example")
            writeU16(out, 6 + target.size); writeU16(out, 10); writeU16(out, 5); writeU16(out, 1993); out.write(target)
        }
        assertEquals(listOf(SrvRecord("mail.host.example", 1993)), MailLookup.parseDnsSrv(srvPacket))

        // Self-referencing compression pointer must not hang or throw
        val loopPacket = byteArrayOf(
            0, 1, 0x81.toByte(), 0x80.toByte(), 0, 0, 0, 1, 0, 0, 0, 0,
            0xC0.toByte(), 12, 0, 15, 0, 1, 0, 0, 0, 60, 0, 4, 0, 10, 0xC0.toByte(), 12,
        )
        assertTrue(MailLookup.parseDnsMx(loopPacket).isEmpty())
    }

    @Test
    fun autoconfigFetchUsesHttpsOnlyAndFallsBackBetweenUrls() = runBlocking {
        MockWebServer().use { server ->
            val validXml = """
                <clientConfig version="1.1">
                  <emailProvider id="example.test">
                    <incomingServer type="imap"><hostname>imap.cfg.test</hostname><port>993</port><socketType>SSL</socketType></incomingServer>
                    <outgoingServer type="smtp"><hostname>smtp.cfg.test</hostname><port>587</port><socketType>STARTTLS</socketType></outgoingServer>
                  </emailProvider>
                </clientConfig>
            """.trimIndent()
            server.enqueue(MockResponse().setResponseCode(404))
            server.enqueue(MockResponse().setResponseCode(200).setBody(validXml))

            val fetched = MailLookup.fetchAutoconfig(
                domain = "example.test",
                urls = listOf(server.url("/first.xml").toString(), server.url("/second.xml").toString()),
                allowLocalHttp = true,
            )
            assertNotNull(fetched)
            val parsed = MailLookup.parseAutoconfigXml(fetched!!)!!
            assertEquals("imap.cfg.test", parsed.imapHost)
            assertEquals(993, parsed.imapPort)
            assertEquals("smtp.cfg.test", parsed.smtpHost)
            assertEquals(587, parsed.smtpPort)
            assertTrue(parsed.smtpStarttls)

            // Non-https URLs are refused when allowLocalHttp is false
            assertNull(MailLookup.fetchAutoconfig("example.test", urls = listOf(server.url("/first.xml").toString()), allowLocalHttp = false))
        }
    }

    private fun buildDnsPacket(qName: String, qType: Int, writeAnswers: (ByteArrayOutputStream, Int) -> Unit): ByteArray {
        val out = ByteArrayOutputStream()
        writeU16(out, 0x1234); writeU16(out, 0x8180); writeU16(out, 1); writeU16(out, 2); writeU16(out, 0); writeU16(out, 0)
        val qOffset = out.size()
        out.write(encodeName(qName))
        writeU16(out, qType); writeU16(out, 1)
        writeAnswers(out, qOffset)
        return out.toByteArray()
    }

    private fun encodeName(name: String): ByteArray {
        val out = ByteArrayOutputStream()
        for (part in name.split('.').filter { it.isNotEmpty() }) {
            val b = part.toByteArray(Charsets.UTF_8)
            out.write(b.size); out.write(b)
        }
        out.write(0)
        return out.toByteArray()
    }

    private fun writeU16(out: ByteArrayOutputStream, v: Int) { out.write((v ushr 8) and 0xFF); out.write(v and 0xFF) }
    private fun writeU32(out: ByteArrayOutputStream, v: Int) { writeU16(out, (v ushr 16) and 0xFFFF); writeU16(out, v and 0xFFFF) }
    private fun writePointer(out: ByteArrayOutputStream, offset: Int) { writeU16(out, 0xC000 or offset) }
}
