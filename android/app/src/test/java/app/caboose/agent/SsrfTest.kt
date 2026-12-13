package app.caboose.agent

import app.caboose.net.RhException
import org.junit.Assert.*
import org.junit.Test

class SsrfTest {
    private fun refused(url: String) = try { Ssrf.check(url); false } catch (e: RhException) { true }

    @Test fun refusesOtherSchemes() {
        listOf("file:///etc/passwd", "ftp://example.com/x", "javascript:alert(1)", "gopher://example.com", "example.com").forEach { assertTrue(it, refused(it)) }
    }

    @Test fun allowsAnyHttpAddressIncludingPrivateOnes() {
        listOf("https://example.com/a?b=1", "http://example.com:8080/", "http://192.168.1.10/", "http://localhost:3000/", "http://100.64.0.1/", "http://nas.lan/", "http://user:pw@example.com/")
            .forEach { assertFalse(it, refused(it)) }
    }
}
