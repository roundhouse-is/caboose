package app.caboose.net

import app.caboose.agent.Fixtures
import org.junit.Assert.*
import org.junit.Test

class ModelsParseTest {
    private val m = Fixtures.models().associateBy { it.id }

    @Test fun poolAliasUsesContextMinAndIsMarked() {
        val a = m.getValue("auto")
        assertEquals(60_000, a.ctx); assertTrue(a.alias); assertTrue(a.pool); assertEquals(true, a.vision)
    }
    @Test fun encodingFormatOnlyMeansToolsUnknown() = assertNull(m.getValue("auto").tools)
    @Test fun listedParametersDecideTools() {
        assertEquals(true, m.getValue("local-think").tools)
        assertEquals(false, m.getValue("plain-notools").tools)
    }
    @Test fun aRoundhouseCloudRowThatStatesNoToolsLeavesThemUnknown() {
        // The shape of a Roundhouse alias to a cloud model: its parameters are the same few for every cloud model, without tools.
        val row = """{"id":"deepseek","owned_by":"roundhouse-alias","modality":"text","context_length":1000000,"supported_parameters":["max_tokens","temperature","top_p","stop","seed","reasoning","include_reasoning"],"roundhouse":{"kind":"alias","target":{"kind":"cloud","model":"go/deepseek"},"runs":"cloud","caps":{"vision":true,"reasoning":true}}}"""
        val d = parseModels("""{"data":[$row]}""").single()
        assertNull(d.tools)
        assertEquals(app.caboose.agent.Tri.Unknown, app.caboose.agent.Router.toolSupport(app.caboose.agent.Tri.Unknown, "deepseek", listOf(d)))
        // What the gateway states about a model wins over its parameters.
        assertEquals(false, parseModels(row.replace("\"vision\":true", "\"tools\":false,\"vision\":true").let { """{"data":[$it]}""" }).single().tools)
    }
    @Test fun strictModeOnlyWhereTheListStatesIt() {
        val local = """{"id":"qwen","owned_by":"roundhouse","roundhouse":{"runs":"local","caps":{"tools":true,"structured_output":true}}}"""
        val cloud = """{"id":"deepseek","owned_by":"roundhouse-alias","supported_parameters":["max_tokens","seed"],"roundhouse":{"runs":"cloud","caps":{"vision":true}}}"""
        val openRouter = """{"id":"a/b","supported_parameters":["tools","structured_outputs"]}"""
        val plain = """{"id":"c/d","supported_parameters":["tools","response_format"]}"""
        val said = parseModels("""{"data":[$local,$cloud,$openRouter,$plain,${local.replace("qwen", "small").replace("\"structured_output\":true", "\"structured_output\":false")}]}""").associate { it.id to it.strict }
        assertEquals(mapOf("qwen" to true, "deepseek" to null, "a/b" to true, "c/d" to null, "small" to false), said)
    }
    @Test fun reasoningAndLocality() {
        assertTrue(m.getValue("local-think").reasoning); assertEquals(true, m.getValue("local-think").local)
        assertEquals(false, m.getValue("cloud-see").local); assertFalse(m.getValue("cloud-see").reasoning)
    }
    @Test fun ctxFallsBackToContextLength() = assertEquals(61_440, m.getValue("local-think").ctx)
    @Test fun decisionFlagComesFromGatewayCaps() {
        assertTrue(m.getValue("decision").decision); assertTrue(m.getValue("small-judge").decision)
        assertFalse(m.getValue("local-think").decision); assertFalse(m.getValue("mystery").decision)
    }
    @Test fun aSeedIsSentOnlyToAModelThatListsIt() {
        fun one(params: String) = parseModels("{\"data\":[{\"id\":\"paint\",\"modality\":\"image_generation\",\"supported_parameters\":$params}]}").single().seed
        assertTrue(one("[\"n\",\"seed\"]")); assertFalse(one("[\"n\"]")); assertFalse(m.getValue("auto").seed)
    }
    @Test fun modalitiesAreKept() {
        assertEquals("image_generation", m.getValue("paint").modality)
        assertEquals("audio", m.getValue("hear").modality); assertEquals("speech", m.getValue("speak").modality)
    }

    @Test fun aDecisionModelThatStatesNoKindIsNotAChatModel() {
        val m = parseModels("""{"data":[{"id":"decision","roundhouse":{"caps":{"decision":true}}},{"id":"both","modality":"text","roundhouse":{"caps":{"decision":true}}},{"id":"plain"}]}""")
        assertEquals(listOf("both", "plain"), m.filter { it.modality == "text" }.map { it.id }); assertEquals(listOf("decision", "both"), m.filter { it.decision }.map { it.id })
    }
}
