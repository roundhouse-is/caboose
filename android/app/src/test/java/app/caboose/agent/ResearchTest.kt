package app.caboose.agent

import org.junit.Assert.*
import org.junit.Test

class ResearchTest {
    private val q = "How do heat pumps work in winter?"

    @Test fun planAcceptsValidJsonInsideFences() {
        val raw = "```json\n{\"queries\":[\"heat pump cold climate\",\"heat pump COP at -10C\",\"heat pump defrost cycle\"]}\n```"
        assertEquals(listOf("heat pump cold climate", "heat pump COP at -10C", "heat pump defrost cycle"), ResearchPlan.parse(raw, q))
    }

    @Test fun planFallsBackToTheQuestion() {
        listOf("", "not json", "{\"queries\":\"x\"}", "{\"queries\":[]}", "{\"queries\":[1,2,3]}", "{\"queries\":[\"\",\"  \",\"a\"]}", "{broken").forEach {
            assertEquals(it, listOf(q), ResearchPlan.parse(it, q))
        }
    }

    @Test fun planDedupesCapsAndPads() {
        val many = (1..9).joinToString(",") { "\"query number $it\"" }
        assertEquals(6, ResearchPlan.parse("{\"queries\":[$many]}", q).size)
        assertEquals(listOf("same one", "other one", q), ResearchPlan.parse("{\"queries\":[\"same one\",\"other one\",\"SAME ONE\"]}", q))
        assertEquals(listOf("only this", q), ResearchPlan.parse("{\"queries\":[\"only this\"]}", q))
        assertEquals(2, ResearchPlan.parse("{\"queries\":[\"abc\",\"abc\"]}", q).size)
    }

    @Test fun planDropsOverlongAndMultilineQueries() {
        val raw = "{\"queries\":[\"${"x".repeat(250)}\",\"two\\nlines\",\"fine query\"]}"
        assertEquals(listOf("fine query", q), ResearchPlan.parse(raw, q))
    }

    @Test fun citationsAreNumberedInOrderAndDeduped() {
        val s = Citations.number(listOf(
            Triple("https://a.example/x", "A", "n1"),
            Triple("https://b.example/y/", "", "n2"),
            Triple("https://A.example/x#top", "A again", "n3"),
            Triple("https://b.example/y?utm_source=z", "B", "n4"),
            Triple("https://c.example/", "C", "n5"),
        ))
        assertEquals(listOf(1, 2, 3), s.map { it.n })
        assertEquals(listOf("n1", "n2", "n5"), s.map { it.note })
        assertEquals("https://b.example/y/", s[1].title)
    }

    @Test fun invalidCitationMarkersAreRemoved() {
        assertEquals("Fact [1] and fact [2]. Made up.", Citations.clean("Fact [1] and fact [2]. Made up [3] [0] [12].", 2))
    }

    @Test fun reportHasAFixedShape() {
        val src = Citations.number(listOf(Triple("https://a.example/", "Page A", "n"), Triple("https://b.example/", "Page B", "n")))
        val text = Citations.assemble("  What   is it? ", "Body [1][2] [5]", src, listOf("Could not read c.example: timeout"))
        assertEquals("# What is it?\n\nBody [1][2]\n\n## Sources\n[1] Page A - https://a.example/\n[2] Page B - https://b.example/\n\n## Notes\n- Could not read c.example: timeout", text)
        assertEquals("# Q\n\nnone\n\n## Sources\nNone.", Citations.assemble("Q", "none", emptyList(), emptyList()))
    }
}
