package app.caboose.skills

import app.caboose.agent.Builtins
import app.caboose.agent.MemTools
import app.caboose.agent.ToolStep
import app.caboose.mail.MailTools
import org.junit.Assert.*
import org.junit.Test

class SkillOfferTest {
    private fun step(label: String, status: String = "done") = ToolStep(label, label, status = status, risk = (Builtins.all + MailTools.all + MemTools.defs()).firstOrNull { it.label == label }?.risk ?: if ('/' in label) "remote" else "phone")
    private fun steps(vararg l: String) = l.map { step(it) }
    private val trip = steps("web.search", "calendar.add", "alarm.set")
    private fun open(s: List<ToolStep> = trip, err: Boolean = false, on: Boolean = true, muted: Long = 0, now: Long = 10, offered: Boolean = false, ended: Long = 0) = SkillOffer.open(s, err, on, muted, now, ended, offered)

    /** Everyday turns: what was asked, the steps, whether it was asked before, and whether an offer is right. */
    private class Turn(val ask: String, val steps: List<ToolStep>, val offer: Boolean = false, val before: Boolean = false)
    private val everyday = listOf(
        Turn("What did I ask you about this week?", steps("chats.search", "chats.search", "chats.search")),
        Turn("Open the page about the bridge and tell me when it opened", steps("web.search", "web.fetch", "web.fetch")),
        Turn("Do I need an umbrella tomorrow?", steps("location.read", "web.search", "web.fetch"), before = true),
        Turn("What is on this week, and how far is the dentist?", steps("calendar.read", "location.read", "web.search")),
        Turn("Compare these three phones", steps("web.search", "web.fetch", "web.fetch", "web.fetch")),
        Turn("Split 84.50 between five people", steps("code.run")),
        Turn("Timer for 20 minutes", steps("timer.set"), before = true),
        Turn("Has the landlord written?", steps("email.search", "email.read", "email.read"), before = true),
        Turn("Draw a logo, three versions", steps("image.generate", "image.generate", "image.generate")),
        Turn("Find the concert and put it in my calendar", steps("web.search", "web.fetch", "calendar.add")),
        Turn("What do you know about my sister's birthday?", steps("memory.search", "Nowledge Mem/search", "chats.search")),
        Turn("Fill in the form on that page", steps("browser.open", "browser.type", "browser.type", "browser.click")),
        Turn("Put my train to Bern in the calendar, wake me and text Robin", steps("web.search", "calendar.add", "alarm.set", "message.draft"), offer = true),
        Turn("Draft the weekly report mail from my calendar", steps("calendar.read", "email.search", "email.draft"), offer = true, before = true),
        Turn("Which tickets are open?", steps("tracker/list", "tracker/get", "tracker/get")),
    )
    @Test fun theOfferIsRareAndRight() {
        // As it was: three steps that worked, whatever they did.
        val was = everyday.count { t -> t.steps.count { it.status == "done" } >= 3 }
        val now = everyday.filter { SkillOffer.agreed(SkillOffer.worth(it.steps, it.before), null, null) }
        assertEquals(everyday.filter { it.offer }.map { it.ask }, now.map { it.ask })
        assertEquals("15 turns: 13 offers before, 2 now", Triple(15, 13, 2), Triple(everyday.size, was, now.size))
    }
    @Test fun lookingThingsUpIsNeverWorthItWhateverAModelSays() {
        val look = Builtins.all.filter { it.risk == "read" }.map { it.label } + listOf("email.search", "email.read", "memory.search", "Nowledge Mem/search", "research", "maps.open")
        val all = look.filter { it != "skill" }.map { step(it) }
        assertEquals(SkillOffer.Worth.No, SkillOffer.worth(all + all, before = true)); assertFalse(SkillOffer.agreed(SkillOffer.Worth.No, 1.0, 1.0))
    }
    @Test fun aServerToolNeedsTheWordOfTheDecisionModel() {
        val w = SkillOffer.worth(steps("tracker/create", "tracker/comment"), false); assertEquals(SkillOffer.Worth.Unsure, w)
        assertFalse(SkillOffer.agreed(w, null, null)); assertFalse(SkillOffer.agreed(w, 0.9, 0.2)); assertFalse(SkillOffer.agreed(w, 0.2, 0.9)); assertTrue(SkillOffer.agreed(w, 0.9, 0.9))
        assertFalse("it can say no to the rest", SkillOffer.agreed(SkillOffer.Worth.Likely, 0.2, 0.9)); assertTrue(SkillOffer.agreed(SkillOffer.Worth.Likely, 0.7, null))
    }
    @Test fun theSameRequestWithOtherDetailsIsAlike() {
        assertTrue(SkillOffer.alike("Draft the weekly report mail for week 49", "draft the weekly report mail for week 50, please"))
        assertTrue(SkillOffer.alike("Schreib den Wochenbericht an das Team", "Schreib den Wochenbericht an das Team bitte"))
        assertFalse(SkillOffer.alike("Draft the weekly report mail", "Draft a mail to the landlord about the heater")); assertFalse("too short to tell", SkillOffer.alike("Again please", "Again please"))
    }
    @Test fun neverAfterAnErrorOnceLateOrWhileOffOrMuted() {
        assertTrue(open()); assertFalse(open(err = true)); assertFalse(open(offered = true)); assertFalse(open(on = false)); assertFalse(open(muted = 20)); assertTrue(open(muted = 5))
        assertFalse("a skill was used", open(trip + step("skill"))); assertFalse("an older chat was opened", open(now = 11 * 60_000L)); assertFalse("no request to the server for a lookup", open(steps("web.search", "web.fetch", "web.fetch")))
        assertEquals(3, SkillOffer.count(trip + step("skill") + step("timer.set", "denied") + step("document.read")))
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
