package app.caboose.mail

import org.junit.Assert.*
import org.junit.Test

class CodeCardTest {
    private fun card(ref: String = "c1", at: Long = 0, ageS: Long = 30) = CodeCard(ref, "482913", "bank.example", ageS, at)

    @Test fun lifeEndsAtTenMinutes() {
        assertFalse(CodeCardLife.expired(0, 599_999)); assertTrue(CodeCardLife.expired(0, 600_000))
        assertEquals(600_000, CodeCardLife.remainingMs(0, 0)); assertEquals(0, CodeCardLife.remainingMs(0, 900_000))
    }

    @Test fun ageGrowsWhileTheCardIsShown() {
        assertEquals(30, CodeCardLife.ageS(card(), 0)); assertEquals(150, CodeCardLife.ageS(card(), 120_000))
        assertEquals("30 s old", CodeCardLife.ageText(30)); assertEquals("2 min old", CodeCardLife.ageText(150))
    }

    @Test fun anExpiredCardIsGoneAndAReplacementIsKept() {
        var t = 0L
        val s = CodeCards { t }
        s.show(card("c1", 0)); assertEquals("c1", s.current()!!.ref)
        s.show(card("c2", 0)); s.clear("c1"); assertEquals("c2", s.current()!!.ref)
        t = 600_000; assertNull(s.current()); assertNull(s.card.value)
    }

    @Test fun clearingEverythingWorks() {
        val s = CodeCards { 0 }; s.show(card()); s.clear(); assertNull(s.card.value)
    }

    @Test fun theCardNeverPrintsTheCode() {
        assertFalse(card().toString().contains("482913"))
    }

    @Test fun removingTheAccountDropsTheCard() {
        CodeCards.shared.show(card())
        val c = MailCore(MailAuthStore(MapKv(), PlainBox()), MailStore(MapKv()), MailSecrets())
        c.remove()
        assertNull(CodeCards.shared.card.value)
    }

    @Test fun theCodeToolReportsACodeToTheScreenButNotToTheModel() {
        val b = FakeBackend(listOf(hdr(header(1, from = "no-reply@bank.example", subject = "Your verification code is 482913", dateMs = 100_000))))
        var shown: CodeCard? = null
        val o = MailOps({ b }, MailStore(MapKv()), MailSecrets(), { 130_000 }, { _, d -> d }, { MailOps.NoJudge }, {}, { shown = it })
        val out = kotlinx.coroutines.runBlocking { o.code(kotlinx.serialization.json.buildJsonObject { }) }
        assertEquals("482913", shown!!.code); assertEquals("bank.example", shown!!.fromDomain); assertEquals(30, shown!!.ageS)
        assertFalse("the model never sees the code", out.contains("482913"))
        assertTrue(out.contains(shown!!.ref))
    }
}
