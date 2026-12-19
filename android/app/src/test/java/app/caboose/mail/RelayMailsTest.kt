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
}
