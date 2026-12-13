package app.caboose.ui

import org.junit.Assert.*
import org.junit.Test

class MailLogicTest {
    @Test fun theSendLineFollowsTheUsersChoice() {
        assertTrue(MailLogic.sendLine("ask", false, true).startsWith("Asks first"))
        assertTrue(MailLogic.sendLine("auto", false, true).startsWith("Sends without asking"))
        assertTrue(MailLogic.sendLine("ask", true, false).endsWith("sends without asking"))
        assertTrue(MailLogic.sendLine("ask", true, true).contains("asks only for an address"))
    }
}
