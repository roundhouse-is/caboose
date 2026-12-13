package app.caboose.agent

import app.caboose.net.RhException
import org.junit.Assert.*
import org.junit.Test

class SsrfTest {
    private fun refused(url: String) = try { Ssrf.check(url); false } catch (e: RhException) { true }

    @Test fun refusesOtherSchemes() {
        listOf("file:///etc/passwd", "ftp://example.com/x", "javascript:alert(1)", "gopher://example.com", "example.com").forEach { assertTrue(it, refused(it)) }
    }

    @Test fun refusesALoginInTheAddress() {
        listOf("http://user:pw@example.com/", "https://user@example.com/", "https://bank.example@192.168.1.1/").forEach { assertTrue(it, refused(it)) }
    }

    @Test fun refusesALoginThatARedirectNames() {
        val web = app.caboose.MockWebServer(); web.start()
        try {
            web.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(302).setHeader("Location", "http://u:p@127.0.0.1:1/b"))
            val e = runCatching { kotlinx.coroutines.runBlocking { Web.page(web.url("/login-redirect").toString()) } }.exceptionOrNull()
            assertTrue("$e", e?.message.orEmpty().contains("login"))
        } finally { web.shutdown() }
    }

    @Test fun allowsAnyHttpAddressIncludingPrivateOnes() {
        listOf("https://example.com/a?b=1", "http://example.com:8080/", "http://192.168.1.10/", "http://localhost:3000/", "http://100.64.0.1/", "http://nas.lan/")
            .forEach { assertFalse(it, refused(it)) }
    }
}
