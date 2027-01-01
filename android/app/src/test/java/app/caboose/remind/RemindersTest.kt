package app.caboose.remind

import app.caboose.agent.Builtins
import app.caboose.agent.ruleHits
import app.caboose.net.RhException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class RemindersTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private fun ms(s: String) = LocalDateTime.parse(s).atZone(berlin).toInstant().toEpochMilli()
    private val now = ms("2026-12-18T09:00")
    private fun of(title: String, due: String) = Reminders.of(Json.parseToJsonElement("""{"title":"$title","due":"$due"}""").jsonObject, now, berlin)
    private fun why(title: String, due: String) = assertThrows(RhException::class.java) { of(title, due) }.message!!

    @Test fun itKeepsTheWordsAndTheTimeOfThePhone() {
        assertEquals(PlainReminder(text = "Call the dentist", at = ms("2026-12-18T15:30")), of("Call  the\\ndentist", "2026-12-18T15:30"))
        assertEquals("the same clock after it changed", ms("2027-03-29T09:00"), of("School", "2027-03-29T09:00").at)
        assertEquals("Fri 18 Dec 2026, 15:30", Reminders.time(ms("2026-12-18T15:30"), berlin))
    }

    @Test fun whatCannotRingIsRefused() {
        assertEquals("Fri 18 Dec 2026, 08:59 is over already.", why("A", "2026-12-18T08:59"))
        assertTrue(why("A", "2026-12-19").contains("time of day")); assertTrue(why(" ", "2026-12-19T10:00").contains("words")); assertTrue(why("A", "soon").contains("soon"))
    }

    @Test fun theCardSaysWhatAndWhen() {
        val c = Reminders.summary(Json.parseToJsonElement("""{"title":"Call the dentist","due":"2026-12-18T15:30"}""").jsonObject)
        assertEquals("Remind you: Call the dentist\nFri 18 Dec 2026, 15:30\nCaboose shows a notice then.", c)
    }

    @Test fun askingForOneFindsTheTool() {
        assertTrue("reminder_add" in ruleHits(Builtins.all, "remind me to call the dentist at three"))
        assertFalse("reminder_add" in ruleHits(Builtins.all, "what is the capital of France"))
        assertEquals("ask", Builtins.all.first { it.name == "reminder_add" }.defaultPerm)
    }

    @Test fun saidTimeIncludesExplicitAmPm() {
        assertEquals("Fri 18 Dec 2026, 09:00 (9:00 AM)", Reminders.saidTime(ms("2026-12-18T09:00"), berlin))
        assertEquals("Fri 18 Dec 2026, 21:00 (9:00 PM)", Reminders.saidTime(ms("2026-12-18T21:00"), berlin))
    }

    @Test fun fixMeridiemOnlyFixesSingleMatchingOppositeTime() {
        assertEquals("The reminder is set for 9 AM.", Reminders.fixMeridiem("The reminder is set for 9 PM.", 9, 0))
        assertEquals("The reminder is set for 9:00 a.m.", Reminders.fixMeridiem("The reminder is set for 9:00 p.m.", 9, 0))
        assertEquals("The reminder is set for 9 PM.", Reminders.fixMeridiem("The reminder is set for 9 AM.", 21, 0))
        assertEquals("It is set for 09:00.", Reminders.fixMeridiem("It is set for 21:00.", 9, 0))
        assertEquals("The reminder is set for 12 AM.", Reminders.fixMeridiem("The reminder is set for 12 PM.", 0, 0))
        assertNull(Reminders.fixMeridiem("The reminder is set for 9 AM.", 9, 0))
        assertNull(Reminders.fixMeridiem("The reminder is set for 5 PM.", 9, 0))
        assertNull(Reminders.fixMeridiem("The reminder is set for 9 AM; the shop closes at 9 PM.", 9, 0))
    }
}
