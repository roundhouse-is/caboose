package app.caboose.agent

import app.caboose.browser.BrowserUrl
import app.caboose.net.RhException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class SsrfTest {
    private fun refused(url: String) = try { Ssrf.check(url); false } catch (e: RhException) { true }

    @Test fun refusesOtherSchemes() {
        listOf("file:///etc/passwd", "ftp://example.com/x", "javascript:alert(1)", "gopher://example.com").forEach { assertTrue(it, refused(it)) }
    }

    /** `bare-address.json`, which the iPhone app reads too. People and models leave the beginning out. */
    @Test fun anAddressWithoutItsBeginningIsReadAsHttps() {
        val v = Json.parseToJsonElement(javaClass.getResource("/bare-address.json")!!.readText()).jsonObject
        val read = v["read"]!!.jsonArray.map { c -> c.jsonArray.map { it.jsonPrimitive.content } }; val refused = v["refused"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(9, read.size); assertEquals(17, refused.size)
        for (check in listOf(Ssrf::check, BrowserUrl::check)) {
            for ((given, want) in read) assertEquals(given, want.toHttpUrl(), runCatching { check(given) }.getOrNull())
            for (given in refused) assertTrue(given, runCatching { check(given) }.exceptionOrNull() is RhException)
        }
        val results = v["results"]!!.jsonPrimitive.content
        assertEquals(WebPages.RESULTS, runBlocking { WebPages.read(JsonObject(mapOf("url" to JsonPrimitive(results))), 4_000) })
    }

    @Test fun refusesALoginInTheAddress() {
        listOf("http://user:pw@example.com/", "https://user@example.com/", "https://bank.example@192.168.1.1/").forEach { assertTrue(it, refused(it)) }
    }

    @Test fun refusesALoginThatARedirectNames() {
        val web = app.caboose.MockWebServer(); web.start()
        try {
            web.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(302).setHeader("Location", "http://u:p@127.0.0.1:1/b"))
            val e = runCatching { runBlocking { Web.page(web.url("/login-redirect").toString()) } }.exceptionOrNull()
            assertTrue("$e", e?.message.orEmpty().contains("login"))
        } finally { web.shutdown() }
    }

    @Test fun allowsAnyHttpAddressIncludingPrivateOnes() {
        listOf("https://example.com/a?b=1", "http://example.com:8080/", "http://192.168.1.10/", "http://localhost:3000/", "http://100.64.0.1/", "http://nas.lan/")
            .forEach { assertFalse(it, refused(it)) }
    }
}
