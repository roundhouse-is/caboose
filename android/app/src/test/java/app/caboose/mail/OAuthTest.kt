package app.caboose.mail

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody

import app.caboose.net.Pkce
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class OAuthTest {
    private val google = OAuthClient(OAuthProvider.Google, "client-g")
    private val ms = OAuthClient(OAuthProvider.Microsoft, "client-m", "contoso.example")

    @Test fun pkceChallengeIsS256OfTheVerifier() {
        // RFC 7636 appendix B
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", Pkce.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
        assertTrue(Pkce.verifier().length >= 43)
    }

    @Test fun theBuiltInClientIsUsedUntilTheUserTypesTheirOwn() {
        assertEquals("ours", MailOAuth.clientId(OAuthProvider.Google, "", google = "ours"))
        assertEquals(MailOAuth.MS_CLIENT, MailOAuth.clientId(OAuthProvider.Microsoft, MailPrefs(googleClientId = "mine")))
        assertEquals("mine", MailOAuth.clientId(OAuthProvider.Google, MailPrefs(googleClientId = "mine")))
    }

    @Test fun googleUrlAsksOfflineAndForConsent() {
        val u = MailOAuth.authUrl(google, "CH", "ST", send = false, loginHint = "me@gmail.example").toHttpUrl()
        assertEquals("accounts.google.com", u.host)
        assertEquals("S256", u.queryParameter("code_challenge_method")); assertEquals("CH", u.queryParameter("code_challenge"))
        assertEquals("ST", u.queryParameter("state")); assertEquals("code", u.queryParameter("response_type"))
        assertEquals("is.roundhouse.caboose:/oauth", u.queryParameter("redirect_uri"))
        assertEquals("https://mail.google.com/", u.queryParameter("scope"))
        assertEquals("offline", u.queryParameter("access_type")); assertEquals("consent", u.queryParameter("prompt"))
        assertEquals("client-g", u.queryParameter("client_id")); assertNull(u.queryParameter("client_secret"))
    }

    @Test fun microsoftRedirectHasTwoSlashesAndGoogleKeepsOne() {
        assertEquals("is.roundhouse.caboose://oauth", MailOAuth.authUrl(ms, "c", "s", false).toHttpUrl().queryParameter("redirect_uri"))
        assertEquals("is.roundhouse.caboose:/oauth", MailOAuth.redirect(OAuthProvider.Google))
        assertEquals("is.roundhouse.caboose://oauth", MailOAuth.redirect(OAuthProvider.Microsoft))
        assertEquals("abc", MailOAuth.parseRedirect("is.roundhouse.caboose://oauth?code=abc&state=x").code)
    }

    @Test fun microsoftUsesTheUsersTenantAndCommonWhenBlank() {
        assertTrue(MailOAuth.authUrl(ms, "c", "s", false).startsWith("https://login.microsoftonline.com/contoso.example/oauth2/v2.0/authorize?"))
        assertTrue(MailOAuth.authUrl(ms.copy(tenant = ""), "c", "s", false).contains("/common/oauth2/v2.0/authorize"))
        assertEquals("https://login.microsoftonline.com/common/oauth2/v2.0/token", MailOAuth.tokenEndpoint(OAuthProvider.Microsoft, " "))
        assertFalse(MailOAuth.validTenant("a/b")); assertFalse(MailOAuth.validTenant("a b")); assertTrue(MailOAuth.validTenant("")); assertTrue(MailOAuth.validTenant("0000-aaaa.example"))
    }

    @Test fun sendScopeOnlyWhenAsked() {
        assertEquals(listOf(MailOAuth.MS_IMAP, "offline_access"), MailOAuth.scopes(OAuthProvider.Microsoft, false))
        assertEquals(listOf(MailOAuth.MS_IMAP, MailOAuth.MS_SMTP, "offline_access"), MailOAuth.scopes(OAuthProvider.Microsoft, true))
        assertFalse(MailOAuth.authUrl(ms, "c", "s", false).toHttpUrl().queryParameter("scope")!!.contains("SMTP"))
        assertTrue(MailOAuth.authUrl(ms, "c", "s", true).toHttpUrl().queryParameter("scope")!!.contains("SMTP.Send"))
        assertTrue(MailOAuth.covers(OAuthProvider.Microsoft, MailOAuth.MS_IMAP, false))
        assertFalse(MailOAuth.covers(OAuthProvider.Microsoft, MailOAuth.MS_IMAP, true))
        assertTrue(MailOAuth.covers(OAuthProvider.Google, "https://mail.google.com/", true))
    }

    @Test fun redirectParsing() {
        val r = MailOAuth.parseRedirect("is.roundhouse.caboose:/oauth?code=4%2Fabc&state=xyz")
        assertEquals("4/abc", r.code); assertEquals("xyz", r.state); assertEquals("", r.error)
        assertEquals("access_denied", MailOAuth.parseRedirect("is.roundhouse.caboose:/oauth?error=access_denied&state=xyz").error)
        assertEquals("", MailOAuth.parseRedirect("is.roundhouse.caboose:/oauth").state)
    }

    @Test fun tokenExpiryDecision() {
        val now = 1_000_000L
        assertEquals(TokenPlan.Step.Use, TokenPlan.decide(now + 600_000, now, true))
        assertEquals(TokenPlan.Step.Refresh, TokenPlan.decide(now + 60_000, now, true))
        assertEquals(TokenPlan.Step.Refresh, TokenPlan.decide(now - 1, now, true))
        assertEquals(TokenPlan.Step.Refresh, TokenPlan.decide(0, now, true))
        assertEquals(TokenPlan.Step.SignIn, TokenPlan.decide(now - 1, now, false))
        assertEquals(TokenPlan.Step.Use, TokenPlan.decide(now + 600_000, now, false))
    }

    @Test fun tokenReplyParsing() {
        val ok = MailOAuth.parseToken(200, """{"access_token":"A","expires_in":3599,"scope":"s","token_type":"Bearer"}""", 1000, prevRefresh = "R0") as TokenOutcome.Ok
        assertEquals("A", ok.access); assertEquals("R0", ok.refresh); assertEquals(1000 + 3_599_000, ok.expiresAt)
        val rotated = MailOAuth.parseToken(200, """{"access_token":"A","refresh_token":"R1","expires_in":"3600"}""", 0, "R0") as TokenOutcome.Ok
        assertEquals("R1", rotated.refresh)
        assertFalse(ok.toString().contains("A") && ok.toString().contains("R0"))
    }

    @Test fun invalidGrantMeansSignInAgain() {
        assertEquals(TokenOutcome.SignInAgain, MailOAuth.parseToken(400, """{"error":"invalid_grant","error_description":"Token has been expired or revoked."}""", 0))
        assertEquals(TokenOutcome.SignInAgain, MailOAuth.parseToken(400, """{"error":"interaction_required"}""", 0))
        assertEquals(TokenOutcome.SignInAgain, MailOAuth.parseToken(400, """{"error":"invalid_grant"}""", 0, "R"))
    }

    @Test fun otherFailuresAreNotSignInAgain() {
        assertTrue(MailOAuth.parseToken(401, """{"error":"invalid_client"}""", 0) is TokenOutcome.Config)
        assertTrue(MailOAuth.parseToken(400, """{"error":"invalid_request","error_description":"client_secret is missing."}""", 0).let { it is TokenOutcome.Config && it.line.contains("secret") })
        assertTrue(MailOAuth.parseToken(503, "oops", 0) is TokenOutcome.Transient)
        assertTrue(MailOAuth.parseToken(429, "{}", 0) is TokenOutcome.Transient)
        assertTrue(MailOAuth.parseToken(400, "not json", 0) is TokenOutcome.Config)
        assertTrue(MailOAuth.parseToken(200, "{}", 0) is TokenOutcome.Config)
    }

    @Test fun googleExplanationNamesTestingMode() {
        assertTrue(MailOAuth.explain(OAuthProvider.Google).contains("Testing mode"))
        assertTrue(MailOAuth.explain(OAuthProvider.Google).contains("7 days"))
        assertFalse(MailOAuth.explain(OAuthProvider.Microsoft).contains("Testing"))
    }

    // ---- MailTokens on a core with a stub token endpoint ----

    private fun core(a: MailAccount, store: (MailPrefs) -> MailPrefs = { it }): MailCore {
        val c = MailCore(MailAuthStore(MapKv(), PlainBox()), MailStore(MapKv()), MailSecrets())
        c.connect(a); c.store.update(store); return c
    }

    private fun acct(expires: Long, refresh: String = "R") = MailAccount(kind = AccountKind.imap_oauth, address = "me@example.test", imapHost = "i", smtpHost = "s", secret = "OLD", oauth = "google", refresh = refresh, expiresAt = expires, scope = "https://mail.google.com/")

    private fun http(code: Int, body: String, hits: IntArray = IntArray(1)) = okhttp3.OkHttpClient.Builder().addInterceptor { ch ->
        hits[0]++
        okhttp3.Response.Builder().request(ch.request()).protocol(okhttp3.Protocol.HTTP_1_1).code(code).message("x")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }.build()

    @Test fun freshTokenIsNotRefreshed() {
        val hits = IntArray(1)
        val c = core(acct(10_000_000), { it.copy(googleClientId = "id") })
        assertEquals("OLD", MailTokens(c, http(500, "", hits)) { 1_000 }.fresh().secret)
        assertEquals(0, hits[0])
    }

    @Test fun nearlyEndedTokenIsRefreshedAndSaved() {
        val c = core(acct(1_050), { it.copy(googleClientId = "id") })
        val a = MailTokens(c, http(200, """{"access_token":"NEW","expires_in":3600}""")) { 1_000 }.fresh()
        assertEquals("NEW", a.secret); assertEquals("R", a.refresh); assertEquals(1_000 + 3_600_000, a.expiresAt)
        assertEquals("NEW", c.auth.get()!!.secret)
    }

    @Test fun invalidGrantKeepsRulesAndShowsSignIn() {
        val c = core(acct(0), { it.copy(googleClientId = "id", rules = listOf(WatchRule("r", "x", from = "a")), reminders = listOf(Reminder("m", "<a@b>", "p@q.example", 1))) })
        val e = runCatching { MailTokens(c, http(400, """{"error":"invalid_grant"}""")) { 1_000 }.fresh() }.exceptionOrNull() as MailException
        assertEquals(Fault.SignInAgain, e.fault)
        assertEquals(MailState.NeedsSignIn, MailState.of(e.fault))
        assertTrue(c.store.value.signInNote.contains("Testing mode"))
        assertEquals(1, c.store.value.rules.size); assertEquals(1, c.store.value.reminders.size)
    }

    @Test fun networkTroubleIsOfflineNotSignedOut() {
        val c = core(acct(0), { it.copy(googleClientId = "id") })
        val e = runCatching { MailTokens(c, http(503, "")) { 1_000 }.fresh() }.exceptionOrNull() as MailException
        assertEquals(Fault.Offline, e.fault)
        assertEquals("The sign-in service is unavailable (503).", e.message)
        assertEquals("", c.store.value.signInNote)
    }

    @Test fun missingRefreshOrClientNeedsSignIn() {
        val noRefresh = core(acct(0, refresh = ""), { it.copy(googleClientId = "id") })
        assertEquals(Fault.SignInAgain, (runCatching { MailTokens(noRefresh, http(200, "{}")) { 1_000 }.fresh() }.exceptionOrNull() as MailException).fault)
        val noClient = core(acct(0))
        assertEquals(Fault.SignInAgain, (runCatching { MailTokens(noClient, http(200, "{}")) { 1_000 }.fresh() }.exceptionOrNull() as MailException).fault)
    }

    @Test fun passwordAccountPassesThrough() {
        val c = core(MailAccount(address = "me@example.test", imapHost = "i", smtpHost = "s", secret = "pw"))
        assertEquals("pw", MailTokens(c, http(500, "")) { 1 }.fresh().secret)
    }

    @Test fun recordNeverPrintsTokens() {
        val a = acct(1).copy(secret = "ACCESS-VALUE", refresh = "REFRESH-VALUE")
        assertFalse(a.toString().contains("VALUE"))
        assertFalse(PendingSignIn("st", "VERIFIER", "google", "me@example.test", false, 0).toString().contains("VERIFIER"))
    }

    @Test fun oauthAccountSurvivesTheSealedStoreAndPendingIsOneUse() {
        val kv = MapKv(); val s = MailAuthStore(kv, PlainBox()); val p = MailPending(kv, PlainBox())
        s.put(acct(5)); assertEquals("R", s.get()!!.refresh); assertEquals(AccountKind.imap_oauth, s.get()!!.kind)
        p.put(PendingSignIn("st", "v", "google", "me@example.test", true, 1))
        assertNull(p.take("other")); assertEquals("v", p.take("st")!!.verifier); assertNull(p.take("st"))
    }

    @Test fun oauthRefusalIsSignInAgain() {
        assertEquals(Fault.SignInAgain, Faults.oauthRefusal("A1 NO [AUTHENTICATIONFAILED] Invalid credentials").fault)
        assertEquals(Fault.Slow, Faults.oauthRefusal("A1 NO [LIMIT] too many").fault)
    }
}

class GoogleMailScopeTest {
    private fun g(id: String) = OAuthClient(OAuthProvider.Google, id)

    @Test fun ourClientAsksForTheMailScopeOnlyForAnAccountThatHasIt() {
        assertFalse(MailOAuth.mayAsk(g("ours"), connected = false, google = "ours"))
        assertFalse("also when the id was typed", MailOAuth.mayAsk(g(" ours "), connected = false, google = "ours"))
        assertTrue(MailOAuth.mayAsk(g("ours"), connected = true, google = "ours"))
        assertTrue(MailOAuth.mayAsk(g("mine"), connected = false, google = "ours"))
        assertTrue(MailOAuth.mayAsk(OAuthClient(OAuthProvider.Microsoft, MailOAuth.MS_CLIENT), connected = false))
    }

    @Test fun aBuildWithoutAClientOfOursAsksOnlyWithOneOfTheUser() {
        val none = MailOAuth.clientId(OAuthProvider.Google, "", google = ""); assertEquals("", none)
        for (connected in listOf(false, true)) { assertFalse(MailOAuth.mayAsk(g(none), connected, google = "")); assertTrue(MailOAuth.mayAsk(g("mine"), connected, google = "")) }
    }
}
