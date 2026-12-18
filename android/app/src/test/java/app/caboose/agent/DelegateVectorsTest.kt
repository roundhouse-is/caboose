package app.caboose.agent

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.security.MessageDigest

/** The cases of `delegate.json`, which the iPhone app runs too. */
class DelegateVectorsTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/delegate.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = getValue(k).jsonPrimitive.content
    private fun JsonElement.words() = jsonArray.map { it.jsonPrimitive.content }

    @Test fun tasksAreReadAndSplitTheSame() {
        all.getValue("tasks").jsonArray.forEach { el ->
            val c = el.jsonObject
            val a = buildJsonObject { c["in"]?.takeIf { it !is JsonNull }?.let { put("tasks", it) } }
            assertEquals(c.s("why"), c.getValue("want").words(), Delegate.tasks(a))
            assertEquals(c.s("why"), c.getValue("left").words(), Delegate.left(a))
        }
    }

    @Test fun namesAreChosenTheSame() {
        all.getValue("names").jsonArray.forEach { el ->
            val c = el.jsonObject
            if (c["task"] != null) assertEquals(c.s("why"), c.s("want"), PartTask.name(c.s("task")))
            else assertEquals(c.s("why"), c.getValue("want").words(), PartTask.names(c.getValue("tasks").words()))
        }
    }

    @Test fun answersAreFormattedTheSame() {
        all.getValue("format").jsonArray.forEach { el ->
            val c = el.jsonObject
            val ends = c.getValue("ends").jsonArray.map { e ->
                val o = e.jsonObject
                Told(o.s("state"), o["text"]?.jsonPrimitive?.contentOrNull.orEmpty(), "", o["page"]?.jsonPrimitive?.contentOrNull.orEmpty(), o["unsure"]?.jsonPrimitive?.booleanOrNull == true)
            }
            val left = c["left"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
            assertEquals(c.s("why"), c.s("want"), Delegate.format(c.getValue("names").words(), ends, left))
        }
    }

    @Test fun theWordsOfTheListAreTheSame() {
        val w = all.getValue("words").jsonObject
        fun step(states: List<String>, open: Boolean) = ToolStep("c", "delegate", status = if (open) "running" else "done", parts = states.mapIndexed { i, s -> Part("P$i", s) })
        w.getValue("count").jsonArray.forEach { el ->
            val c = el.jsonObject
            assertEquals(PartWords.count(step(c.getValue("states").words(), c["open"]!!.jsonPrimitive.boolean)), c.s("want"))
        }
        w.getValue("folded").jsonArray.forEach { el ->
            val c = el.jsonObject
            assertEquals(PartWords.folded(step(c.getValue("states").words(), c["open"]!!.jsonPrimitive.boolean)), c.s("want"))
        }
        w.getValue("line").jsonArray.forEach { el ->
            val c = el.jsonObject
            val p = Part("a", c.s("state"), c.s("line"))
            assertEquals(PartWords.line(p, c["open"]!!.jsonPrimitive.boolean), c.s("want"))
        }
        w.getValue("quiet").jsonArray.forEach { el ->
            val c = el.jsonObject
            val st = step(c.getValue("states").words(), c["open"]!!.jsonPrimitive.boolean)
            assertEquals(c["want"]?.jsonPrimitive?.contentOrNull, PartWords.quiet(listOf(st)))
        }
        fun parts(el: JsonElement) = el.jsonArray.map { p ->
            val o = p.jsonObject
            Part(o.s("name"), o.s("state"), o["line"]?.jsonPrimitive?.contentOrNull.orEmpty())
        }
        w.getValue("heard").jsonArray.forEach { el ->
            val c = el.jsonObject
            assertEquals(PartWords.heard(parts(c.getValue("was")), parts(c.getValue("now"))), c.s("want"))
        }
    }

    /** A chat already carries these words. Changing a byte makes the server read every open chat again. */
    @Test fun theToolBytesMatchTheIPhone() {
        val spec = ToolRegistry.render(Builtins.all.filter { it.name == "delegate" || it.name == "research" }, Tier.Full).toString()
        val sha = MessageDigest.getInstance("SHA-256").digest(spec.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
        assertEquals(all.s("toolSpecSha"), sha)
    }
}
