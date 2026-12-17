package app.caboose.ui

import org.junit.Assert.*
import org.junit.Test

/** Three starters at most, each only when its tool can work, and none after a restore. */
class StartersTest {
    private val all = Starters.State(listLoaded = true, webSearch = true, reminders = true, images = true)

    @Test fun theFirstThreeAreNewsAReminderAndAPlan() {
        assertEquals(listOf(Starters.NEWS, Starters.REMINDER, Starters.PLAN), Starters.list(all).map { it.text })
        assertEquals(listOf("Text", "Text", "Text"), Starters.list(all).map { it.mode })
    }

    @Test fun nothingIsShownOnAGuessOrAfterABackup() {
        assertTrue(Starters.list(all.copy(listLoaded = false)).isEmpty())
        assertTrue(Starters.list(all.copy(fromBackup = true)).isEmpty())
    }

    @Test fun eachStarterNeedsItsAbility() {
        assertEquals(listOf(Starters.PLAN), Starters.list(Starters.State(listLoaded = true)).map { it.text })
        assertEquals(listOf(Starters.PLAN, Starters.DRAW), Starters.list(Starters.State(listLoaded = true, images = true)).map { it.text })
        assertEquals("Image", Starters.list(Starters.State(listLoaded = true, images = true)).last().mode)
        assertEquals("no reminder in a temporary chat", listOf(Starters.NEWS, Starters.PLAN), Starters.list(Starters.State(listLoaded = true, webSearch = true, reminders = true, temporary = true)).map { it.text })
    }

    @Test fun theCalendarReplacesThePlanOnceAllowed() {
        assertEquals(listOf(Starters.NEWS, Starters.REMINDER, Starters.CALENDAR), Starters.list(all.copy(calendar = true)).map { it.text })
    }
}
