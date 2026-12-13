package app.caboose.skills

import org.junit.Assert.*
import org.junit.Test

class SkillOfferTest {
    private val ok = listOf("web.search" to "done", "web.fetch" to "done", "code.run" to "done")
    private fun show(steps: List<Pair<String, String>> = ok, err: Boolean = false, on: Boolean = true, muted: Long = 0, now: Long = 10, offered: Boolean = false) = SkillOffer.show(steps, err, on, muted, now, offered)

    @Test fun needsThreeSuccessfulCallsAndNoSkillUse() {
        assertTrue(show()); assertFalse(show(ok.take(2))); assertFalse(show(ok + ("skill" to "done"))); assertFalse(show(ok.take(2) + ("x" to "failed")))
        assertEquals(3, SkillOffer.count(ok + ("skill" to "done") + ("y" to "denied")))
        assertFalse("pages of one file are no way of working", show(List(5) { "document.read" to "done" }))
    }
    @Test fun neverAfterAnErrorOnceOrWhileOffOrMuted() {
        assertFalse(show(err = true)); assertFalse(show(offered = true)); assertFalse(show(on = false)); assertFalse(show(muted = 20)); assertTrue(show(muted = 5))
    }
    @Test fun twoDismissalsInARowMuteForSevenDays() {
        assertEquals(1 to 0L, SkillOffer.afterDismiss(0, 100)); assertEquals(0 to 100 + 7 * 86_400_000L, SkillOffer.afterDismiss(1, 100))
    }
    @Test fun draftsAreReadFromRecordedSteps() {
        val args = """{"op":"draft","name":"weekly-report","description":"Does it.","body":"1. a\n2. b\n3. c","why":"w"}"""
        val d = SkillOffer.draftOf("skill", args, "draft shown. Wait for the user.")!!
        assertEquals("weekly-report", d.name); assertEquals(3, d.steps)
        assertNull(SkillOffer.draftOf("skill", args, "error: one draft per reply.")); assertNull(SkillOffer.draftOf("web.search", args, "draft shown."))
        assertNull(SkillOffer.draftOf("skill", """{"op":"load","name":"x"}""", "draft shown."))
    }
    @Test fun loadedSkillsAreReadFromTheEnvelopeLine() {
        assertEquals("weekly-report" to 3, SkillOffer.loadedOf("skill", "[skill weekly-report v3 mine, 412 tokens]\nneeds: x (off)"))
        assertEquals("a" to 4, SkillOffer.loadedOf("skill", "[skill a v4 (was v3) imported, 5 tokens]"))
        assertNull(SkillOffer.loadedOf("skill", "already loaded: a v1")); assertNull(SkillOffer.loadedOf("web.search", "[skill a v1 mine, 1 tokens]"))
    }
}
