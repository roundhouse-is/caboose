package app.caboose.ui

import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Previews of a mail in a list, from the shared cases in `mail-view.json`. */
class ManyWordsTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/mail-view.json")!!.readText()).jsonObject
    private val cases = doc.getValue("previews").jsonObject.getValue("cases").jsonArray.map { it.jsonObject }
    private fun JsonObject.s(k: String) = this.getValue(k).jsonPrimitive.content

    @Test fun cutsAtAWord() {
        for (c in cases) assertEquals(c.s("name"), c.s("preview"), ManyWords.preview(c.s("text")))
        val long = cases.map { ManyWords.preview(it.s("text")) }
        assertTrue(long.all { it.length <= 121 })
        assertTrue("one case is cut", long.any { it.endsWith("…") })
    }

    @Test fun skipsLongWords() {
        val p = ManyWords.preview("See https://rentacar.example/booking/manage?id=4400112233 for it")
        assertEquals("See for it", p)
    }
}
