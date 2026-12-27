package app.caboose.agent

import app.caboose.net.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

/** `read-articles.json`: pages whose article stands behind a form, a broken element or a menu. The iPhone app runs the same cases. */
class ReadArticlesVectorsTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/read-articles.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = getValue(k).jsonPrimitive.content
    private fun JsonObject.list(k: String) = getValue(k).jsonArray.map { it.jsonPrimitive.content }

    @Test fun theArticleIsFound() {
        val cases = all.getValue("cases").jsonArray.map { it.jsonObject }
        assertEquals(33, cases.size)
        val wrong = mutableListOf<String>()
        for (c in cases) {
            val html = (c["repeat"]?.jsonObject ?: emptyMap()).entries.fold(c.s("html")) { h, (k, v) -> h.replace(k, v.jsonObject.s("text").repeat(v.jsonObject.getValue("times").jsonPrimitive.int)) }
            val doc = HtmlText.convert(html, "https://example.org/page")
            val text = doc.text
            val name = c.s("name")
            fun part(k: String, words: String) = (c[k]?.jsonArray ?: emptyList()).map { it.jsonPrimitive.content }.filter { it !in words }.forEach { wrong += "$name, no $k: $it" }
            part("contact", doc.contact)
            part("beside", doc.beside)
            part("facts", HtmlText.convert(html, "https://example.org/page", facts = true).facts)
            if (Web.isPaid(html) != (c["paid"]?.jsonPrimitive?.boolean == true)) wrong += "$name paid"
            c.list("has").filter { it !in text }.forEach { wrong += "$name lost: $it" }
            c.list("hasNot").filter { it in text }.forEach { wrong += "$name kept: $it" }
            c["judgedStarts"]?.let { val seen = RunningText.best(text, 4_000); if (!seen.startsWith(it.jsonPrimitive.content)) wrong += "$name judged: ${seen.take(60)}" }
            c["least"]?.let { if (text.length < it.jsonPrimitive.int) wrong += "$name is short: ${text.length}" }
            if (c["empty"]?.jsonPrimitive?.boolean == true && Web.hasWords(text)) wrong += "$name has words: $text"
            if (Web.hasSignIn(html, text) != (c["signIn"]?.jsonPrimitive?.boolean == true)) wrong += "$name sign-in"
        }
        assertEquals(wrong.joinToString("\n"), 0, wrong.size)
    }

    @Test fun runningTextIsCounted() {
        for (c in all.getValue("running").jsonArray.map { it.jsonObject }) {
            val n = RunningText.of(c.s("text"))
            assertEquals("${c.s("name")}: $n", true, n in c.getValue("min").jsonPrimitive.int..c.getValue("max").jsonPrimitive.int)
        }
    }
}
