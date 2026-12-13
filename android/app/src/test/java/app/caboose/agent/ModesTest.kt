package app.caboose.agent

import app.caboose.data.Message
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ModesTest {
    private fun user(text: String, path: String? = null) = Message(conversationId = "c", role = "user", content = text, createdAt = 0, mediaPath = path)
    private val all = Fixtures.builtins
    private val mid = Budget.forCtx(32_768)
    private fun plan(h: List<Message>) = Fixtures.byWords(all, h.map { it.content }, mid, Modes.extra(h)).map { it.name }

    @Test fun onlyKnownModesAreRead() {
        assertEquals("search", Modes.of(Modes.ref(Modes.SEARCH))); assertEquals("phone", Modes.of(Modes.ref(Modes.PHONE)))
        assertNull(Modes.of("mode:other")); assertNull(Modes.of("/data/x.jpg")); assertNull(Modes.of(null)); assertNull(Modes.of("ui:1:0"))
    }
    @Test fun theHintIsFixedTextAndEmptyWithoutAMode() {
        assertEquals("", Modes.hint(null)); assertEquals("", Modes.hint("bogus"))
        assertEquals("\n\n[Mode: search. Look it up with the search tool before answering and name your sources.]", Modes.hint("search"))
        assertTrue(Modes.hint("phone").contains("Ask before acting."))
    }
    @Test fun aHintChangesOnlyTheNewestMessage() {
        val earlier = listOf(buildJsonObject { put("role", "system"); put("content", "sys") }, buildJsonObject { put("role", "user"); put("content", "one") }, buildJsonObject { put("role", "assistant"); put("content", "two") })
        val newest = buildJsonObject { put("role", "user"); put("content", "three") }
        val plain = earlier + withTail(newest, buildTail("three", "sys", emptyList(), java.time.ZonedDateTime.now()))
        val moded = earlier + withTail(newest, buildTail("three", "sys", emptyList(), java.time.ZonedDateTime.now()) + Modes.hint("search"))
        assertEquals(plain.dropLast(1).toString().toByteArray().toList(), moded.dropLast(1).toString().toByteArray().toList())
        assertNotEquals(plain.last(), moded.last())
        assertTrue(moded.last()["content"]!!.jsonPrimitive.content.startsWith("three"))
    }
    @Test fun phoneModeAddsPhoneToolsAndNeverRemovesOne() {
        val plain = listOf(user("hello"))
        val withMode = listOf(user("hello", Modes.ref(Modes.PHONE)))
        assertFalse("alarm_set" in plan(plain))
        assertTrue(plan(withMode).containsAll(Modes.phoneTools))
        // The mode is stored, so a later plain message keeps the tools: the block never shrinks between turns.
        assertTrue(plan(withMode + user("thanks")).containsAll(plan(withMode)))
    }
    @Test fun searchModeAddsFetchAndNoPhoneTools() {
        val p = plan(listOf(user("hi", Modes.ref(Modes.SEARCH))))
        assertTrue("web_fetch" in p); assertFalse("alarm_set" in p)
    }
    @Test fun aSearchTheAppFoundChangesNeitherPromptNorTools() {
        assertEquals("", Modes.hint(Modes.of(Modes.FOUND))); assertEquals(plan(listOf(user("hi"))), plan(listOf(user("hi", Modes.FOUND))))
        assertTrue(Modes.searches(Modes.FOUND)); assertTrue(Modes.searches(Modes.ref(Modes.SEARCH))); assertFalse(Modes.searches(Modes.ref(Modes.PHONE))); assertFalse(Modes.searches(null))
        val asked = listOf(user("q", Modes.FOUND), Message(id = 9, conversationId = "c", role = "assistant", content = "From memory", createdAt = 0)); assertEquals(setOf(9L), SearchCheck.missed(asked))
    }
    @Test fun aPhotoMessageCarriesNoMode() = assertEquals(emptySet<String>(), Modes.extra(listOf(user("look", "/files/up_1.jpg"))))
    @Test fun theToolBlockIsStillInRegistryOrder() {
        val n = plan(listOf(user("hi", Modes.ref(Modes.PHONE))))
        assertEquals(all.map { it.name }.filter { it in n }, n)
    }
}
