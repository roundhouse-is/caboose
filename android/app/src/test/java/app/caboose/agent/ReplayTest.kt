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
    @Test fun generatedImagesFromTheAssistantStayText() {
        val out = replayMessages(listOf(m("assistant", "a red fox", "image", "/p/a.jpg")), true, load).single()
        assertEquals("a red fox", out["content"]!!.jsonPrimitive.content)
    }
}
