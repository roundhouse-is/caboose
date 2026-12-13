package app.caboose.automation

import app.caboose.browser.Act
import app.caboose.browser.ControlJudge
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ScreenControlTest {
    private fun el(label: String, kind: String = "button", value: String = "", near: String = "") = ScreenEl(0, kind, label, value, near = near)
    private fun shot(vararg items: Any) = Shot("org.example", "Mail", "", items.toList(), null, false)
    private var asked = 0
    private val judge = ControlJudge { asked++; ControlJudge.Ruling(Act.Delete) }
    private fun act(e: ScreenEl, s: Shot, enter: Boolean = false) = runBlocking { ScreenControl.act(judge, e, s, enter) }

    private val rows = listOf("Ada, Bitte löschen, Hallo", "Bob, Rechnung, Anbei", "Cy, Termin, Morgen").map { el(it, "item") }

    @Test fun aRowOfAListOpensWithoutAQuestion() { rows.forEach { assertNull(act(it, shot(*rows.toTypedArray()))) }; assertEquals(0, asked) }

    @Test fun aRowWithAnAmountAndALoneRowAreJudged() {
        val pay = el("Zahlen, 25,00 EUR, Karte", "item")
        assertEquals(Act.Delete, act(pay, shot(pay, *rows.toTypedArray())))
        assertEquals(Act.Delete, act(rows[0], shot(rows[0])))
    }

    @Test fun aTapIntoAFieldIsFreeAndEnterIsJudged() {
        val f = el("Message", "field", "hi")
        assertNull(act(f, shot(f))); assertEquals(Act.Delete, act(f, shot(f), enter = true))
    }

    @Test fun theControlCarriesItsSurroundings() {
        val b = el("no label", near = "Nachricht")
        val c = ScreenControl.control(b, shot("Anna", el("Nachricht", "field", "hallo"), b), false)
        assertEquals("", c.label); assertEquals("Anna", c.title); assertEquals("Nachricht", c.near); assertEquals("Mail", c.place); assertTrue(c.typed)
        assertEquals("switch", ScreenControl.control(el("Dunkel", "switch (on)"), shot(), false).kind)
    }
}
