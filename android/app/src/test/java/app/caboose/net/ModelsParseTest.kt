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
