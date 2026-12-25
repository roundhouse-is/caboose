package app.caboose.agent

import app.caboose.net.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

/** `kept.json` says what stays of a result, `kept-asked.json` what stays of the arguments of a call. The iPhone app runs both too. */
class KeptVectorsTest {
    private fun rows(file: String) = Json.parseToJsonElement(javaClass.getResource("/$file")!!.readText()).jsonArray.map { r -> r.jsonObject.mapValues { it.value.jsonPrimitive.content } }
    private fun tool(r: Map<String, String>) = r.getValue("tool").let { if (it == "server") "bank/inbox" else it }

    @Test fun whatStaysIsTheSameInBothApps() {
        val rows = rows("kept.json"); assertEquals(25, rows.size)
        for (r in rows) {
            assertEquals(r["kept"], KeepRules.result(tool(r), r.getValue("says")))
            val once = KeepRules.result("bank/inbox", r.getValue("says")); assertEquals("twice is once", once, KeepRules.result("bank/inbox", once))
        }
    }
    @Test fun whatWasAskedOfAServerFollowsTheSameRules() {
        val rows = rows("kept-asked.json"); assertEquals(9, rows.size)
        for (r in rows) {
            val k = KeepRules.args(tool(r), r.getValue("asks")); assertEquals(r["kept"], k); assertEquals("twice is once", k, KeepRules.args(tool(r), k))
        }
    }
}
