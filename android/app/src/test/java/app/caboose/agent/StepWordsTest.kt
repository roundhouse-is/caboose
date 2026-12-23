package app.caboose.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StepWordsTest {
    private val v = Json.parseToJsonElement(javaClass.getResource("/step-words.json")!!.readText()).jsonObject
    private val names = v["names"]!!.jsonObject.mapValues { it.value.jsonPrimitive.content }

    @Test fun aStepReadsAsASentence() = v["cases"]!!.jsonArray.map { it.jsonObject }.forEach { c ->
        fun s(k: String) = c[k]?.jsonPrimitive?.content
        val args = c["args"].toString()
        assertEquals(s("say"), s("done"), StepWords.say(s("tool")!!, args, done = true, names = names, acted = s("acted") != "false"))
        s("going")?.let { assertEquals(s("say"), it, StepWords.say(s("tool")!!, args, done = false, names = names)) }
    }

    /** It may have been done or not. */
    @Test fun aStepSavedBeforeTheReceiptsKeepsItsWords() {
        val step = Json.decodeFromString<ToolStep>("""{"id":"c1","name":"folder","args":"{\"action\":\"note\",\"words\":\"They call on Friday\"}","status":"done"}""")
        val said = StepWords.say(step.name, step.args, true, names, step.acted)
        assertEquals(ToolNames.args(step.args), said)
        assertTrue(said, "They call on Friday" in said && "Asked to" !in said)
        assertEquals("Asked to note \"They call on Friday\"", StepWords.say(step.name, step.args, true, names, false))
    }

    /** A stored step has the label of its tool, not its name. */
    @Test fun aLabelIsTheSameTool() = v["own_labels"]!!.jsonObject.forEach { (label, name) ->
        val args = """{"query":"a","url":"https://example.org","name":"a","kind":"a","sender_hint":"a","action":"check"}"""
        assertTrue(label, StepWords.known(label))
        assertEquals(label, StepWords.say(name.jsonPrimitive.content, args, true), StepWords.say(label, args, true))
    }

    @Test fun everyBuiltInToolHasWordsOrNeedsNone() {
        val bare = Builtins.all.filterNot { StepWords.known(it.label) && StepWords.known(it.name) }.map { it.name }
        assertTrue("no words for $bare", bare.isEmpty())
    }

    @Test fun aServersToolIsNotTakenForOneOfTheApp() {
        assertEquals("Used a tool of a server you added.", StepWords.say("10.20.30.40/web_search", """{"query":"a"}""", true))
        assertEquals("arguments that are not JSON", "", StepWords.say("web.search", "cut off", true))
    }
}
