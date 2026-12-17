package app.caboose.agent

import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.one
import app.caboose.net.Price
import app.caboose.net.RhModel
import app.caboose.net.parseModels
import app.caboose.ui.HomeWords
import app.caboose.ui.ServerLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResearchModelTest {
    private val sv = ModelServer(ModelServer.FIRST, "https://rh.example", "Home", "k")

    @Test fun defaultIsSameAsChatAndHiddenWithOneTextModel() {
        val s = one("https://rh.example", "k")
        val oneText = SavedList(listOf(RhModel("auto", "text", "Auto", alias = true), RhModel("img", "image_generation", "Image", alias = true)), url = "https://rh.example")
        val lists = mapOf(ModelServer.FIRST to oneText)
        assertEquals("Same as chat", ServerLogic.shows(ModelJob.Research, Jobs.use(s, ModelJob.Research, lists), lists))
        assertFalse(ServerLogic.shown(s, ModelJob.Research, lists))
        assertEquals("auto", Jobs.research(s, lists).model)
    }

    @Test fun shownWithMultipleTextModelsAndPreservesServerOrder() {
        val models = listOf(
            RhModel("zeta-70b", "text", "Zeta", alias = false, ctx = 128_000, tools = true, price = Price(3.0, 15.0)),
            RhModel("alpha-8b", "text", "Alpha", alias = false, ctx = 8_192, tools = false),
            RhModel("auto", "text", "Auto", alias = true),
            RhModel("deep-research-pro", "text", "Deep Research Pro", alias = false, searches = false),
        )
        val list = SavedList(models, url = "https://rh.example", ordered = false)
        val s = one("https://rh.example", "k")
        val lists = mapOf(ModelServer.FIRST to list)
        assertTrue(ServerLogic.shown(s, ModelJob.Research, lists))
        // Must preserve exact server order, never ranked by name, size, price or alias.
        assertEquals(listOf("zeta-70b", "alpha-8b", "auto", "deep-research-pro"), ServerLogic.options(sv, list, ModelJob.Research))

        val picked = s.choose(ModelJob.Research, "zeta-70b", ModelServer.FIRST)
        assertEquals("zeta-70b", Jobs.research(picked, lists).model)
        assertEquals("zeta-70b", ServerLogic.shows(ModelJob.Research, Jobs.use(picked, ModelJob.Research, lists), lists))

        // Resetting to "" goes back to Same as chat.
        val reset = picked.choose(ModelJob.Research, "", ModelServer.FIRST)
        assertEquals("Same as chat", ServerLogic.shows(ModelJob.Research, Jobs.use(reset, ModelJob.Research, lists), lists))
    }

    @Test fun searchesOnlyFromServerCapabilitiesNeverFromName() {
        val body = """
            {
              "data": [
                {"id": "deep-research-pro", "modality": "text"},
                {"id": "research", "modality": "text", "owned_by": "roundhouse-alias"},
                {"id": "agent-r", "modality": "text", "roundhouse": {"caps": {"research": true}}},
                {"id": "web-r", "modality": "text", "capabilities": {"web_search": true}}
              ]
            }
        """.trimIndent()
        val parsed = parseModels(body).associateBy { it.id }
        assertFalse(parsed["deep-research-pro"]!!.searches)
        assertTrue(parsed["research"]!!.searches)
        assertTrue(parsed["agent-r"]!!.searches)
        assertTrue(parsed["web-r"]!!.searches)
        assertTrue("Searches by itself" in HomeWords.aboutResearch(parsed["agent-r"]!!))
        assertFalse("Searches by itself" in HomeWords.aboutResearch(parsed["deep-research-pro"]!!))
    }
}
