package app.caboose.mail

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

/** The mailbox names in mail-reading.json, shared with the iPhone app. */
class MailNameTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/mail-reading.json")!!.readText()).jsonObject

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun box(o: JsonObject) = MailName.Box(o.s("address"), o.s("provider"))

    @Test fun namesFollowTheSharedCases() {
        for (c in doc.getValue("names").jsonArray.map { it.jsonObject }) {
            val all = c.getValue("all").jsonArray.map { box(it.jsonObject) }
            assertEquals("${c.s("address")} ${c.s("provider")}", c.s("expect"), MailName.of(box(c), all))
        }
    }
}
