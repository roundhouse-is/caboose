package app.caboose.mail

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class MimeTest {
    private fun raw(s: String) = s.replace("\n", "\r\n").toByteArray(Charsets.ISO_8859_1)

    @Test fun plainMessage() {
        val p = Mime.parse(raw("From: =?UTF-8?B?RGFuYQ==?= <dana@work.example>\nSubject: =?UTF-8?Q?Caf=C3=A9_menu?=\nContent-Type: text/plain; charset=utf-8\n\nHello there\n"))
        assertEquals("Hello there", p.text)
        assertEquals("Café menu", p.header("subject"))
        assertEquals("Dana" to "dana@work.example", Mime.firstAddress(p.header("from")))
    }

    @Test fun multipartPrefersPlainAndListsAttachments() {
        val b64 = Base64.getEncoder().encodeToString("PDFDATA".toByteArray())
        val p = Mime.parse(raw("Subject: x\nContent-Type: multipart/mixed; boundary=\"B1\"\n\n--B1\nContent-Type: multipart/alternative; boundary=B2\n\n--B2\nContent-Type: text/plain; charset=utf-8\nContent-Transfer-Encoding: quoted-printable\n\nSee caf=C3=A9 and https://council.example/bill\n--B2\nContent-Type: text/html\n\n<p>See <a href=\"https://council.example/bill\">bill</a></p>\n--B2--\n--B1\nContent-Type: application/pdf; name=\"bill.pdf\"\nContent-Disposition: attachment; filename=\"bill.pdf\"\nContent-Transfer-Encoding: base64\n\n$b64\n--B1--\n"))
        assertTrue(p.text.contains("See café"))
        assertEquals(listOf(Attachment("bill.pdf", 7)), p.attachments)
        assertTrue(p.links.contains("https://council.example/bill"))
    }

    @Test fun htmlOnlyBecomesVisibleText() {
        val p = Mime.parse(raw("Content-Type: text/html; charset=utf-8\n\n<html><body><p>Hi</p><p style=\"display:none\">hidden</p></body></html>"))
        assertEquals("Hi", p.text)
    }

    @Test fun cutMessageStillParses() {
        val p = Mime.parse(raw("Content-Type: multipart/mixed; boundary=B\n\n--B\nContent-Type: text/plain\n\nfirst part only"))
        assertEquals("first part only", p.text)
    }

    @Test fun listsOfAddressesSplitOutsideQuotes() {
        assertEquals(2, Mime.splitList("\"Doe, Jo\" <jo@x.example>, b@y.example").size)
    }

    /** Some shops write UTF-8 into a header as it is. */
    @Test fun aHeaderWithLettersAsTheyAreIsRead() {
        for (w in WORDS) {
            val h = MailParse.full(Fetched(1, "", 0, "From: $w <shop@example.org>\r\nSubject: Rechnung für $w\r\n\r\nx".toByteArray())).header
            assertEquals("Rechnung für $w", h.subject); assertEquals(w to "shop@example.org", h.fromName to h.from)
        }
        val old = Mime.parse(raw("Subject: Grüße\n\nx"))
        assertEquals("an old sender with one byte for each letter", "Grüße", old.header("subject"))
        assertEquals("Müller Grüße", Mime.decodeWords("Müller =?UTF-8?Q?Gr=C3=BC=C3=9Fe?="))
    }

    /** The family name first, with an umlaut: the comma is inside the encoded word. */
    @Test fun aCommaInAnEncodedNameIsPartOfTheName() {
        fun full(from: String) = MailParse.full(Fetched(1, "", 0, raw("From: $from\nTo: =?UTF-8?Q?M=C3=BCller=2C_Anna?= <anna@example.org>, b@y.example\nSubject: x\n\nx")))
        fun of(from: String) = full(from).header
        val anna = full("=?UTF-8?Q?M=C3=BCller=2C_Anna?= <Anna@example.org>"); val h = anna.header
        assertEquals("Müller, Anna" to "anna@example.org", h.fromName to h.from); assertEquals("example.org", h.domain)
        assertEquals(listOf("\"Müller, Anna\" <anna@example.org>", "b@y.example"), Mime.splitList(anna.to))
        assertEquals("the mark in quotes, as some programs write it", "Müller, Anna" to "anna@example.org", of("\"=?UTF-8?Q?M=C3=BCller=2C_Anna?=\" <anna@example.org>").let { it.fromName to it.from })
        assertEquals("Miller, Anna" to "anna@example.org", of("\"Miller, Anna\" <anna@example.org>").let { it.fromName to it.from })
        assertEquals("a name cannot pass for the address", "real@example.org", of("=?UTF-8?Q?Boss_=3Cboss=40work.example=3E=2C?= <real@example.org>").from)
    }

    @Test fun rfc1123Dates() {
        assertEquals(1_796_983_200_000L, Mime.dateMs("Fri, 11 Dec 2026 10:00:00 +0000"))
        assertEquals(0L, Mime.dateMs("not a date"))
    }
}

class ImapTest {
    private val msg = "From: Dana <dana@work.example>\r\nSubject: Hi\r\nContent-Type: text/plain\r\n\r\nBody text\r\n"

    @Test fun loginExamineSearchFetch() {
        val script = "* OK ready\r\nA1 OK done\r\n* 5 EXISTS\r\n* OK [UIDVALIDITY 99] x\r\n* OK [UIDNEXT 120] y\r\nA2 OK [READ-ONLY] done\r\n" +
            "* SEARCH 101 105\r\nA3 OK done\r\n" +
            "* 2 FETCH (UID 105 FLAGS (\\Seen) INTERNALDATE \"11-Dec-2026 10:00:00 +0000\" BODY[]<0> {${msg.length}}\r\n$msg)\r\nA4 OK done\r\n"
        val w = ScriptedWire(script)
        val c = ImapClient(w)
        c.greeting(); c.login("me@example.test", "p\"w\\d")
        val box = c.examine()
        assertEquals(Mailbox(5, 99, 120), box)
        assertEquals(listOf(101L, 105L), c.search("ALL"))
        val f = c.fetch(listOf(105), "", "<0.1000>").single()
        assertEquals(105L, f.uid); assertEquals("\\Seen", f.flags)
        assertEquals(1_796_983_200_000L, f.internalMs)
        assertEquals(msg, String(f.data, Charsets.ISO_8859_1))
        val sent = w.text
        assertTrue(sent.contains("A1 LOGIN \"me@example.test\" \"p\\\"w\\\\d\""))
        assertTrue(sent.contains("A2 EXAMINE \"INBOX\""))
        assertTrue("reads must not change flags", sent.contains("BODY.PEEK[]<0.1000>") && !sent.contains("BODY[]<") && !sent.contains("STORE"))
    }

    @Test fun refusedLoginIsAFault() {
        val c = ImapClient(ScriptedWire("A1 NO [AUTHENTICATIONFAILED] Invalid credentials\r\n"))
        val e = assertThrows(MailException::class.java) { c.login("a@b.example", "x") }
        assertEquals(Fault.PasswordRefused, e.fault)
        assertFalse(e.message!!.contains("b.example"))
    }

    @Test fun appPasswordRequiredIsItsOwnFault() {
        val c = ImapClient(ScriptedWire("A1 NO [ALERT] Application-specific password required\r\n"))
        assertEquals(Fault.NeedsAppPassword, assertThrows(MailException::class.java) { c.login("a@b.example", "x") }.fault)
    }

    @Test fun throttleIsSlow() {
        assertEquals(Fault.Slow, Faults.refusal("[LIMIT] Too many simultaneous connections").fault)
    }

    @Test fun loginRejectsLineBreaks() {
        val c = ImapClient(ScriptedWire(""))
        assertThrows(MailException::class.java) { c.login("a@b.example", "x\r\nA9 DELETE INBOX") }
    }

    @Test fun searchArgumentsCannotAddCommands() {
        val q = ImapSearch.build(from = "x\" ALL\r\nA2 EXPUNGE", subject = "a\\b")
        assertFalse(q.contains("\n") || q.contains("\r"))
        assertTrue(q.contains("FROM \"x\\\" ALL  A2 EXPUNGE\""))
        assertTrue(q.contains("SUBJECT \"a\\\\b\""))
    }

    @Test fun searchFilters() {
        assertEquals("FROM \"dana\" SINCE 01-Dec-2026 UNSEEN", ImapSearch.build(from = "dana", after = "2026-12-01", unread = true))
        assertEquals("ALL", ImapSearch.build())
        assertThrows(java.time.format.DateTimeParseException::class.java) { ImapSearch.build(after = "yesterday") }
    }

    @Test fun appendDraftWaitsForContinuation() {
        val w = ScriptedWire("+ go\r\nA1 OK done\r\n")
        ImapClient(w).append("Drafts", "Subject: x\r\n\r\nhi".toByteArray())
        assertTrue(w.text.startsWith("A1 APPEND \"Drafts\" (\\Draft) {16}\r\nSubject: x"))
    }

    @Test fun xoauth2Shape() {
        assertEquals("user=a@b.example\u0001auth=Bearer tok\u0001\u0001", String(Base64.getDecoder().decode(ImapClient.xoauth2("a@b.example", "tok"))))
    }

    @Test fun certificateTroubleIsAFaultWithNoBypass() {
        assertEquals(Fault.Cert, Faults.classify(javax.net.ssl.SSLHandshakeException("PKIX path building failed")).fault)
        assertEquals(Fault.Cert, Faults.classify(java.io.IOException("x", java.security.cert.CertificateException("self signed"))).fault)
        assertEquals(Fault.Offline, Faults.classify(java.net.UnknownHostException("imap.example")).fault)
    }

    private fun <T> withoutNetwork(block: () -> T): T { val system = Faults.online; Faults.online = { false }; return try { block() } finally { Faults.online = system } }

    /** `mail-offline-words.json`: what a tool tells the model when mail could not be reached. The iPhone runs the same cases. Red while a line that ended was told as no network. */
    @Test fun aServerThatDidNotAnswerIsNotAPhoneWithoutANetwork() {
        val v = Json.parseToJsonElement(javaClass.getResource("/mail-offline-words.json")!!.readText()).jsonObject
        val answer = v.getValue("did_not_answer").jsonPrimitive.content; val none = v.getValue("no_network").jsonPrimitive.content
        for (e in listOf(java.net.UnknownHostException("imap.example"), java.net.SocketTimeoutException("x"), java.net.ConnectException("x"), java.io.EOFException("Closed"))) {
            assertEquals("a test without a phone has a network", answer, Faults.classify(e).message)
            assertEquals(none, withoutNetwork { Faults.classify(e) }.also { assertEquals(Fault.Offline, it.fault) }.message)
        }
        assertEquals("another fault keeps its words", Faults.classify(java.io.IOException("x")).message, withoutNetwork { Faults.classify(java.io.IOException("x")) }.message)
        assertTrue("the rules are for the row of the mailbox", "Rules" !in answer && "No connection" !in answer)
    }

    /** Red while setting up a mailbox still said "No connection. Nothing was saved." for a silent mail server. */
    @Test fun settingUpAMailboxTellsASilentServerFromNoNetwork() {
        val v = Json.parseToJsonElement(javaClass.getResource("/mail-offline-words.json")!!.readText()).jsonObject
        val answer = v.getValue("did_not_answer").jsonPrimitive.content; val none = v.getValue("no_network").jsonPrimitive.content
        val offline = Faults.classify(java.net.UnknownHostException("imap.example"))
        val online = Faults.setupFault(offline)
        assertEquals("$answer Nothing was saved.", online)
        assertTrue("No connection" !in online)
        assertEquals("$none Nothing was saved.", withoutNetwork { Faults.setupFault(Faults.classify(java.net.ConnectException("x"))) })
        val refused = MailException(Fault.PasswordRefused, "The mail server refused the password.")
        assertEquals(refused.message, Faults.setupFault(refused))
    }

    private val home = Json.parseToJsonElement(javaClass.getResource("/home-certs.json")!!.readText()).jsonObject

    /** `home-certs.json`: whose certificates can be trusted by hand. The iPhone runs the same cases. */
    @Test fun onlyAServerAtHomeMayBeTrustedByHand() {
        for ((k, near) in listOf("near" to true, "far" to false)) for (h in home.getValue(k).jsonArray.map { it.jsonPrimitive.content }) assertEquals("'$h'", near, HomeMail.near(h))
    }

    /** A TLS server with one of the two certificates of `home-certs.json`. */
    private fun server(which: String): Pair<java.net.ServerSocket, String> {
        val c = home.getValue(which).jsonObject; val word = home.getValue("open").jsonPrimitive.content.toCharArray()
        val store = java.security.KeyStore.getInstance("PKCS12").apply { load(java.io.ByteArrayInputStream(Base64.getDecoder().decode(c.getValue("file").jsonPrimitive.content)), word) }
        val keys = javax.net.ssl.KeyManagerFactory.getInstance(javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, word) }
        val srv = javax.net.ssl.SSLContext.getInstance("TLS").apply { init(keys.keyManagers, null, null) }.serverSocketFactory.createServerSocket(0)
        Thread { while (!srv.isClosed) runCatching { srv.accept().use { it.soTimeout = 10_000; it.getOutputStream().write("* OK hi\r\n".toByteArray()); it.getInputStream().readAllBytes() } } }.apply { isDaemon = true }.start()
        return srv to c.getValue("print").jsonPrimitive.content
    }

    /** Red while every certificate that the phone does not know was refused for good. */
    @Test fun aCertificateOfAServerAtHomeIsTrustedOnceAndExactly() {
        val (srv, print) = server("first"); val port = srv.localPort
        fun fault(certs: Map<String, String>, host: String = "localhost") = assertThrows(MailException::class.java) { Transport.tls(host, port, certs) }
        val first = fault(emptyMap()); assertEquals(Fault.Cert, first.fault)
        assertEquals(OwnCert("localhost:$port", print, "mail.lan"), first.cert)
        Transport.tls("localhost", port, mapOf("localhost:$port" to print)).use { assertEquals("* OK hi", it.readLine()) }
        Transport.tls("localhost", port, mapOf("localhost:1" to print)).use { assertEquals("the same one at another port of the host", "* OK hi", it.readLine()) }
        assertNotNull("trusted for another host", fault(mapOf("nas:$port" to print)).cert)
        val (other, new) = server("second"); val at = "localhost:${other.localPort}"
        val changed = assertThrows(MailException::class.java) { Transport.tls("localhost", other.localPort, mapOf(at to print)) }
        assertEquals(OwnCert(at, new, "mail.lan", changed = true), changed.cert)
        srv.close(); other.close()
    }

    /** The answer survives, and the mailbox waits for it until then. */
    @Test fun aTrustedCertificateIsKeptWithTheMailbox() {
        val core = MailAccounts(MapKv(), MapKv(), PlainBox()).save(MailAccount(address = "me@mail.lan", imapHost = "mail.lan", smtpHost = "mail.lan"), "", 1L)
        val c = OwnCert("mail.lan:993", "AA:BB")
        core.fault(MailException(Fault.Cert, HomeMail.ASK, c)); assertEquals(c, core.store.value.cert)
        core.trust(c); assertEquals(mapOf("mail.lan:993" to "AA:BB"), core.auth.get()!!.certs)
        core.fault(MailException(Fault.Offline, "x")); assertNull(core.store.value.cert)
    }

    @Test fun tlsToAServerThatSpeaksNoTlsFails() {
        val srv = java.net.ServerSocket(0)
        val t = Thread { while (!srv.isClosed) runCatching { srv.accept().use { it.soTimeout = 10_000; it.getOutputStream().write("not tls\r\n".toByteArray()); it.getInputStream().readAllBytes() } } }.apply { start() }
        val e = assertThrows(MailException::class.java) { Transport.tls("localhost", srv.localPort) }
        assertNotEquals(Fault.Other, e.fault)
        srv.close(); t.join()
    }
}

class SmtpTest {
    @Test fun sendsWithAuthPlainAndDotStuffing() {
        val script = "220 hi\r\n250-hello\r\n250 AUTH PLAIN LOGIN\r\n235 ok\r\n250 ok\r\n250 ok\r\n354 go\r\n250 queued\r\n221 bye\r\n"
        val w = ScriptedWire(script)
        val raw = MailBuilder.build("me@example.test", listOf("dana@work.example"), "Invoice 118", "Hi\n.dot line\nbye", "<id@example.test>", 1_796_983_200_000L)
        SmtpClient(w).send("localhost", "me@example.test", "secret pw", "me@example.test", listOf("dana@work.example"), raw)
        val sent = w.text
        assertTrue(sent.contains("AUTH PLAIN " + Base64.getEncoder().encodeToString("\u0000me@example.test\u0000secret pw".toByteArray())))
        assertTrue(sent.contains("MAIL FROM:<me@example.test>")); assertTrue(sent.contains("RCPT TO:<dana@work.example>"))
        assertTrue(sent.contains("\r\n.\r\nQUIT"))
    }

    @Test fun dotStuffing() {
        val s = String(SmtpClient.dotStuff(".a\r\n.b\r\nc\r\n".toByteArray()))
        assertEquals("..a\r\n..b\r\nc\r\n.\r\n", s)
    }

    @Test fun refusedPasswordIsAFault() {
        val w = ScriptedWire("220 hi\r\n250 hello\r\n535 5.7.8 Username and Password not accepted\r\n")
        val e = assertThrows(MailException::class.java) { SmtpClient(w).send("localhost", "a", "b", "a@x.example", listOf("b@x.example"), ByteArray(0)) }
        assertEquals(Fault.PasswordRefused, e.fault)
    }

    @Test fun startTlsIsRequiredBeforeAuth() {
        val first = ScriptedWire("220 hi\r\n250 hello\r\n220 ready\r\n")
        val second = ScriptedWire("250-hello\r\n250 AUTH PLAIN\r\n235 ok\r\n250 ok\r\n250 ok\r\n354 go\r\n250 queued\r\n221 bye\r\n")
        SmtpClient(first) { second }.send("localhost", "u", "p", "u@x.example", listOf("v@x.example"), "Subject: x\r\n\r\nhi".toByteArray())
        assertTrue(first.text.contains("STARTTLS")); assertFalse(first.text.contains("AUTH"))
        assertTrue(second.text.contains("AUTH PLAIN"))
    }

    /** The server may have taken it, and a second one would be a second mail to the same person. */
    @Test fun aMailWithoutAnAnswerIsInDoubtAndARefusalIsNot() {
        fun sent(after: String, before: String = "354 go\r\n") = runCatching {
            SmtpClient(ScriptedWire("220 hi\r\n250 AUTH PLAIN\r\n235 ok\r\n250 ok\r\n250 ok\r\n$before$after")).send("localhost", "a", "b", "a@x.example", listOf("b@x.example"), "Subject: x\r\n\r\nhi".toByteArray())
        }.exceptionOrNull()?.let { Faults.classify(it) }
        for (cut in listOf("", "250-ok\r\n", "what\r\n")) assertEquals(Fault.Unsure, sent(cut)!!.fault)
        assertTrue(sent("")!!.message!!.contains("may have gone out"))
        assertEquals(Fault.Slow, sent("451 try later\r\n")!!.fault)
        assertEquals("The mail server refused the message (554).", sent("554 no\r\n")!!.message)
        assertNull(sent("250 queued\r\n"))
        assertEquals("nothing was sent yet", Fault.Offline, sent("", before = "")!!.fault)
        assertTrue("it says nothing about the password", MailState.of(Fault.Unsure).hasCredentials)
    }
    @Test fun recipientsAreChecked() {
        assertEquals(50, MailBuilder.recipients((1..50).joinToString(",") { "u$it@x.example" }).size)
        assertEquals(listOf("a@x.example", "b@y.example"), MailBuilder.recipients("a@x.example, b@y.example"))
        assertThrows(MailException::class.java) { MailBuilder.recipients("a@x.example>\r\nBcc: z@z.example") }
        assertThrows(MailException::class.java) { MailBuilder.recipients((1..51).joinToString(",") { "u$it@x.example" }) }
        assertThrows(MailException::class.java) { MailBuilder.recipients("") }
    }

    @Test fun headersCannotBeInjectedThroughTheSubject() {
        val raw = String(MailBuilder.build("me@example.test", listOf("a@x.example"), "Hi\r\nBcc: evil@x.example", "body", "<i@x>", 0L), Charsets.ISO_8859_1)
        assertFalse(raw.contains("\r\nBcc:"))
    }

    @Test fun nonAsciiSubjectIsEncodedAndBodyIsUtf8() {
        val raw = String(MailBuilder.build("me@example.test", listOf("a@x.example"), "Café", "naïve", "<i@x>", 0L), Charsets.ISO_8859_1)
        assertTrue(raw.contains("Subject: =?UTF-8?B?"))
        assertTrue(raw.all { it.code < 128 })
    }

    @Test fun bodyLimit() {
        assertThrows(MailException::class.java) { MailBuilder.build("me@example.test", listOf("a@x.example"), "s", "x".repeat(20_001), "<i@x>", 0L) }
    }

    /** RFC 5322 allows 998 characters in a line. */
    @Test fun fiftyRecipientsAreFolded() {
        val to = (1..50).map { "a-longer-name-$it@club.example" }
        val raw = String(MailBuilder.build("me@example.test", to, "Tea", "body", "<i@x>", 0L), Charsets.ISO_8859_1)
        val head = raw.substringBefore("\r\nSubject: ").substringAfter("\r\nTo: ")
        assertTrue(raw.split("\r\n").maxOf { it.length } <= 78); assertTrue(head.split("\r\n").drop(1).all { it.startsWith(" ") })
        assertEquals(to, head.replace("\r\n", "").split(", "))
    }

    @Test fun mailtoIsEncoded() {
        val u = MailBuilder.mailto(listOf("a@x.example"), "Hi there", "line1\nline2 & more")
        assertEquals("mailto:a@x.example?subject=Hi%20there&body=line1%0Aline2%20%26%20more", u)
    }
}
