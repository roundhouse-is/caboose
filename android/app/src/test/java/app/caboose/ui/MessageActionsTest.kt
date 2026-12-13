package app.caboose.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class MessageActionsTest {
    @Test fun aPhoneShowsTheThreeCommonActions() = assertEquals(3, iconsThatFit(337f, 1f, think = true, icons = 3))

    @Test fun whatDoesNotFitMovesToTheMenuInsteadOfASecondLine() {
        assertEquals(2, iconsThatFit(286f, 1.1f, think = true, icons = 3))
        assertEquals(1, iconsThatFit(337f, 2f, think = true, icons = 3))
        assertEquals(0, iconsThatFit(200f, 2f, think = true, icons = 3))
    }
}
