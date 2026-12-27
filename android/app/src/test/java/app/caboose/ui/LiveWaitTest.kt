package app.caboose.ui

import app.caboose.MockWebServer
import app.caboose.agent.AgentEvent
import app.caboose.data.ModelServer
import app.caboose.net.Silence
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Test

/** The line that says what Live waits for. */
class LiveWaitTest {
    private val line = MutableStateFlow("")
    private val wait = LiveWait(line)

    @Test fun theWordsAreTheSameOnBothPhones() {
        val v = Json.parseToJsonElement(javaClass.getResource("/live.json")!!.readText()).jsonObject["loading"]!!.jsonObject
        assertEquals(listOf("voice", "chat").map { v[it]!!.jsonPrimitive.content }, listOf(LiveWait.VOICE, LiveWait.CHAT))
    }

    @Test fun whatTheTurnWaitsForIsSaidUntilItsFirstWords() {
        wait.starts(); wait.hears(AgentEvent.Working("Reading your chat")); assertEquals("Reading your chat", line.value)
        wait.hears(AgentEvent.Working("Thinking")); assertEquals("", line.value)
        wait.hears(AgentEvent.Quiet(true)); assertEquals(Silence.LINE, line.value)
        wait.hears(AgentEvent.Quiet(false)); assertEquals("", line.value)
        wait.says(LiveWait.CHAT); wait.hears(AgentEvent.Text("It is")); assertEquals("", line.value)
        wait.says(LiveWait.CHAT); assertEquals("the answer is here, so this comes too late", "", line.value)
        wait.starts(); wait.says(LiveWait.CHAT); assertEquals(LiveWait.CHAT, line.value)
    }

    @Test fun aNoteOfAnotherKindStays() {
        wait.starts(); wait.says(LiveWait.CHAT); line.value = "Your phone reads aloud."
        wait.over(); assertEquals("Your phone reads aloud.", line.value)
    }

    @Test fun onlyAModelThatTheServerSaysIsNotLoadedIsTold() = runBlocking {
        val server = MockWebServer(); server.start()
        val sv = ModelServer(ModelServer.FIRST, server.url("/").toString().trimEnd('/'), key = "stand-in")
        suspend fun told(body: String): String { server.enqueue(MockResponse().setBody(body)); wait.starts(); wait.loads(sv, "talker", LiveWait.CHAT); return line.value }
        try {
            assertEquals(LiveWait.CHAT, told("""{"data":[{"id":"talker","roundhouse":{"state":"loading"}}]}"""))
            assertEquals("", told("""{"data":[{"id":"talker","roundhouse":{"state":"ready"}}]}"""))
            assertEquals("a server that says nothing of it", "", told("""{"data":[{"id":"talker"}]}"""))
        } finally { server.shutdown() }
    }
}
