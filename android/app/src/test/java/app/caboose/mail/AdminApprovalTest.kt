package app.caboose.mail

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class AdminApprovalTest {
    private val ms = OAuthClient(OAuthProvider.Microsoft, MailOAuth.MS_CLIENT)

    @Test fun readsWhatMicrosoftSendsBack() {
        val r = MailOAuth.parseRedirect("is.roundhouse.caboose://oauth?error=consent_required&error_description=AADSTS90094%3a+Administrator+consent+is+required.%0d%0aTrace+ID%3a+x&state=S")
        assertEquals("S", r.state); assertEquals("consent_required", r.error)
        assertTrue(AdminApproval.needed(OAuthProvider.Microsoft, r.error, r.detail))
    }

    @Test fun knowsTheCodesThatNeedAnAdministrator() {
        listOf("AADSTS90094: x", "AADSTS65001: The user or administrator has not consented", "AADSTS90093: x").forEach { assertTrue(it, AdminApproval.needed(OAuthProvider.Microsoft, "invalid_grant", it)) }
        assertTrue(AdminApproval.needed(OAuthProvider.Microsoft, "consent_required", ""))
        assertFalse("the person said no", AdminApproval.needed(OAuthProvider.Microsoft, "access_denied", "AADSTS65004: User declined to consent to access the app."))
        assertFalse(AdminApproval.needed(OAuthProvider.Microsoft, "invalid_grant", "AADSTS70008: The provided authorization code has expired"))
        assertFalse("a longer number is another code", AdminApproval.needed(OAuthProvider.Microsoft, "invalid_grant", "AADSTS650011: x"))
        assertFalse(AdminApproval.needed(OAuthProvider.Google, "consent_required", ""))
    }

    @Test fun onlyAFirstSignInAsksTheAdministrator() {
        val body = """{"error":"invalid_grant","error_description":"AADSTS65001: The user or administrator has not consented to use the application."}"""
        assertEquals(TokenOutcome.NeedsAdmin, MailOAuth.parseToken(400, body, 0, first = OAuthProvider.Microsoft))
        assertEquals("a renewal asks the person first", TokenOutcome.SignInAgain, MailOAuth.parseToken(400, body, 0))
    }

    @Test fun theAddressIsTheOneForAdministrators() {
        val u = AdminApproval.url(ms, send = true).toHttpUrl()
        assertEquals("login.microsoftonline.com", u.host)
        assertEquals("common is refused there", "/organizations/v2.0/adminconsent", u.encodedPath)
        assertEquals(MailOAuth.MS_CLIENT, u.queryParameter("client_id"))
        assertEquals(MailOAuth.REDIRECT_MS, u.queryParameter("redirect_uri"))
        assertEquals("${MailOAuth.MS_IMAP} ${MailOAuth.MS_SMTP} offline_access", u.queryParameter("scope"))
        assertEquals("${MailOAuth.MS_IMAP} offline_access", AdminApproval.url(ms, send = false).toHttpUrl().queryParameter("scope"))
        assertEquals("/contoso.example/v2.0/adminconsent", AdminApproval.url(ms.copy(tenant = "contoso.example"), false).toHttpUrl().encodedPath)
        assertEquals("/organizations/v2.0/adminconsent", AdminApproval.url(ms.copy(tenant = "consumers"), false).toHttpUrl().encodedPath)
    }

    @Test fun theMessageSaysWhatIsAskedAndNothingMore() {
        val m = AdminApproval.message(ms, "me@contoso.example", send = false)
        assertTrue(m, listOf("me@contoso.example", MailOAuth.MS_CLIENT, "IMAP.AccessAsUser.All", AdminApproval.url(ms, false)).all { it in m })
        assertFalse("SMTP.Send" in m)
        assertTrue("SMTP.Send" in AdminApproval.message(ms, "me@contoso.example", send = true))
    }

    @Test fun onlyAnAccountOfAnOrganisationHasAnAdministrator() {
        assertFalse(AdminApproval.possible("me@outlook.com")); assertTrue(AdminApproval.possible("me@contoso.example"))
    }
}
