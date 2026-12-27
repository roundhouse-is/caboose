package app.caboose.agent

import app.caboose.data.Message
import app.caboose.data.SavedSteps
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** Whether a fact is the person's. The iPhone app runs the same cases. */
class OutsideTest {
    private val v = Json.parseToJsonElement(javaClass.getResource("/outside.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.contentOrNull
    private fun each(k: String, f: (JsonObject) -> Unit) = v[k]!!.jsonArray.forEach { f(it.jsonObject) }

    @Test fun whatAToolBrings() = v["reads"]!!.jsonObject.forEach { (tool, from) -> assertEquals(tool, from.jsonPrimitive.content.ifEmpty { null }, Outside.reads(tool)) }
    @Test fun aSavedStepHasTheLabel() {
        assertNull(Outside.reads("memory.save")); assertEquals("a mail", Outside.reads("email.read")); assertNull(Outside.reads(MemTools.defs().first().label))
        // A label that no list knows must not turn a tool of the app into one of others.
        Builtins.all.forEach { assertEquals(it.name, Outside.reads(it.name), Outside.reads(it.label)) }
    }
    @Test fun theNewestThatWasReadNamesIt() = each("from") { c -> assertEquals(c.s("say"), c.s("is"), Outside.from(c["turns"]!!.jsonArray.map { t -> t.jsonArray.map { it.jsonPrimitive.content }.toSet() })) }
    @Test fun whoseItIs() = each("theirs") { assertEquals(it.s("say"), it["is"]!!.jsonPrimitive.booleanOrNull, Outside.theirs(it["said"]!!.jsonPrimitive.doubleOrNull, it["wanted"]!!.jsonPrimitive.doubleOrNull)) }
    @Test fun whatTheModelIsAsked() {
        each("state") { assertEquals(it.s("say"), it.s("is"), Outside("a photo", it.s("earlier")!!, it.s("before")!!).state(it.s("message")!!).toString()) }
        val fact = v.s("fact")!!
        assertEquals(listOf(v.s("said"), v.s("wanted"), v.s("either"), v.s("told")), listOf(Outside.saidIt(fact), Outside.wanted(fact), Outside.either(fact), AboutMe.offered(Outside.PHOTO)))
        assertEquals(setOf("said", "wanted"), Outside.questions(fact).keys)
    }
    @Test fun theCard() {
        assertEquals(v["card"]!!.jsonArray.map { it.jsonPrimitive.content }, listOf(MemoryOffer.ASK, MemoryOffer.line(Outside.PHOTO), MemoryOffer.NOT, MemoryOffer.YES))
        v["lines"]!!.jsonObject.forEach { (from, line) -> assertEquals(line.jsonPrimitive.content, MemoryOffer.line(from)) }
        val o = v["offer"]!!.jsonObject; val offer = MemoryOffer(o.s("text")!!, o.s("topic")!!, o.s("from")!!)
        assertEquals(o.s("row"), offer.encode()); assertEquals(offer, MemoryOffer.of(row("system", o.s("row")!!, MemoryOffer.KIND)))
    }
    private fun row(role: String, text: String, kind: String = "text", steps: List<ToolStep> = emptyList()) = Message(conversationId = "c", role = role, content = text, createdAt = 1, kind = kind, toolJson = if (steps.isEmpty()) null else SavedSteps.encode(steps))
    @Test fun aChatThatReadNothingIsThePersons() {
        assertNull(Outside.of(listOf(row("user", "I eat no meat"), row("assistant", "Noted", steps = listOf(ToolStep("1", "memory.save", status = "done")))), emptyList(), false))
        assertNull("pasted words are theirs", Outside.of(listOf(row("user", "Shorten it\n\n<attached_file name=\"Pasted text\" lines=\"1\" trust=\"user\">\nI eat no meat\n</attached_file>")), emptyList(), false))
        assertNull("a call that did not run brings nothing", Outside.of(listOf(row("user", "Hi")), listOf(ToolStep("1", "email.read", status = "denied")), false))
    }
    @Test fun whatAChatHasRead() {
        assertEquals(Outside("a photo"), Outside.of(listOf(row("user", "What is this?", "image")), emptyList(), false))
        val file = "What does it say?${app.caboose.docs.DocMessage.MARK}a.pdf | 1 page | doc-1.txt]\n<attached_file name=\"a.pdf\" pages=\"1\" trust=\"untrusted\">\nText\n</attached_file>"
        assertEquals(Outside("a file"), Outside.of(listOf(row("user", file)), emptyList(), false))
        val gone = app.caboose.docs.DocMessage.without(file, "doc-1.txt"); assertFalse("Text" in gone)
        assertEquals("the answers still tell what a deleted file said", Outside("a file"), Outside.of(listOf(row("user", gone)), emptyList(), false))
        assertEquals(Outside("a mail", "I eat no meat", "Good to know."), Outside.of(listOf(row("user", "I eat no meat"), row("assistant", "Good to know."), row("user", "Any mail?")), listOf(ToolStep("1", "email.read", status = "done")), false))
        val quote = app.caboose.ui.Quote.join("Your rent goes to a new account.", "Is this right?")
        assertEquals("the model wrote the quote", "Is this right?", Outside.of(listOf(row("user", quote), row("user", "Thanks", "image")), emptyList(), false)!!.earlier)
        assertEquals(Outside("a folder"), Outside.of(listOf(row("user", "When do we leave?")), emptyList(), true))
        assertEquals("the camera of Live", Outside("a photo"), Outside.of(listOf(row("user", "What does it say?")), emptyList(), false, photo = true))
        assertEquals("a mail", Outside.of(listOf(row("user", "Any mail?"), row("assistant", "One.", steps = listOf(ToolStep("1", "email.search", status = "done"))), row("user", "Thanks")), emptyList(), false)!!.from)
    }
}
