package app.caboose.agent

import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ReadingTest {
    private fun chat(vararg m: Pair<String, Int>) = m.map { (who, n) -> buildJsonObject { put("role", who); put("content", "a".repeat(n)) } }
    private fun said(home: Boolean = true, messages: List<JsonObject> = chat("system" to 9_000, "user" to 9, "assistant" to 9, "user" to 9), silence: Long = 200, fault: Boolean = false, line: suspend () -> String? = { null }): List<String> {
        val said = mutableListOf<String>()
        runTest { runCatching { HomeStart.reading(home, messages, { said += it }, 50, line) { heard -> delay(silence); if (fault) error("gone"); heard(); heard() } }.let { assertEquals(fault, it.isFailure) } }
        return said
    }
    @Test fun aLongSilenceIsExplainedUntilTheFirstWord() = assertEquals(listOf(HomeStart.READING, "Thinking"), said())
    @Test fun aQuickAnswerNeedsNoWords() = assertTrue(said(silence = 0).isEmpty())
    @Test fun aFirstShortMessageIsNotCalledAChat() = assertTrue(said(messages = chat("system" to 9_000, "user" to 100)).isEmpty())
    @Test fun aFileInTheFirstMessageTakesTime() = assertEquals(2, said(messages = chat("system" to 9, "user" to 9_000)).size)
    @Test fun aServerElsewhereSaysNothing() = assertTrue(said(home = false).isEmpty())
    @Test fun whatIsKnownAboutTheMessageIsSaidOnAnyServer() = assertEquals(listOf(Heard.WAITING), said(home = false) { Heard.WAITING })
    @Test fun itComesBackWhenTheChatWasRead() = assertEquals(listOf(Heard.WAITING, HomeStart.READING, Heard.WAITING), said { Heard.WAITING })
    @Test fun whatIsKnownTooLateIsNotSaid() = assertTrue(said(home = false) { delay(5_000); Heard.WAITING }.isEmpty())
    @Test fun aFaultEndsTheWait() = assertEquals(listOf(HomeStart.READING), said(fault = true))
}
