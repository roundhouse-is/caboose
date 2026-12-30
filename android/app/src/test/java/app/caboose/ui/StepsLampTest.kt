package app.caboose.ui

import app.caboose.agent.CutStep
import app.caboose.agent.ToolStep
import app.caboose.browser.ReadPageCard
import org.junit.Assert.assertEquals
import org.junit.Test

class StepsLampTest {
    private fun step(id: String, status: String, readFailed: Boolean = false) = ToolStep(
        id = id,
        name = "web.search",
        status = status,
        readPage = if (readFailed) ReadPageCard(url = "https://example.org", host = "example.org", failed = true) else null,
    )

    @Test fun partialFailureIsNotGreen() {
        val steps = listOf(step("1", "done"), step("2", "failed"))
        assertEquals(StepsLamp.Amber, stepsLamp(steps, quiet = emptySet(), failed = 1))
    }

    @Test fun partialFailedPageReadIsNotGreen() {
        val steps = listOf(step("1", "done"), step("2", "done", readFailed = true))
        assertEquals(StepsLamp.Amber, stepsLamp(steps, quiet = emptySet(), failed = 1))
    }

    @Test fun allActiveStepsFailedIsRed() {
        val both = listOf(step("1", "failed"), step("2", "failed"))
        assertEquals(StepsLamp.Red, stepsLamp(both, quiet = emptySet(), failed = 2))
        val withQuiet = listOf(step("1", "failed"), step("2", "failed"))
        assertEquals(StepsLamp.Red, stepsLamp(withQuiet, quiet = setOf(0), failed = 1))
    }

    @Test fun recoveredFailureLeavesGreen() {
        val steps = listOf(step("1", "failed"), step("2", "done"))
        assertEquals(StepsLamp.Green, stepsLamp(steps, quiet = setOf(0), failed = 0))
    }

    @Test fun activeAndDeniedAndAllDoneKeepTheirColours() {
        assertEquals(StepsLamp.Amber, stepsLamp(listOf(step("1", "running")), quiet = emptySet(), failed = 0))
        assertEquals(StepsLamp.Amber, stepsLamp(listOf(step("1", CutStep.UNSURE)), quiet = emptySet(), failed = 0))
        assertEquals(StepsLamp.Muted, stepsLamp(listOf(step("1", "denied"), step("2", "denied")), quiet = emptySet(), failed = 0))
        assertEquals(StepsLamp.Muted, stepsLamp(listOf(step("1", "failed")), quiet = setOf(0), failed = 0))
        assertEquals(StepsLamp.Green, stepsLamp(listOf(step("1", "done"), step("2", "done")), quiet = emptySet(), failed = 0))
    }
}
