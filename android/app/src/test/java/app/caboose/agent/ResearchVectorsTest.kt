package app.caboose.agent

import app.caboose.documents.Reports
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

/** The cases of `research.json`, which the iPhone app runs too. */
class ResearchVectorsTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/research.json")!!.readText()).jsonObject
    private fun each(name: String, f: (JsonObject) -> Unit) = all[name]!!.jsonArray.forEach { f(it.jsonObject) }
    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content
    private fun JsonElement.words() = jsonArray.map { it.jsonPrimitive.content }

    @Test fun aPlanThatCannotBeReadIsTheQuestion() = each("plans") { assertEquals(it.s("why"), it["want"]!!.words(), ResearchPlan.parse(it.s("raw"), it.s("question"))) }
    @Test fun theQuestionsAskedBack() = each("questions") { assertEquals(it.s("why"), it["want"]!!.words(), ResearchPrep.parseQuestions(it.s("raw"))) }
    @Test fun theDraft() = each("drafts") { assertEquals(it.s("why"), PlanDraft(it["subs"]!!.words(), it["sources"]!!.words(), it.s("expected")), ResearchPrep.parseDraft(it.s("raw"), it.s("question"))) }
    @Test fun theQuestionAsItIsAsked() {
        each("refined") { assertEquals(it.s("want"), ResearchPrep.refine(it.s("question"), it.s("answers"))) }
        each("dated") { assertEquals(it.s("want"), ResearchPrep.dated(it.s("question"), LocalDate.parse(it.s("day")))) }
    }
    @Test fun sourcesAreNumbered() = each("numbered") { c ->
        val found = c["found"]!!.jsonArray.map { p -> p.words().let { Triple(it[0], it[1], it[2]) } }
        assertEquals(c["want"]!!.jsonArray.map { p -> p.words().let { Citations.Src(it[0].toInt(), it[1], it[2], it[3]) } }, Citations.number(found))
    }
    @Test fun madeUpMarkersGo() = each("markers") { assertEquals(it.s("want"), Citations.clean(it.s("text"), it["count"]!!.jsonPrimitive.int)) }
    @Test fun theShapeOfAReport() = each("reports") { c ->
        val from = c["sources"]!!.jsonArray.mapIndexed { i, p -> p.words().let { Citations.Src(i + 1, it[0], it[1], "") } }
        assertEquals(c.s("want"), Citations.assemble(c.s("question"), c.s("body"), from, c["notes"]!!.words()))
    }
    @Test fun whatStandsInTheChat() = each("leads") { assertEquals(it["want"]!!.jsonPrimitive.contentOrNull ?: "The report is ready.", Reports.lead(it.s("report"))) }
}
