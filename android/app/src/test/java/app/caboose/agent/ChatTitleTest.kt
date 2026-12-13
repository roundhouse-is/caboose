package app.caboose.agent

import org.junit.Assert.assertEquals
import org.junit.Test

class ChatTitleTest {
    @Test fun aShortFirstLineIsTheTitle() { assertEquals("Set a timer", chatTitle("\n  Set a timer \nfor tea")) }
    @Test fun aLongLineEndsAfterAWholeWord() = assertEquals("A fisherman with a blue hat on a small boat…", chatTitle("A fisherman with a blue hat on a small boat, photo"))
    @Test fun aCutBetweenWordsKeepsTheLastOne() = assertEquals("a".repeat(48) + "…", chatTitle("a".repeat(48) + " b"))
    @Test fun oneLongWordIsCut() = assertEquals("x".repeat(48) + "…", chatTitle("x".repeat(90)))
    @Test fun aLinkIsCutWhenNothingElseWouldBeLeft() = assertEquals("Read https://en.wikipedia.org/wiki/Brooklyn_Brid…", chatTitle("Read https://en.wikipedia.org/wiki/Brooklyn_Bridge and tell me"))
    @Test fun nothingIsANewChat() = assertEquals("New chat", chatTitle("  "))
    @Test fun aSentenceIsNeverCutInsideAWord() {
        assertEquals("in mainline freight…", shorten("in mainline freight operations", 25))
        assertEquals("short", shorten("short", 25))
    }
}
