package app.caboose.bills

import org.junit.Assert.assertEquals
import org.junit.Test

class BillSpecksTest {
    @Test fun `a speck in a gap does not hide an account`() {
        assertEquals(listOf("DE71110220330123456789"), BillCheck.accounts("Konto: DE’71 1102 2033 0123 4567 89").good)
        assertEquals(emptyList<String>(), BillCheck.accounts("Konto: DE’71 1102 2033 0123 4567 88").good)
    }
}
