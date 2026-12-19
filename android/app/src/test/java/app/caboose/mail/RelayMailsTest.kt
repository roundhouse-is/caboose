package app.caboose.mail

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** The shared cases of mail text in relay-mails.json, read exactly as the iPhone app reads them. */
class RelayMailsTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/relay-mails.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun list(k: String) = doc.getValue(k).jsonArray.map { it.jsonObject }

    @Test fun entitiesAreDecodedAndPaddingIsDropped() {
        for (c in list("entities")) assertEquals(c.s("in"), c.s("out"), MailText.clean(MailText.decodeEntities(c.s("in"))))
    }

    @Test fun aTextPartIsDecodedToo() {
        for (c in list("plain")) assertEquals(c.s("name"), c.s("text"), Mime.parse(c.s("raw").toByteArray()).text)
    }

    @Test fun htmlIsReadAsAPersonSeesIt() {
        for (c in list("html")) assertEquals(c.s("name"), c.s("text"), MailText.htmlToText(c.s("html")))
    }

    @Test fun theRightPartIsPicked() {
        for (c in list("parts")) {
            val p = Mime.parse(c.s("raw").toByteArray())
            assertEquals(c.s("name"), c.s("text"), p.text)
            assertEquals(c.s("name"), c.getValue("links").jsonArray.map { it.jsonPrimitive.content }, p.links)
        }
    }

    @Test fun theNestedRelayMailIsText() {
        val p = Mime.parse(javaClass.getResource("/relay-rentacar-pickup.eml")!!.readBytes())
        assertTrue(p.text, p.text.contains("Your pick-up for booking 4400112233 is in a few days."))
        for (bad in listOf("DOCTYPE", "?xml", ".c1 {", "<", "&zwnj;", "\u200c", "mso")) assertFalse(bad, p.text.contains(bad))
        assertTrue(p.text.length.toString(), p.text.length < 4_000)
    }

    @Test fun aRelayedMailIsFromItsOriginalSender() {
        for (c in list("relayed")) {
            val e = c.getValue("expect").jsonObject
            val j = Forwarded.judge(c.s("sender"), c.s("senderName"), "Subject", 1_000L, "", c.s("resent"))
            assertEquals(c.s("name"), e.s("sender") to e.s("name"), j.sender to j.name)
        }
    }

    @Test fun theRelayWrapperIsTakenOff() {
        for (c in list("unwrap")) assertEquals(c.s("name"), c.s("out"), Forwarded.unwrap(c.s("in")).text)
    }

    @Test fun theRelayedBookingMailsReadAsTheirOriginal() {
        for (c in list("mails")) {
            val p = Mime.parse(javaClass.getResource("/" + c.s("file"))!!.readBytes())
            val (name, from) = Mime.address(p.header("from"))
            val j = Forwarded.judge(from, name, p.header("subject"), Mime.dateMs(p.header("date")), p.text, p.header("resent-from"))
            assertEquals(c.s("file"), listOf(c.s("sender"), c.s("name"), c.s("subject")), listOf(j.sender, j.name, j.subject))
            c.getValue("has").jsonArray.forEach { assertTrue("${c.s("file")} has ${it.jsonPrimitive.content}\n${p.text}", p.text.contains(it.jsonPrimitive.content)) }
            c.getValue("lacks").jsonArray.forEach { assertFalse("${c.s("file")} lacks ${it.jsonPrimitive.content}", p.text.contains(it.jsonPrimitive.content)) }
            assertTrue(p.links.toString(), p.links.none { it.contains(c.s("linksLack")) })
            // What a stranger's relay says is never what the model reads.
            assertFalse(MailText.wrap(MailView("1", j.name, j.subject, "", p.text)).contains("Manage this mask"))
        }
    }
}
