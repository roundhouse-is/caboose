package app.caboose.agent

import app.caboose.data.Message
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ReplayTest {
    private fun m(role: String, text: String, kind: String = "text", path: String? = null) =
        Message(conversationId = "c", role = role, content = text, createdAt = 0, kind = kind, mediaPath = path)
    private val files = mapOf("/p/a.jpg" to "QUJD")
    private val load: (String) -> String? = { files[it] }

    @Test fun assistantTurnsCarryRoleAndContentOnly() {
        val out = replayMessages(listOf(m("user", "hi"), m("assistant", "hello")), true, load)
        assertEquals(setOf("role", "content"), out[1].keys)
        assertFalse(out.toString().contains("reasoning"))
    }
    @Test fun theSamePhotoTurnReplaysToTheBytesItWasSentWith() {
        val sent = userImageMessage("what is this", "QUJD")
        val replay = replayMessages(listOf(m("user", "what is this", "image", "/p/a.jpg")), true, load).single()
        assertEquals(sent.toString(), replay.toString())
    }
    @Test fun aBlankCaptionReplaysWithTheDefaultPrompt() {
        val replay = replayMessages(listOf(m("user", "", "image", "/p/a.jpg")), true, load).single()
        assertEquals(userImageMessage("", "QUJD").toString(), replay.toString())
        assertTrue(replay.toString().contains(IMAGE_PROMPT))
    }
    @Test fun onlyTheLastOfSeveralPhotosCarriesAQuestion() {
        val out = replayMessages(listOf(m("user", "", "image", "/p/a.jpg"), m("user", "How much is it?", "image", "/p/a.jpg")), true, load)
        assertFalse(out.toString().contains(IMAGE_PROMPT)); assertEquals(userImageMessage("How much is it?", "QUJD").toString(), out[1].toString())
        val alone = m("user", "", "image", "/p/a.jpg"); val first = replayMessages(listOf(alone), true, load)
        assertEquals("the next message does not change a photo that stood alone", first, replayMessages(listOf(alone, m("user", "And?").copy(createdAt = alone.createdAt + 1)), true, load).take(1))
    }
    @Test fun replayIsStableAcrossTurnsAsTheChatGrows() {
        val h = listOf(m("user", "look", "image", "/p/a.jpg"), m("assistant", "a cat"))
        val first = replayMessages(h, true, load)
        val later = replayMessages(h + m("user", "and now?"), true, load)
        assertEquals(first, later.take(2))
    }
    @Test fun aModelThatCannotSeeGetsTheSameTextOnEveryTurn() {
        val h = listOf(m("user", "", "image", "/p/a.jpg"), m("user", "caption", "image", "/p/a.jpg"))
        val out = replayMessages(h, false, load)
        assertEquals(IMAGE_PLACEHOLDER, out[0]["content"]!!.jsonPrimitive.content)
        assertEquals("caption", out[1]["content"]!!.jsonPrimitive.content)
        assertFalse(out.toString().contains("image_url"))
    }
    @Test fun aMissingFileFallsBackToText() {
        val out = replayMessages(listOf(m("user", "", "image", "/gone.jpg")), true, load).single()
        assertEquals(IMAGE_PLACEHOLDER, out["content"]!!.jsonPrimitive.content)
    }
    private val drew = listOf(m("user", "draw a red fox"), m("assistant", "a red fox", "image", "/p/a.jpg"))
    private fun prompt(o: JsonObject) = Json.parseToJsonElement(o["tool_calls"]!!.jsonArray.single().jsonObject["function"]!!.jsonObject["arguments"]!!.jsonPrimitive.content).jsonObject["prompt"]!!.jsonPrimitive.content
    @Test fun aDrawnImageReplaysAsTheCallThatDrewIt() {
        val out = replayMessages(drew + m("user", "make it blue"), true, load)
        assertEquals(listOf("user", "assistant", "tool", "assistant", "user"), out.map { it["role"]!!.jsonPrimitive.content })
        assertEquals("a red fox", prompt(out[1]))
        assertEquals(out[1]["tool_calls"]!!.jsonArray.single().jsonObject["id"], out[2]["tool_call_id"])
        assertFalse("no text the model could copy in place of a call", out[1]["content"]!!.jsonPrimitive.content.isNotEmpty())
    }
    @Test fun theAnswerThatFollowedTheImageIsTheOnlyOne() {
        val out = replayMessages(drew + m("assistant", "Here it is, in autumn light.") + m("user", "thanks"), true, load)
        assertEquals(listOf("user", "assistant", "tool", "assistant", "user"), out.map { it["role"]!!.jsonPrimitive.content })
        assertEquals("Here it is, in autumn light.", out[3]["content"]!!.jsonPrimitive.content)
    }
    @Test fun aChatWithADrawnImageKeepsItsPrefix() {
        val a = replayMessages(drew + m("user", "make it blue"), true, load)
        val b = replayMessages(drew + m("user", "make it blue") + m("assistant", "a blue fox", "image", "/p/b.jpg") + m("user", "and now?"), true, load)
        assertEquals(a, b.take(a.size))
    }
}
