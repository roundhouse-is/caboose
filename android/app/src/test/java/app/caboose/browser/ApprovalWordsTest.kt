package app.caboose.browser

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks plain-words browser approval cards against the shared `browser-approvals.json` vectors and secret redaction. */
class ApprovalWordsTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/browser-approvals.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = getValue(k).jsonPrimitive.content

    private fun actOf(name: String): Act = when (name) {
        "send" -> Act.Send
        "buy" -> Act.Buy
        "post" -> Act.Post
        "delete" -> Act.Delete
        "submit" -> Act.Submit
        "unsure" -> Act.Unsure
        else -> error("Unknown act: $name")
    }

    @Test fun sharedVectorsMatchOnAndroid() {
        val cases = all.getValue("cases").jsonArray.map { it.jsonObject }
        assertTrue(cases.isNotEmpty())
        for (c in cases) {
            val name = c.s("name")
            val fields = c.getValue("fields").jsonArray.map { it.jsonObject }.map { f ->
                FormField(
                    label = f.s("label"),
                    value = f.s("value"),
                    type = f.s("type"),
                    name = f.s("name"),
                    ac = f.s("ac"),
                    secret = f.getValue("secret").jsonPrimitive.boolean,
                )
            }
            val card = ApprovalWords.card(
                act = actOf(c.s("act")),
                host = c.s("host"),
                buttonLabel = c.s("button"),
                form = c.getValue("form").jsonPrimitive.boolean,
                fields = fields,
                formText = c.s("formText"),
            )
            val exp = c.getValue("expect").jsonObject
            assertEquals(name, exp.s("title"), card.title)
            assertEquals(name, exp.s("host"), card.host)
            assertEquals(name, exp.getValue("lines").jsonArray.map { it.jsonPrimitive.content }, card.lines)
            assertEquals(name, exp.s("consequence"), card.consequence)
            assertEquals(name, exp.s("head"), card.head)
            val full = (listOf(card.title, card.host) + card.lines + card.consequence + card.summary()).joinToString("\n")
            for (bad in c.getValue("forbid").jsonArray.map { it.jsonPrimitive.content }) {
                assertFalse("$name leaked forbidden text '$bad' in:\n$full", bad in full)
            }
        }
    }

    @Test fun parsedElementBlanksPasswordCodeAndCardValuesBeforeCardFormatting() {
        val raw = """
            {
              "i": 3,
              "tag": "button",
              "type": "submit",
              "text": "Send message",
              "name": "",
              "href": "",
              "form": "/send",
              "formText": "Note\nPassword\nCode\nCard\nSend message",
              "fields": [
                {"label": "Note", "value": "Table for two at 19:00", "type": "text", "name": "note", "ac": "", "secret": false},
                {"label": "Password", "value": "invented-pass-99", "type": "password", "name": "password", "ac": "", "secret": false},
                {"label": "Code", "value": "482910", "type": "text", "name": "otp", "ac": "one-time-code", "secret": false},
                {"label": "Card", "value": "4111 1111 1111 4242", "type": "text", "name": "card_number", "ac": "cc-number", "secret": false}
              ]
            }
        """.trimIndent()
        val el = Snapshots.parseEl(raw)
        assertNotNull(el)
        el!!
        assertFalse(el.fields[0].secret)
        assertTrue(el.fields[1].secret)
        assertEquals("", el.fields[1].value)
        assertTrue(el.fields[2].secret)
        assertEquals("", el.fields[2].value)
        assertTrue(el.fields[3].secret)
        assertEquals("", el.fields[3].value)

        val card = ApprovalWords.card(Act.Send, "rooms.example", "Send message", el.form, el.fields, el.formText)
        assertEquals(listOf("Send this on rooms.example?", "The note: \"Table for two at 19:00\""), card.lines)
        val joined = (card.lines + card.summary()).joinToString("\n")
        assertFalse("invented-pass-99" in joined)
        assertFalse("482910" in joined)
        assertFalse("4111" in joined)
    }
}
