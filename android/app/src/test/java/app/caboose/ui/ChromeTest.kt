package app.caboose.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChromeTest {
    @Test fun theTabBarStepsAsideInsideAChatAndOnPushedPagesAtLargestText() {
        assertTrue(Chrome.tabsVisible(ChatNav.CHATS, big = true))
        assertTrue(Chrome.tabsVisible("library", big = true))
        assertTrue(Chrome.tabsVisible("timetable", big = true))
        assertTrue(Chrome.tabsVisible("tools", big = true))
        assertFalse(Chrome.tabsVisible(ChatNav.CHAT, big = true))
        assertFalse(Chrome.tabsVisible("folder/1", big = true))
        assertFalse(Chrome.tabsVisible("settings", big = true))
        assertFalse(Chrome.tabsVisible("server/1", big = true))
        assertTrue("normal text keeps the bar in a chat", Chrome.tabsVisible(ChatNav.CHAT, big = false))
        assertTrue("normal text keeps the bar on a folder", Chrome.tabsVisible("folder/1", big = false))
    }
}
