package app.caboose.ui

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsRowsTest {
    @Test fun settingsRowsFollowTheSharedCases() {
        val doc = Json.parseToJsonElement(javaClass.getResource("/settings-rows.json")!!.readText()).jsonObject
        for (el in doc.getValue("cases").jsonArray) {
            val c = el.jsonObject
            val id = c.getValue("id").jsonPrimitive.content
            val i = c.getValue("input").jsonObject
            fun s(k: String) = i.getValue(k).jsonPrimitive.content
            fun b(k: String) = i.getValue(k).jsonPrimitive.boolean
            val input = SettingsInput(
                platform = s("platform"), hasServer = b("hasServer"), server = s("server"), connectionsNeed = i.getValue("connectionsNeed").jsonPrimitive.int,
                tools = b("tools"), autoMode = b("autoMode"), instructionsSet = b("instructionsSet"), voice = b("voice"), voiceLine = s("voiceLine"),
                look = s("look"), backup = s("backup"), healthFolder = b("healthFolder"), lockState = s("lockState"), skills = b("skills"),
                suggestions = b("suggestions"), browser = b("browser"), bank = b("bank"), replyHelp = b("replyHelp"), calls = b("calls"),
                callsNeed = b("callsNeed"), screenControl = b("screenControl"), python = b("python"), about = b("about"),
                version = i["version"]?.jsonPrimitive?.content.orEmpty(),
            )
            val got = SettingsRows.result(input)
            val exp = c.getValue("expect").jsonObject
            val top = exp.getValue("top").jsonArray.map { it.jsonObject }
            assertEquals("$id: top ids", top.map { it.getValue("id").jsonPrimitive.content }, got.top.map { it.id })
            assertEquals("$id: top titles", top.map { it.getValue("title").jsonPrimitive.content }, got.top.map { it.title })
            assertEquals("$id: top values", top.map { it.getValue("value").jsonPrimitive.content }, got.top.map { it.value })
            assertEquals("$id: top amber", top.map { it.getValue("amber").jsonPrimitive.boolean }, got.top.map { it.amber })
            assertEquals("$id: more rows", exp.getValue("more").jsonArray.map { it.jsonPrimitive.content }, got.more.map { it.title })
            assertEquals("$id: more value", exp.getValue("moreValue").jsonPrimitive.content, got.moreValue)
            assertEquals("$id: more amber", exp.getValue("moreAmber").jsonPrimitive.boolean, got.moreAmber)
        }
    }
}
