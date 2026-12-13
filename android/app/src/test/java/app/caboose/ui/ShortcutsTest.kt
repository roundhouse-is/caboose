package app.caboose.ui

import android.view.KeyEvent
import app.caboose.data.Conversation
import org.junit.Assert.*
import org.junit.Test

class ShortcutsTest {
    @Test fun keysMapToActions() {
        assertEquals(Shortcut.Palette, Shortcut.match(KeyEvent.KEYCODE_K, ctrl = true, shift = false, alt = false))
        assertEquals(Shortcut.Composer, Shortcut.match(KeyEvent.KEYCODE_L, ctrl = true, shift = false, alt = false))
        assertEquals(Shortcut.Look, Shortcut.match(KeyEvent.KEYCODE_L, ctrl = true, shift = true, alt = false))
        assertEquals(Shortcut.Escape, Shortcut.match(KeyEvent.KEYCODE_ESCAPE, ctrl = false, shift = false, alt = false))
    }

    @Test fun plainTypingAndAltGrAreLeftAlone() {
        assertNull(Shortcut.match(KeyEvent.KEYCODE_K, ctrl = false, shift = false, alt = false))
        // AltGr arrives as Ctrl and Alt on some layouts.
        assertNull(Shortcut.match(KeyEvent.KEYCODE_L, ctrl = true, shift = false, alt = true))
        assertNull(Shortcut.match(KeyEvent.KEYCODE_C, ctrl = true, shift = false, alt = false))
    }

    @Test fun everyShortcutHasItsOwnKeys() =
        assertEquals(Shortcut.entries.size, Shortcut.entries.map { it.key to it.shift }.toSet().size)

    @Test fun numbersFollowTheOrderOfTheNavigation() =
        assertEquals(Dest.entries.toList(), Shortcut.entries.filter { it.dest != null }.sortedBy { it.key }.map { it.dest })

    @Test fun liveKeepsOnlyItsOwnKeys() {
        assertEquals(setOf(Shortcut.Mute, Shortcut.Look), Shortcut.entries.filter { it.worksIn("live") }.toSet())
        assertFalse(Shortcut.Mute.worksIn("chat"))
    }

    @Test fun enterSendsOnlyFromAHardwareKeyboard() {
        assertTrue(Shortcut.enterSends(KeyEvent.KEYCODE_ENTER, shift = false, flags = 0))
        assertFalse(Shortcut.enterSends(KeyEvent.KEYCODE_ENTER, shift = true, flags = 0))
        assertFalse(Shortcut.enterSends(KeyEvent.KEYCODE_ENTER, shift = false, flags = KeyEvent.FLAG_SOFT_KEYBOARD))
        assertFalse(Shortcut.enterSends(KeyEvent.KEYCODE_A, shift = false, flags = 0))
    }

    private val chats = (1..12).map { Conversation("c$it", if (it == 9) "Timetable ideas" else "Chat number $it", 0, 0) }

    @Test fun paletteHidesWhatTheServerCannotDo() {
        val all = PaletteLogic.commands(live = true, skills = true).map { it.id }
        val none = PaletteLogic.commands(live = false, skills = false).map { it.id }
        assertEquals(setOf(Shortcut.Live.name, PaletteLogic.SKILLS), all.toSet() - none.toSet())
    }

    @Test fun paletteWithoutWordsListsCommandsThenRecentChats() {
        val c = PaletteLogic.commands(live = true, skills = true)
        val r = PaletteLogic.find(" ", c, chats)
        assertEquals(c, r.take(c.size))
        assertEquals("chat:c1", r[c.size].id)
        assertEquals(8, r.size - c.size)
    }

    @Test fun paletteFindsOlderChatsAndPutsTheExactNameFirst() {
        val r = PaletteLogic.find("timetable", PaletteLogic.commands(live = true, skills = true), chats)
        assertEquals(listOf(Shortcut.Timetable.name, "chat:c9"), r.map { it.id })
        assertTrue(PaletteLogic.find("zzz", emptyList(), chats).isEmpty())
    }
}
