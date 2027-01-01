package app.caboose.agent

import app.caboose.data.Settings
import app.caboose.data.one
import app.caboose.net.RhModel
import app.caboose.speech.EarCan
import kotlinx.serialization.json.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class CapsTest {
    private fun m(id: String, tools: Boolean? = null, alias: Boolean = false, pool: Boolean = false, modality: String = "text") =
        RhModel(id, modality, id, alias, tools = tools, pool = pool)
    private val s = Settings()

    @Test fun nothingIsHiddenWhileTheListIsUnknown() = assertTrue(Caps.of(emptyList(), s).research)

    @Test fun hiddenWhenNoModelCanCallTools() {
        val models = listOf(m("embed", alias = true, pool = true), m("vision", alias = true, pool = true), m("plain", tools = false), m("tts", modality = "speech"))
        assertFalse(Caps.of(models, s).research)
    }

    @Test fun shownWhenOneToolCapableOrUnknownModelExists() {
        assertTrue(Caps.of(listOf(m("plain", tools = false), m("good", tools = true)), s).research)
        assertTrue(Caps.of(listOf(m("plain", tools = false), m("mystery")), s).research)
        assertTrue(Caps.of(listOf(m("fast", alias = true, pool = true)), s).research)
    }

    @Test fun draftingIsHiddenOnlyWhenNoTextModelCanCallTools() {
        assertTrue(Caps.of(emptyList(), s).drafting)
        assertFalse(Caps.of(listOf(m("plain", tools = false), m("tts", modality = "speech")), s).drafting)
        assertTrue(Caps.of(listOf(m("good", tools = true)), s).drafting)
    }

    @Test fun theGatedToolsAreResearchAndBrowser() = assertEquals(setOf("web_fetch", "delegate", "research", "browser_open", "browser_read", "browser_click", "browser_type"), Caps.researchTools)

    @Test fun cardsAndModesFollowToolSupport() {
        assertTrue(Caps.of(emptyList(), s).tools)
        assertFalse(Caps.of(listOf(m("plain", tools = false), m("tts", modality = "speech")), s).tools)
        assertTrue(Caps.of(listOf(m("plain", tools = false), m("good", tools = true)), s).tools)
        assertEquals(setOf("ui_show", "bill_read", "letter_read", "shop", "watch"), Caps.cardTools)
    }


    @After fun reset() { Catalog.models = emptyList() }

    @Test fun nothingIsHiddenBeforeTheListLoads() {
        val c = Caps.of(emptyList(), Settings())
        assertTrue(c.image && c.stt && c.tts && c.vision && c.live && c.decision)
    }
    @Test fun aLoadedListWithEveryModalityHidesNothing() {
        Catalog.models = Fixtures.models()
        val c = Caps.of(Catalog.models, one(chatModel = "cloud-see"))
        assertTrue(c.image && c.stt && c.tts && c.vision && c.live && c.decision)
    }
    @Test fun aFeatureIsHiddenOnlyWhenTheLoadedListLacksIt() {
        Catalog.models = Fixtures.models().filter { it.modality != "image_generation" }
        val c = Caps.of(Catalog.models, Settings())
        assertFalse(c.image); assertTrue(c.stt)
    }
    @Test fun liveNeedsBothHearingAndSpeaking() {
        Catalog.models = Fixtures.models().filter { it.modality != "speech" }
        val c = Caps.of(Catalog.models, Settings())
        assertTrue(c.stt); assertFalse(c.tts); assertFalse(c.live)
    }
    @Test fun thePhoneSpeaksForAServerThatCannotAndMakesNoClips() {
        val lists = mapOf("first" to SavedList(Fixtures.models().filter { it.modality != "speech" }))
        val with = Caps.of(one(), lists, phone = true); val without = Caps.of(one(), lists, phone = false)
        assertTrue(with.tts); assertTrue(with.live); assertFalse(with.clips); assertFalse(without.tts)
        assertEquals("the model gets the same tools with and without it", without.offers(ClipTool.NAME), with.offers(ClipTool.NAME))
        assertFalse("hearing stays the server's", Caps.of(one(), mapOf("first" to SavedList(Fixtures.models().filter { it.modality == "text" })), phone = true).live)
    }
    @Test fun voiceInSettingsFollowsTheSharedCases() {
        val cases = Json.parseToJsonElement(javaClass.getResource("/voice-page.json")!!.readText()).jsonObject["cases"]!!.jsonArray.map { it.jsonObject }
        assertTrue(cases.size >= 11)
        for (c in cases) {
            fun yes(k: String) = c[k]!!.jsonPrimitive.boolean
            val name = c["name"]!!.jsonPrimitive.content; val server = c["server"]!!.jsonArray.map { it.jsonPrimitive.content }
            val kinds = listOf("text") + server.map { if (it == "speak") "speech" else "audio" }
            val lists = if (yes("loaded")) mapOf("first" to SavedList(Fixtures.models().filter { it.modality in kinds })) else emptyMap()
            val ear = when (c["ear"]!!.jsonPrimitive.content) { "hear" -> EarCan.Hear; "load" -> EarCan.Load; else -> EarCan.No }
            val caps = Caps.of(one(), lists, phone = yes("phoneSpeaks"), ear = ear, system = yes("recognizer"))
            assertEquals(name, listOf(yes("page"), yes("speaks"), yes("listens")), listOf(caps.voicePage, caps.tts, caps.stt))
        }
    }
    @Test fun visionIsHiddenWhenNeitherTheChatModelNorAVisionAliasCanSee() {
        Catalog.models = Fixtures.models()
        assertTrue(Caps.of(Catalog.models, one(chatModel = "local-think")).vision)
        Catalog.models = Catalog.models.filter { it.id != "vision" }
        assertFalse(Caps.of(Catalog.models, one(chatModel = "local-think")).vision)
        assertTrue(Caps.of(Catalog.models, one(chatModel = "auto")).vision)
    }
    @Test fun theSensorIsHiddenWithoutADecisionModel() {
        Catalog.models = Fixtures.models().filter { !it.decision }
        assertFalse(Caps.of(Catalog.models, Settings()).decision)
    }
}
