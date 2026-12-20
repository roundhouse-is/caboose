package app.caboose.bills

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A bill read in a chat goes into Your bills by itself once that folder is there, and offers to start it before. */
class BillsKeepTest {
    private val bill = BillNote(Bill(payee = "Stromwerk Beispiel", account = "DE89370400440532013000", amount = "84.00", currency = "EUR"))

    @Test fun `a bill in a chat is kept in Your bills when it is there`() {
        assertTrue(BillsKeep.keeps(bill, temporary = false, yours = true))
        assertFalse(BillsKeep.keeps(bill, temporary = false, yours = false))
    }

    @Test fun `a temporary chat keeps nothing and offers nothing`() {
        assertFalse(BillsKeep.keeps(bill, temporary = true, yours = true))
        assertEquals(BillsKeep.Line.none, BillsKeep.line(bill, temporary = true, yours = false))
    }

    @Test fun `only a bill to pay is kept`() {
        assertFalse(BillsKeep.keeps(bill.copy(bill = bill.bill.copy(kind = Bill.CREDIT)), temporary = false, yours = true))
        assertEquals(BillsKeep.Line.none, BillsKeep.line(bill.copy(bill = bill.bill.copy(kind = Bill.SEVERAL)), temporary = false, yours = false))
    }

    @Test fun `a kept bill says where, until it is taken out again`() {
        val kept = bill.copy(keptIn = 7, keptPaper = 31)
        assertEquals(BillsKeep.Line.kept, BillsKeep.line(kept, temporary = false, yours = true))
        assertFalse(BillsKeep.keeps(kept, temporary = false, yours = true))
        val out = BillsKeep.out(kept)
        assertEquals(BillsKeep.Line.none, BillsKeep.line(out, temporary = false, yours = true))
        assertFalse("Undo is not undone by the next look at the card", BillsKeep.keeps(out, temporary = false, yours = true))
    }

    @Test fun `before Your bills the card offers to start it, once`() {
        assertEquals(BillsKeep.Line.start, BillsKeep.line(bill, temporary = false, yours = false))
        assertEquals(BillsKeep.Line.none, BillsKeep.line(bill, temporary = false, yours = true))
        assertEquals(BillsKeep.Line.none, BillsKeep.line(bill.copy(keepDone = true), temporary = false, yours = false))
    }
}
