package app.caboose.net

import app.caboose.data.ModelJob
import org.junit.Assert.*
import org.junit.Test

/** Lists in the shape of models.dev, as OpenCode sends it and as models.dev writes it. What a row does not say stays unknown. */
class ModelsDevShapeTest {
    private fun row(json: String) = parseList("""{"data":[$json]}""")!!.models.single()

    @Test fun openCodeRowsSayToolsPhotosWindowFormatAndPrice() {
        val m = row("""{"id":"a","type":"chat","modalities":{"input":["text","image/png"],"output":["text"]},"capabilities":{"tools":{"supported":true}},
            "limit":{"context":1000000,"output":384000},"cost":{"text":{"input":{"price":0.15,"cache":{"read":0.003}},"output":{"price":0.6}}},
            "api":{"chat-completions":{"base_url":"x"}}}""")
        assertEquals(ModelJob.Chat.kind, m.modality); assertEquals(true, m.tools); assertEquals(true, m.vision); assertEquals(1_000_000, m.ctx)
        assertEquals(Price(0.15, 0.6), m.price); assertEquals(listOf(Wire.CHAT), m.wires)
        val none = row("""{"id":"b","type":"chat","modalities":{"input":["text","video/mp4"]},"capabilities":{"tools":{"supported":false}},"cost":{"text":{"input":{"price":0}}},"api":{"responses":{}}}""")
        assertEquals(false, none.tools); assertEquals(false, none.vision); assertEquals(Price(0.0, null), none.price); assertTrue(Wire.onlyResponses(none.wires))
    }

    @Test fun modelsDevRowsAreReadTheSameWay() {
        val m = row("""{"id":"c","tool_call":true,"modalities":{"input":["text","image"],"output":["text"]},"limit":{"context":200000,"output":8192},"cost":{"input":3,"output":15},"provider":{"npm":"@ai-sdk/anthropic"}}""")
        assertEquals(true, m.tools); assertEquals(true, m.vision); assertEquals(200_000, m.ctx); assertEquals(Price(3.0, 15.0), m.price)
        assertEquals("served only in a format Caboose does not speak", "other", m.modality)
        assertEquals(ModelJob.Chat.kind, row("""{"id":"d","modalities":{"input":["text"],"output":["text"]},"provider":{"npm":"@ai-sdk/openai-compatible"}}""").modality)
    }

    @Test fun whatARowLeavesOutStaysUnknown() {
        val m = row("""{"id":"e","type":"chat"}""")
        assertNull(m.tools); assertNull(m.vision); assertEquals(0, m.ctx); assertNull(m.price); assertNull(m.wires); assertEquals(ModelJob.Chat.kind, m.modality)
        assertNull("a package nobody knows says nothing", row("""{"id":"f","provider":{"npm":"@ai-sdk/unknown"}}""").wires)
        assertNull("a cost without a price for what is read", row("""{"id":"g","cost":{"output":1}}""").price)
    }
}
