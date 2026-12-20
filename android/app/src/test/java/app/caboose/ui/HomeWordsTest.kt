package app.caboose.ui

import app.caboose.agent.ListState
import app.caboose.agent.Room
import app.caboose.agent.SavedList
import app.caboose.data.*
import app.caboose.net.*
import app.caboose.speech.EarCan
import org.junit.Assert.*
import org.junit.Test

class HomeWordsTest {
    private val at = "http://192.168.1.20:13305"
    private fun chat(ctx: Int, loaded: Boolean?, tools: Boolean? = true, vision: Boolean? = false) = RhModel("m", "text", "m", false, ctx = ctx, loaded = loaded, tools = tools, vision = vision)
    private fun list(m: RhModel, p: HomeProgram? = HomeProgram.Ollama) = SavedList(listOf(m), url = at, program = p, room = mapOf(m.id to Room(0, 0, 1)))
    private fun tight(m: RhModel, p: HomeProgram? = HomeProgram.Ollama) = HomeWords.tight(one(at, chatModel = "m"), mapOf("first" to list(m, p)))

    @Test fun eachFailureHasItsOwnCure() {
        val all = listOf(Checked.Shut, Checked.NoAnswer, Checked.NotAServer, Checked.NeedsKey, Checked.Empty).map { HomeWords.card(it, at) }
        assertEquals(5, all.map { it.title }.toSet().size); all.forEach { assertTrue(it.title, it.body.isNotBlank()) }
        listOf(Checked.Shut, Checked.NoAnswer, Checked.NotAServer).forEach { assertEquals("That address means this phone", HomeWords.card(it, "localhost").title) }
        assertEquals("Lemonade has no models yet", HomeWords.card(Checked.Empty, at, HomeProgram.Lemonade).title)
    }
    @Test fun aServerWithoutAChatModelSaysSo() {
        val draw = SavedList(listOf(RhModel("d", "image_generation", "d", false)), program = HomeProgram.Lemonade)
        assertEquals("Found Lemonade, but no model to chat with", HomeWords.card(Checked.Listed(draw), at, HomeProgram.Lemonade).title)
        assertEquals("Found Lemonade at 192.168.1.20:13305", HomeWords.card(Checked.Listed(list(chat(0, false))), at, HomeProgram.Lemonade).title)
        assertEquals("Lists: chat.\nSpeech: this phone listens and speaks.\nDoes not list: images, decisions.", HomeWords.card(Checked.Listed(list(chat(0, false))), at, HomeProgram.Lemonade, phoneSpeaks = true, ear = EarCan.Hear, system = false).body)
        assertEquals("names alone rule nothing out", LampTone.Green, HomeWords.card(Checked.Listed(list(chat(0, null)).copy(state = ListState.Names)), at, HomeProgram.Ollama).tone)
    }
    @Test fun aSmallWindowIsToldOnlyWhenItIsReal() {
        assertEquals(4_096, tight(chat(4_096, true))?.ctx); assertNotNull(tight(chat(16_384, true)))
        assertNull("enough", tight(chat(32_768, true))); assertNull("not loaded, so not decided", tight(chat(4_096, false))); assertNull("not said", tight(chat(0, true))); assertNull("a server elsewhere", tight(chat(4_096, true), null))
    }
    /** Caboose measures while somebody types. Until it has, there is nothing to change by hand. */
    @Test fun aModelThatMayStillGetMoreIsNoWorry() {
        fun said(p: HomeProgram) = chat(4_096, true).let { m -> HomeWords.tight(one(at, chatModel = "m"), mapOf("first" to list(m, p).copy(room = emptyMap()))) }
        assertNull(said(HomeProgram.Ollama)); assertNotNull(said(HomeProgram.LmStudio))
    }
    @Test fun theCureIsInTheWordsOfTheProgram() {
        val words = HomeProgram.entries.map { HomeWords.room(HomeWords.Tight(it, "m", 4_096)) }
        words.forEach { assertTrue(it, "2,700 words" in it) }; assertTrue(words[0].endsWith("lemonade load m --ctx-size 32768 --save-options")); assertEquals(3, words.toSet().size)
    }
    @Test fun whatAChatModelCanDo() {
        assertEquals("Sees photos and uses tools. Not loaded yet", HomeWords.about(list(chat(0, false, vision = true)), chat(0, false, vision = true)))
        assertEquals("", HomeWords.about(list(chat(0, true, tools = null)), chat(0, true, tools = null))); assertEquals("a list from elsewhere stays short", "", HomeWords.about(list(chat(0, null), null), chat(0, null)))
    }
    @Test fun aProgramGivesItsNameUnlessItIsTaken() {
        val s = one("http://x"); assertEquals("Lemonade", ServerLogic.nameFor(at, s, HomeProgram.Lemonade))
        val two = s.put(ModelServer("b", "http://y", "Lemonade")); assertEquals("192.168.1.20", ServerLogic.nameFor(at, two, HomeProgram.Lemonade))
    }
}
