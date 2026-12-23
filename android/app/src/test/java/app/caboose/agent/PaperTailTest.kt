package app.caboose.agent

import app.caboose.bills.Bill
import app.caboose.bills.BillNote
import app.caboose.data.Message
import app.caboose.letters.Letter
import app.caboose.letters.LetterNote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PaperTailTest {
    private fun user(id: Long, text: String) = Message(id = id, conversationId = "c", role = "user", content = text, createdAt = id)
    private val letter = LetterNote(Letter(sender = "Amt Beispielstadt", items = emptyList())).row("c", 2, null).copy(id = 2)
    private val bill = BillNote(Bill(payee = "Amt Beispielstadt", account = "DE89370400440532013000", amount = "84.30", currency = "EUR")).row("c", 2, null).copy(id = 2)

    @Test fun theTailNamesTheNewestCardAboveTheMessageAndNothingOfIt() {
        assertEquals(PaperTail.LETTER, PaperTail.line(listOf(letter, user(3, "Show me the payment link"))))
        assertEquals(PaperTail.BILL, PaperTail.line(listOf(bill, user(3, "Show me the payment link"))))
        assertEquals(PaperTail.BILL, PaperTail.line(listOf(letter.copy(id = 1), bill.copy(id = 2), user(3, "Show me the payment link"))))
        for (line in listOf(PaperTail.line(listOf(letter, user(3, "x"))), PaperTail.line(listOf(bill, user(3, "x"))))) {
            assertFalse(line, "Amt Beispielstadt" in line || "84.30" in line || "DE89" in line || "84,30" in line)
        }
        assertEquals("", PaperTail.line(listOf(user(1, "hello"))))
        assertEquals("", PaperTail.line(listOf(user(3, "x"), bill.copy(id = 4))))
    }
}
