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
}
