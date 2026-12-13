package app.caboose.agent

import app.caboose.net.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

/** `web-pages.json` says what the model gets of a long page. The iPhone app runs the same cases. */
class WebPagesVectorsTest {
    @Test fun aLongPageIsShownTheSameWay() {
        val all = Json.parseToJsonElement(javaClass.getResource("/web-pages.json")!!.readText()).jsonObject
        fun JsonObject.s(k: String) = getValue(k).jsonPrimitive.content
        val p = all.getValue("page").jsonObject
        val page = Web.Page(p.s("url"), p.s("title"), p.s("text"), p.getValue("links").jsonArray.map { it.jsonObject }.map { HtmlText.Link(it.s("label"), it.s("url")) }, false)
        val cases = all.getValue("cases").jsonArray.map { it.jsonObject }
        assertEquals(13, cases.size)
        for (c in cases) assertEquals(c.s("shows"), WebPages.show(page, c.s("search"), c.s("parts"), c.getValue("room").jsonPrimitive.int))
    }
}
