package app.caboose.net

import app.caboose.mail.PlainBox
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import app.caboose.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.net.Socket

class OpenRouterTest {
    @After fun reset() { ServiceBuild.base = "" }
    private val http = OkHttpClient()

    @Test fun thePageGetsTheChallengeTheLimitAndTheWayBack() {
        // From RFC 7636, appendix B.
        val u = OpenRouter.page(Pkce.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"), 25, "http://localhost:51423/signed-in", "st").toHttpUrl()
        assertEquals("https://openrouter.ai/auth", "${u.scheme}://${u.host}${u.encodedPath}")
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", u.queryParameter("code_challenge")); assertEquals("S256", u.queryParameter("code_challenge_method"))
        assertEquals("25", u.queryParameter("limit")); assertEquals("st", u.queryParameter("state")); assertEquals("http://localhost:51423/signed-in", u.queryParameter("callback_url"))
        assertFalse("the verifier stays here", "dBjftJeZ4CVP" in u.toString())
    }
    @Test fun withoutAListenerThePageIsAskedForACode() {
        val u = OpenRouter.page("c", 10, null, "st").toHttpUrl()
        assertNull(u.queryParameter("callback_url")); assertNull("the page would not send it back", u.queryParameter("state"))
    }
    @Test fun everySignInHasItsOwnSecrets() { assertNotEquals(Pkce.verifier(), Pkce.verifier()); assertNotEquals(Pkce.state(), Pkce.state()) }

    @Test fun onlyAnAnswerWithOurStateIsUsed() {
        assertEquals(SignInReply.Code("abc"), SignInReply.of("/signed-in?code=abc&state=s1", "s1"))
        assertEquals(SignInReply.Stranger, SignInReply.of("/signed-in?code=abc&state=other", "s1"))
        assertEquals(SignInReply.Stranger, SignInReply.of("/signed-in?code=abc", "s1"))
        assertEquals(SignInReply.Stranger, SignInReply.of("/signed-in?code=abc&state=", ""))
        // OpenRouter sends no state when the person says no.
        assertEquals(SignInReply.Denied, SignInReply.of("/signed-in?error=access_denied", "s1")); assertEquals(SignInReply.Denied, SignInReply.of("/signed-in", "s1"))
        assertFalse("abc" in SignInReply.Code("abc").toString())
    }

    private fun get(url: String) = http.newCall(Request.Builder().url(url).build()).execute().use { it.code to it.body.string() }

    @Test fun theListenerTakesOneAnswerAndCloses() = runBlocking {
        val l = Loopback.open()!!; val port = l.port
        assertEquals("http://localhost:$port/signed-in", l.callback)
        val got = async(kotlinx.coroutines.Dispatchers.IO) { l.one("<p>done</p>") }
        // A connection that never says anything, as browsers open them, and a request for an icon do not count.
        val idle = Socket(InetAddress.getByName("127.0.0.1"), port)
        assertEquals(404, get("http://127.0.0.1:$port/favicon.ico").first); assertFalse(got.isCompleted)
        assertEquals(200 to "<p>done</p>", get("http://127.0.0.1:$port/signed-in?code=c&state=s"))
        idle.close()
        assertEquals("/signed-in?code=c&state=s", withTimeout(20_000) { got.await() })
        assertTrue("closed after one", runCatching { Socket(InetAddress.getByName("127.0.0.1"), port).close() }.isFailure)
        assertNotNull("the port is free again, so a closed app can go on", Loopback.open(port)?.also { it.close() })
    }
    @Test fun theListenerIsNotOnTheNetwork() {
        val l = Loopback.open()!!
        val lan = java.net.NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }.firstOrNull { !it.isLoopbackAddress && it is java.net.Inet4Address }
        if (lan != null) assertTrue(runCatching { Socket().use { it.connect(java.net.InetSocketAddress(lan, l.port), 500) } }.isFailure)
        l.close()
    }
    @Test fun givingUpEndsTheWait() = runBlocking {
        val l = Loopback.open()!!
        val got = async(kotlinx.coroutines.Dispatchers.IO, kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { l.one("") }
        l.close(); assertNull(withTimeout(5_000) { got.await() })
    }
    @Test fun aPortThatIsTakenGivesNoListener() { val l = Loopback.open()!!; assertNull(Loopback.open(l.port)); l.close() }

    @Test fun theCodeIsTradedWithTheVerifierAndNoSecret() = MockWebServer().use { s ->
        s.enqueue(MockResponse().setBody("""{"key":"sk-or-v1-x","user_id":"u"}"""))
        assertEquals("sk-or-v1-x", runBlocking { OpenRouter.key(http, s.url("/api").toString(), "code1", "ver1") })
        val r = s.takeRequest(); assertEquals("/api/v1/auth/keys", r.path); assertNull(r.getHeader("Authorization"))
        assertEquals("""{"code":"code1","code_verifier":"ver1","code_challenge_method":"S256"}""", r.body.readUtf8())
    }
    @Test fun aRefusedCodeSaysSoAndLeaksNothing() = MockWebServer().use { s ->
        s.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":{"message":"Invalid code secretcode"}}""")); s.enqueue(MockResponse().setResponseCode(502)); s.enqueue(MockResponse().setBody("{}"))
        fun why() = runBlocking { runCatching { OpenRouter.key(http, s.url("/api").toString(), "secretcode", "v") }.exceptionOrNull() as OAuthException }
        assertEquals("OpenRouter did not take the code. It works once and for ten minutes. Start again.", why().message)
        assertEquals(OAuthException.Kind.Network, why().kind); assertEquals("OpenRouter sent no key. Start again.", why().message)
    }

    @Test fun aPastedCodeOrAddressWorks() {
        assertEquals("abcdef123456", OpenRouter.pasted(" abcdef123456\n")); assertEquals("abcdef123456", OpenRouter.pasted("http://localhost:4000/signed-in?code=abcdef123456&state=x"))
        listOf("", "two words here", "http://localhost:4000/signed-in", "abc").forEach { assertNull(it, OpenRouter.pasted(it)) }
    }
    @Test fun theAccountTellsLimitCreditAndABadKeyApart() {
        fun ask(r: MockResponse) = MockWebServer().use { s -> s.enqueue(r); runBlocking { OpenRouter.account(http, s.url("/api").toString(), "k") } }
        assertEquals(OpenRouter.Asked(false, OpenRouter.Account(10.0, 8.4, true)), ask(MockResponse().setBody("""{"data":{"limit":10,"limit_remaining":8.4,"is_free_tier":true}}""")))
        assertEquals(OpenRouter.Asked(false, OpenRouter.Account(null, null, false)), ask(MockResponse().setBody("""{"data":{"limit":null,"limit_remaining":null}}""")))
        assertEquals(OpenRouter.Asked(true, null), ask(MockResponse().setResponseCode(401)))
        assertEquals("a fault is no refusal", OpenRouter.Asked(false, null), ask(MockResponse().setResponseCode(500)))
        assertTrue(OpenRouter.Account(10.0, 0.0, false).spent); assertFalse(OpenRouter.Account(null, null, false).spent)
        assertEquals("$10", OpenRouter.dollars(10.0)); assertEquals("$8.40", OpenRouter.dollars(8.4))
    }

    @Test fun aWaitingSignInOutlivesTheAppButNotForLong() {
        val kv = app.caboose.mail.MapKv()
        val p = PendingModelSignIn("s", "verifier", 4000, 10, at = 1_000)
        PendingStore(kv, PlainBox()).put(p)
        assertEquals(p, PendingStore(kv, PlainBox()).get(2_000)); assertNull(PendingStore(kv, PlainBox()).get(1_001 + PendingStore.TTL_MS))
        PendingStore(kv, PlainBox()).clear(); assertNull(PendingStore(kv, PlainBox()).get(2_000)); assertFalse("verifier" in p.toString())
    }
}
