package app.caboose.net

import app.caboose.NO_LOOK
import app.caboose.MockWebServer
import app.caboose.agent.Closing
import app.caboose.agent.Tally
import app.caboose.agent.ask
import app.caboose.data.one
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.*
import org.junit.Test

/** Thinking that a server left in the text. The pieces are cut where Qwen3 0.6B and Qwen3.5 4B on llama.cpp cut them. */
class ThinkingTest {
    /** The opening tag was in the prompt, so only the closing one comes. */
    private val closing = listOf("Okay", ",", " the", " user", " just", " said", " \"", "Say", " hi", ".\"", " Alright", ",", " time", " to", " reply", ".\n", "</think>", "\n\n", "Hello", "!", " How", " can", " I", " help", "?")
    private val both = listOf("<think>", "\n") + closing
    /** The tag as the first piece together with the first word. */
    private val joined = listOf("<think>\nThinking", " Process", ":", "\n\n", "1", ".", " Say", " hi", ".", "\n", "</think>", "\n\n", "Hi", ".")

    private fun read(pieces: List<String>, whole: Boolean = true) = Thinking().run { pieces.flatMap { take(it) } + end(whole) }
    private fun text(ev: List<ChatEvent>) = StringBuilder().apply { ev.forEach { collect(it) } }.toString()
    private fun answer(vararg p: String) = text(read(p.toList()))
    private fun chars(s: String) = s.map { it.toString() }

    @Test fun thinkingWithBothTagsIsNeverShown() {
        for ((p, words) in listOf(both to "Hello! How can I help?", joined to "Hi.")) for (cut in listOf(p, chars(p.joinToString("")), listOf(p.joinToString("")))) {
            val ev = read(cut)
            assertEquals(words, text(ev)); assertFalse(ChatEvent.Unsaid in ev)
            assertFalse(ev.filterIsInstance<ChatEvent.Delta>().any { "think" in it.text })
        }
    }
    @Test fun aClosingTagAloneTakesBackWhatWasShown() {
        for (cut in listOf(closing, chars(closing.joinToString("")))) {
            val ev = read(cut)
            assertEquals("Hello! How can I help?", text(ev)); assertEquals(1, ev.count { it == ChatEvent.Unsaid })
            assertFalse(ev.filterIsInstance<ChatEvent.Delta>().any { '<' in it.text })
        }
        // All in one piece, so nothing was shown that must go.
        assertFalse(ChatEvent.Unsaid in read(listOf(closing.joinToString(""))))
    }
    @Test fun thinkingIsPassedOnAsReasoning() {
        val thought = closing.takeWhile { it != "</think>" }.joinToString("")
        assertEquals("\n" + thought, read(both).filterIsInstance<ChatEvent.Reasoning>().joinToString("") { it.text })
        assertEquals(thought, read(closing).filterIsInstance<ChatEvent.Reasoning>().joinToString("") { it.text })
    }
    @Test fun anOrdinaryAnswerDoesNotWait() {
        val t = Thinking()
        for (p in listOf("The", " moon", " is", "\n\n", "far", ".", " a < b", "\n")) assertEquals(listOf<ChatEvent>(ChatEvent.Delta(p)), t.take(p))
        // A sign that may begin a tag waits for the next piece only.
        assertEquals(emptyList<ChatEvent>(), t.take("<")); assertEquals(listOf<ChatEvent>(ChatEvent.Delta("<b>")), t.take("b>"))
        assertEquals("a <", answer("a ", "<")); assertEquals("<thi", answer("<thi"))
    }
    @Test fun anAnswerAboutTheTagsKeepsItsWords() {
        for (s in listOf(
            "Use `</think>` to end it.\n\nThat is all.",
            "The </think> tag ends the thinking.\nThen comes the answer.",
            "A block ends with </think>\n\nThen comes the answer.",
            "It looks like this:\n```\nSome thought.\n</think>\nThe answer\n```\nThat is all.",
            "It looks like this:\n\n<think>\nSome thought.\n</think>\n\nThe answer.",
            "</think> is the closing tag.",
            "The closing tag is:\n\n</think>",
            "<think> is the tag a thought begins with.",
        )) { assertEquals(s, text(read(listOf(s)))); assertEquals(s, text(read(chars(s)))); assertFalse(ChatEvent.Unsaid in read(chars(s))) }
    }
    @Test fun aTagAfterTheAnswerBeganIsText() {
        assertEquals("Hi.\nA\n</think>\nB", answer(*both.take(6).toTypedArray(), ".\n", "</think>", "\n\n", "Hi.\nA\n", "</think>", "\nB"))
    }
    @Test fun aTagRightAfterASentenceEndsItToo() = assertEquals("Hello.", answer("Time to", " reply.", "</think>", "Hello", "."))
    @Test fun aQuotedTagDoesNotEndTheThinking() = assertEquals("Use it.", answer("<think>\n", "They ask about `", "</think>", "`.\n", "</think>", "\n\n", "Use it."))
    @Test fun thinkingThatWasCutOrThatEndsInAToolCallIsNoAnswer() {
        assertEquals("", text(read(listOf("<think>\nThinking", " Process"))))
        assertEquals("", text(read(listOf("I need the clock", ".\n", "</think>", "\n\n"), whole = false)))
        assertEquals("", answer("</think>", "\n\n"))
    }

    private fun sse(pieces: List<String>, after: String = "") = MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
        pieces.joinToString("") { "data: {\"choices\":[{\"delta\":{\"content\":${JsonPrimitive(it)}}}]}\n\n" } + after + "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")
    private fun <T> served(r: MockResponse, block: suspend (Rh) -> T): T = MockWebServer().use { s -> s.enqueue(r); runBlocking { block(Rh(one(url = s.url("/").toString(), key = "k"), quietMs = NO_LOOK)) } }

    @Test fun theStreamReaderUsesIt() {
        for (p in listOf(closing, both)) {
            val got = mutableListOf<ChatEvent>()
            served(sse(p)) { it.chat("m", JsonArray(emptyList()), null, "s") { e -> got += e } }
            assertEquals("Hello! How can I help?", text(got)); assertTrue(got.last() is ChatEvent.Done)
            assertEquals("Hello! How can I help?", served(sse(p)) { it.ask("m", null, "Say hi", "s", "background", 100, Tally(1_000)) })
        }
    }
    @Test fun aToolCallAfterThinkingHasNoWords() {
        val got = mutableListOf<ChatEvent>()
        val call = "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"c\",\"function\":{\"name\":\"timer_set\",\"arguments\":\"{}\"}}]}}]}\n\n"
        served(sse(listOf("I need the clock", ".\n", "</think>", "\n\n"), call)) { it.chat("m", JsonArray(emptyList()), null, "s") { e -> got += e } }
        assertEquals("", text(got)); assertTrue(got.indexOf(ChatEvent.Unsaid) < got.indexOfFirst { it is ChatEvent.Calls })
    }
    /** The last request of a turn says what it knows when only thinking came. */
    @Test fun theLastRequestDoesNotTakeThinkingForAnAnswer() {
        val out = StringBuilder()
        served(sse(listOf("No idea", ".\n", "</think>", "\n\n"), "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"length\"}]}\n\n").let { r -> r.setBody(r.getBody()!!.readUtf8().replace("\"stop\"", "\"length\"")) }) {
            Closing.run(it, "m", emptyList(), null, "s", "interactive", null, emptyList()) { e -> out.collect(e) }
        }
        assertEquals(Closing.fallback(emptyList()), out.toString())
    }
}
