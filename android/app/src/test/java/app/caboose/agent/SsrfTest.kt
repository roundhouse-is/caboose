package app.caboose.agent

import app.caboose.net.RhException
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress

class SsrfTest {
    private fun ip(vararg b: Int) = InetAddress.getByAddress(ByteArray(b.size) { b[it].toByte() })
    private fun ip6(s: String) = InetAddress.getByName(s)
    private fun refused(url: String, to: List<InetAddress> = listOf(ip(93, 184, 216, 34))): Boolean =
        try { Ssrf.check(url) { to }; false } catch (e: RhException) { true }

    @Test fun blocksPrivateAndSpecialV4() {
        listOf(
            ip(127, 0, 0, 1), ip(10, 1, 2, 3), ip(172, 16, 0, 1), ip(172, 31, 255, 255), ip(192, 168, 1, 1),
            ip(169, 254, 169, 254), ip(100, 64, 0, 1), ip(100, 100, 100, 100), ip(0, 0, 0, 0), ip(224, 0, 0, 1), ip(255, 255, 255, 255), ip(198, 18, 0, 1),
        ).forEach { assertTrue("$it", Ssrf.blocked(it)) }
    }

    @Test fun allowsPublicV4() {
        listOf(ip(93, 184, 216, 34), ip(8, 8, 8, 8), ip(172, 32, 0, 1), ip(100, 63, 0, 1), ip(100, 128, 0, 1)).forEach { assertFalse("$it", Ssrf.blocked(it)) }
    }

    @Test fun blocksPrivateV6AndMappedV4() {
        listOf("::1", "fe80::1", "fc00::1", "fd12:3456::1", "::ffff:127.0.0.1", "::ffff:10.0.0.1", "::ffff:100.64.0.1", "::").forEach { assertTrue(it, Ssrf.blocked(ip6(it))) }
        assertFalse(Ssrf.blocked(ip6("2606:4700:4700::1111")))
        assertFalse(Ssrf.blocked(ip6("::ffff:8.8.8.8")))
    }

    @Test fun refusesOtherSchemesAndLogins() {
        listOf("file:///etc/passwd", "ftp://example.com/x", "javascript:alert(1)", "gopher://example.com", "example.com", "http://user:pw@example.com/").forEach { assertTrue(it, refused(it)) }
    }

    @Test fun refusesLocalNames() {
        listOf("http://localhost/", "http://LOCALHOST:8080/", "http://printer.local/", "http://nas.lan/", "http://x.internal/", "http://localhost./").forEach { assertTrue(it, refused(it)) }
    }

    @Test fun refusesLiteralsAndNamesThatResolvePrivate() {
        assertTrue(refused("http://127.0.0.1:8080/", listOf(ip(127, 0, 0, 1))))
        assertTrue(refused("http://[::1]/", listOf(ip6("::1"))))
        assertTrue(refused("http://169.254.169.254/latest/meta-data", listOf(ip(169, 254, 169, 254))))
        assertTrue(refused("http://rebind.example.com/", listOf(ip(93, 184, 216, 34), ip(192, 168, 0, 5))))
    }

    @Test fun refusesUnresolvable() {
        assertTrue(try { Ssrf.check("https://nope.example/") { throw java.net.UnknownHostException() }; false } catch (e: RhException) { true })
        assertTrue(refused("https://empty.example/", emptyList()))
    }

    @Test fun allowsPublicHttpAndHttps() {
        assertEquals("https://example.com/a?b=1", Ssrf.check("https://example.com/a?b=1") { listOf(ip(93, 184, 216, 34)) }.toString())
        assertFalse(refused("http://example.com:8080/"))
    }
}
