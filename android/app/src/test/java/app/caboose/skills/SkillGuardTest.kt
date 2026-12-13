package app.caboose.skills

import org.junit.Assert.*
import org.junit.Test

class SkillGuardTest {
    private val tools = mapOf("timer_set" to listOf("timer.set"), "alarm_set" to listOf("alarm.set"))

    @Test fun namesComeFromTheStepsOrTheAllowedList() {
        assertEquals(listOf("timer_set"), SkillGuard.named("1. Ask how long.\n2. Call timer_set.", emptyList(), tools))
        assertEquals(listOf("alarm_set"), SkillGuard.named("Ring me.", listOf("alarm.set"), tools))
        assertTrue(SkillGuard.named("Use my_timer_set_x.", emptyList(), tools).isEmpty())
    }

    @Test fun aPlainWordInTheStepsIsNotATool() {
        val t = mapOf("research" to listOf("research"))
        assertTrue(SkillGuard.named("First research the topic.", emptyList(), t).isEmpty())
        assertEquals(listOf("research"), SkillGuard.named("First research the topic.", listOf("research"), t))
    }

    @Test fun onlyTheNamedToolCounts() {
        assertEquals(listOf("timer_set"), SkillGuard.pending(listOf("timer_set"), setOf("code_run")))
        assertTrue(SkillGuard.pending(listOf("timer_set"), setOf("timer_set")).isEmpty())
    }

    @Test fun notesAreEmptyWhenNothingIsPending() {
        assertEquals("", SkillGuard.loadNote(emptyList()))
        assertEquals("", SkillGuard.correction(emptyList()))
        assertTrue(SkillGuard.correction(listOf("timer_set")).contains("timer_set did not complete"))
    }
}
