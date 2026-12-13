package app.caboose.mail

import app.caboose.ui.MailLogic
import org.junit.Assert.*
import org.junit.Test

class AppPasswordTest {
    @Test fun takesTheSixteenLettersAsGoogleShowsThem() {
        assertEquals("abcdefghijklmnop", AppPassword.of("abcd efgh ijkl mnop"))
        assertEquals("with the spaces a web page puts in", "abcdefghijklmnop", AppPassword.of("\nabcd efgh ijkl mnop \n"))
        assertEquals("abcdefghijklmnop", AppPassword.of("ABCDEFGHIJKLMNOP"))
    }

    @Test fun leavesOutWhatElseMayBeCopied() {
        listOf("", "my normal password", "abcd efgh ijkl mno", "abcd efgh ijkl mnopq", "abcd1fghijklmnop", "https://myaccount.google.com/apppasswords").forEach { assertNull(it, AppPassword.of(it)) }
    }

    @Test fun theNormalPasswordIsNotARevokedOne() {
        val need = Faults.refusal("A1 NO [ALERT] Application-specific password required: https://support.google.com/accounts/answer/185833 (Failure)")
        assertEquals(Fault.NeedsAppPassword, need.fault)
        assertTrue(need.message!!, "normal password" in need.message!!)
        assertEquals(Fault.AppPasswordsOff, Faults.refusal("[ALERT] Please log in via your web browser: web login required").fault)
        assertEquals(Fault.AppPasswordsOff, Faults.refusal("[ALERT] Your account is not enabled for IMAP use.").fault)
        assertEquals(Fault.PasswordRefused, Faults.refusal("[AUTHENTICATIONFAILED] Invalid credentials (Failure)").fault)
    }

    @Test fun aFaultThatEndsTheAccountTakesItsTools() {
        assertFalse(MailState.of(Fault.NeedsAppPassword).hasCredentials)
        val v = MailLogic.rowView(MailState.parse(MailState.write(MailState.of(Fault.NeedsAppPassword))), "Gmail", 0, 0)
        assertEquals("Replace password", v.action)
        assertEquals("Gmail wants an app password, not your normal one.", v.line)
    }

    @Test fun noLineOffersGoogleSignInToEverybody() {
        listOf(Fault.AppPasswordsOff, Fault.NeedsAppPassword).forEach { f ->
            assertFalse("Google sign-in" in MailLogic.rowView(MailState.Failed(f), "Gmail", 0, 0).line)
        }
        assertFalse("Google sign-in" in Faults.refusal("web login required").message!!)
    }
}
