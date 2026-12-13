package app.caboose.messages

import app.caboose.data.one
import app.caboose.net.Scored
import app.caboose.net.Word
import app.caboose.net.scored
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import app.caboose.MockWebServer
import okhttp3.mockwebserver.*
import org.junit.Assert.*
import org.junit.Test

class PrivacyTest {
    private val code = "Your verification code is 482913"
    private fun judge(score: Scored, word: Word? = null, text: String = "hola") = runBlocking { PrivacyCheck.judge(text, { score }, { word }) }

    @Test fun theDecisionModelDecidesWhateverTheWordListSays() {
        assertEquals(Judged(Private.Yes, By.Decision), judge(scored(0.5))); assertEquals(Judged(Private.Unsure, By.Decision), judge(scored(0.3)))
        assertEquals(Judged(Private.No, By.Decision), judge(scored(0.29))); assertEquals(Judged(Private.No, By.Decision), judge(scored(0.1), text = "I paid for the pizza, bank holiday!"))
    }
    @Test fun onlyADecisionModelMayClearAMessageForAutoSend() {
        assertTrue(judge(scored(0.1)).mayAutoSend); assertFalse(judge(scored(0.4)).mayAutoSend)
        val small = judge(Scored.Missing, Word.No)
        assertEquals("it still gets a draft", Private.No, small.private); assertFalse(small.mayAutoSend)
        assertFalse(judge(Scored.Silent).mayAutoSend)
    }
    @Test fun withoutTheApiTheSmallModelDecidesAndOnlyAClearNoIsDrafted() {
        assertEquals(Judged(Private.Yes, By.Small), judge(Scored.Missing, Word.Yes)); assertEquals(Judged(Private.No, By.Small), judge(Scored.Missing, Word.No))
        for (w in listOf(Word.Unsure, Word.Unclear)) assertEquals(Judged(Private.Unsure, By.Small), judge(Scored.Missing, w))
    }
    @Test fun theWordListSpeaksOnlyWhenNoModelAnswers() {
        for (s in listOf(Scored.Silent, Scored.Missing)) {
            assertEquals(Judged(Private.Yes, By.Words), judge(s, null, code)); assertEquals(Judged(Private.No, By.Words), judge(s, null))
        }
    }

    @Test fun aCodeFromTheMessageIsFoundInADraftInAnyShape() {
        assertTrue(Echo.of(code, "Got it, 482913.")); assertTrue(Echo.of("Dein Zugang: 7734 91", "Danke, 773491")); assertTrue(Echo.of("Code 903-118", "ok 903 118"))
        assertTrue(Echo.of("الرمز ٤٨٢٩١٣", "482913")); assertTrue(Echo.of("Use K7Q2XZ to sign in", "k7q2xz, thanks")); assertTrue(Echo.of("pin 4471", "Thanks, 4471 it is"))
    }
    @Test fun ordinaryNumbersAreNotCodes() {
        assertFalse(Echo.of("See you at 18:05 on the 12th", "Yes, 18:05 on the 12th")); assertFalse(Echo.of("On part à 18h12 ?", "Oui, 18h12"))
        assertFalse(Echo.of(code, "Thanks, got it.")); assertFalse(Echo.of("Are you free at 6?", "Yes, 6 works. Call 5550 1234"))
    }

    @Test fun aDraftThatRepeatsACodeIsThrownAwayAndCountsAsSensitive() = MockWebServer().use { srv ->
        fun reply(text: String) = MockResponse().setBody("data: {\"choices\":[{\"delta\":{\"content\":${JsonPrimitive("{\"needs_reply\":true,\"sensitive\":false,\"covered\":true,\"confidence\":0.9,\"reply\":\"$text\"}")}}}]}\n\ndata: [DONE]\n\n")
        var text = "Thanks, 482 913"
        srv.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = if (request.path == "/v1/chat/completions") reply(text) else MockResponse().setResponseCode(404) }
        val p = Pending(1, Contact("c", "Sam"), MsgApp.WhatsApp, "k", null, null, code, "", null, 0)
        fun ask() = runBlocking { Drafter.ask(one(srv.url("/").toString(), "k"), p) }
        ask().let { assertTrue(it.ok && it.sensitive); assertEquals("", it.draft) }
        text = "Thanks, got it"; ask().let { assertFalse(it.sensitive); assertEquals("Thanks, got it", it.draft) }
    }
}
