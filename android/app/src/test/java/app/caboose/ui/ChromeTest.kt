package app.caboose.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChromeTest {
    @Test fun theTabBarShowsOnlyOnTheThreeTopLevelTabs() {
        assertTrue(Chrome.tabsVisible(ChatNav.CHATS, big = true))
        assertTrue(Chrome.tabsVisible("live", big = true))
        assertTrue(Chrome.tabsVisible("timetable", big = true))
        assertTrue(Chrome.tabsVisible(ChatNav.CHATS, big = false))
        assertFalse(Chrome.tabsVisible("memory", big = true))
        assertFalse(Chrome.tabsVisible(ChatNav.CHAT, big = false))
        assertFalse(Chrome.tabsVisible("folder/1", big = false))
        assertFalse(Chrome.tabsVisible("settings", big = false))
        assertFalse(Chrome.tabsVisible("server/1", big = false))
        assertFalse(Chrome.tabsVisible("settings/connections", big = false))
    }
}
