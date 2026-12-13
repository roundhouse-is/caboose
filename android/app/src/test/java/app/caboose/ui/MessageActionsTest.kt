package app.caboose.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class MessageActionsTest {
    @Test fun aPhoneShowsTheThreeCommonActions() { assertEquals(3, iconsThatFit(337f, icons = 3)); assertEquals(3, iconsThatFit(286f, icons = 3)) }

    @Test fun whatDoesNotFitMovesToTheMenuInsteadOfASecondLine() { assertEquals(2, iconsThatFit(150f, icons = 3)); assertEquals(0, iconsThatFit(40f, icons = 3)) }
}
