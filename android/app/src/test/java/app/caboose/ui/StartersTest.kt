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

    @Test fun theQuestionKeepsItsThreeWaysAndFoldsTheRest() {
        assertEquals(listOf("No, or I am not sure", "Yes, Roundhouse", "Yes, on my computer"), FirstRunChoices.main.map { it.title })
        assertEquals("Recommended", FirstRunChoices.main[1].tag)
        assertEquals(listOf("Continue with ChatGPT", "I have an AI plan already", "See an example", "Type an address"), FirstRunChoices.other.map { it.title })
        assertTrue(FirstRunChoices.main.all { it.line.length <= 44 })
    }
    @Test fun settingsSaysNothingForWhatIsNotSetUp() {
        for (quiet in listOf("Off", "Not picked", "Not installed", "Not backed up", "None", "Not chosen", "Not set", "No sites")) assertEquals("", SettingsQuiet.state(quiet))
        assertEquals("Connected", SettingsQuiet.state("Connected")); assertEquals("2 sites", SettingsQuiet.state("2 sites")); assertEquals("Installed", SettingsQuiet.state("Installed"))
    }
    @Test fun theAddressTextStaysBehindTheHelpLink() {
        assertFalse(FirstRunChoices.ADDRESS_INTRO.contains("base URL", ignoreCase = true))
        assertTrue(FirstRunChoices.ADDRESS_HELP.contains("base URL"))
        assertTrue(FirstRunChoices.ROUNDHOUSE_HELP.contains("rh keys mint"))
        assertEquals("Where do I find these?", FirstRunChoices.CONNECT_HELP)
    }
    @Test fun theCalendarReplacesThePlanOnceAllowed() {
        assertEquals(listOf(Starters.NEWS, Starters.REMINDER, Starters.CALENDAR), Starters.list(all.copy(calendar = true)).map { it.text })
    }
}
