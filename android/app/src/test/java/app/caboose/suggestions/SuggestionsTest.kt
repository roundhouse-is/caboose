package app.caboose.suggestions

import app.caboose.data.Settings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId

class SuggestionsTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/offers.json")!!.readText()).jsonObject
    private val utc = ZoneId.of("UTC")

    @Test fun `shared offer rules match vectors`() {
        val cases = doc.getValue("cases").jsonArray
        assertTrue(cases.isNotEmpty())
        for (el in cases) {
            val c = el.jsonObject
            val id = c.getValue("id").jsonPrimitive.content
            val kind = SuggestionKind.of(c.getValue("kind").jsonPrimitive.content)!!
            val nowMs = c.getValue("nowMs").jsonPrimitive.long
            val ledger = Json.decodeFromJsonElement(SuggestionLedger.serializer(), c.getValue("ledger"))
            val ctxObj = c.getValue("context").jsonObject
            val ctx = SuggestionContext(
                suggestionsEnabled = ctxObj.getValue("suggestionsEnabled").jsonPrimitive.boolean,
                relevant = ctxObj.getValue("relevant").jsonPrimitive.boolean,
                alreadySetUp = ctxObj.getValue("alreadySetUp").jsonPrimitive.boolean,
                canWork = ctxObj.getValue("canWork").jsonPrimitive.boolean,
                isNewestAnswer = ctxObj.getValue("isNewestAnswer").jsonPrimitive.boolean,
                hasCompletedFirstAnswer = ctxObj.getValue("hasCompletedFirstAnswer").jsonPrimitive.boolean,
                temporary = ctxObj.getValue("temporary").jsonPrimitive.boolean,
                surface = SuggestionSurface.of(ctxObj.getValue("surface").jsonPrimitive.content)!!,
                answering = ctxObj.getValue("answering").jsonPrimitive.boolean,
                approvalWaiting = ctxObj.getValue("approvalWaiting").jsonPrimitive.boolean,
                researchRunning = ctxObj.getValue("researchRunning").jsonPrimitive.boolean,
                runGoing = ctxObj.getValue("runGoing").jsonPrimitive.boolean,
                composerTextNotEmpty = ctxObj.getValue("composerTextNotEmpty").jsonPrimitive.boolean,
                composerFocused = ctxObj.getValue("composerFocused").jsonPrimitive.boolean,
                chatId = ctxObj.getValue("chatId").jsonPrimitive.content,
                messageId = ctxObj.getValue("messageId").jsonPrimitive.content,
                alreadyHasCardOnAnswer = ctxObj.getValue("alreadyHasCardOnAnswer").jsonPrimitive.boolean,
            )
            val exp = c.getValue("expect").jsonObject
            val decision = SuggestionRules.evaluate(ledger, kind, ctx, nowMs, utc)
            assertEquals("$id shown", exp.getValue("shown").jsonPrimitive.boolean, decision.shown)
            assertEquals("$id countsAsNewOffer", exp.getValue("countsAsNewOffer").jsonPrimitive.boolean, decision.countsAsNewOffer)
        }
    }

    @Test fun `not counted items match vectors`() {
        for (el in doc.getValue("notCountedCases").jsonArray) {
            val c = el.jsonObject
            val kind = c.getValue("kind").jsonPrimitive.content
            val expected = c.getValue("counted").jsonPrimitive.boolean
            assertEquals("$kind counted", expected, SuggestionRules.isCounted(kind))
        }
    }

    @Test fun `ledger records shown accept and decline idempotently`() {
        val t0 = 1797516000000L
        val shown = SuggestionLedger().recordShown(SuggestionKind.Search.id, t0, "c1", "m2")
        assertEquals(1, shown.records.size)
        // Recording the same kind again leaves the original record intact.
        val dup = shown.recordShown(SuggestionKind.Search.id, t0 + 1000, "c2", "m9")
        assertEquals(shown, dup)

        val declined = shown.decline(SuggestionKind.Search.id, t0 + 2000, "c1", "m2")
        assertEquals(SuggestionStatus.Declined.id, declined.record(SuggestionKind.Search.id)?.status)
        assertEquals(1, declined.records.size)

        val roundTrip = Json.decodeFromString(SuggestionLedger.serializer(), Json.encodeToString(SuggestionLedger.serializer(), declined))
        assertEquals(declined, roundTrip)
    }

    @Test fun `settings default enables suggestions`() {
        val s = Settings()
        assertTrue(s.suggestionsOn)
        assertTrue(s.suggestionLedger.records.isEmpty())
    }
}
