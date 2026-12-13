package app.caboose.browser

import app.caboose.net.RhException
import org.junit.Assert.*
import org.junit.Test

class BrowserPolicyTest {
    private fun btn(text: String, type: String = "", form: Boolean = false, tag: String = "button", formText: String = "") =
        El(1, tag, type, text, form = form, formText = formText)

    @Test fun sensitiveButtonsAreClassified() {
        assertEquals(Act.Buy, BrowserPolicy.classify(btn("Place order", "submit", true)))
        assertEquals(Act.Buy, BrowserPolicy.classify(btn("Pay now")))
        assertEquals(Act.Delete, BrowserPolicy.classify(btn("Delete account")))
        assertEquals(Act.Send, BrowserPolicy.classify(btn("Send message")))
        assertEquals(Act.Post, BrowserPolicy.classify(btn("Publish")))
        assertEquals(Act.Submit, BrowserPolicy.classify(btn("Save", "submit", true)))
        assertEquals(Act.Submit, BrowserPolicy.classify(btn("Proceed", form = true)))
    }

    @Test fun readsAndNavigationDoNotAsk() {
        assertNull(BrowserPolicy.classify(El(2, "a", text = "Fares", href = "https://example.org/fares")))
        assertNull(BrowserPolicy.classify(btn("Show more")))
        assertNull(BrowserPolicy.classify(El(3, "input", "text", name = "q", form = true)))
        assertNull(BrowserPolicy.classify(btn("Search", "submit", true)))
    }

    @Test fun aLinkCalledDeleteStillAsks() {
        assertEquals(Act.Delete, BrowserPolicy.classify(El(4, "a", text = "Delete this", href = "https://example.org/d")))
    }

    @Test fun passwordsAndCodesAreNotTyped() {
        assertFalse(BrowserPolicy.mayType(El(1, "input", "password")))
        assertFalse(BrowserPolicy.mayType(El(1, "input", "text", secret = true)))
        assertFalse(BrowserPolicy.mayType(btn("Save", "submit")))
        assertTrue(BrowserPolicy.mayType(El(1, "input", "text", name = "q")))
    }

    @Test fun secretsAreFoundByTypeAndName() {
        val s = Snapshots.parse("""{"title":"t","url":"u","text":"x","els":[
            {"i":0,"tag":"input","type":"password","text":"hunter2","name":"pw"},
            {"i":1,"tag":"input","type":"text","name":"otp_code","text":"123456"},
            {"i":2,"tag":"input","type":"text","name":"q","text":"trains"}]}""")!!
        assertTrue(s.els[0].secret); assertEquals("", s.els[0].text)
        assertTrue(s.els[1].secret); assertEquals("", s.els[1].text)
        assertFalse(s.els[2].secret)
        assertFalse(PageText.wrap("u", "t", "x", s.els).contains("hunter2"))
    }

    @Test fun changedValuesChangeTheFingerprint() {
        val a = btn("Place order", "submit", true, formText = "Total 9.50")
        assertEquals(BrowserPolicy.fingerprint(a), BrowserPolicy.fingerprint(a.copy()))
        assertNotEquals(BrowserPolicy.fingerprint(a), BrowserPolicy.fingerprint(a.copy(formText = "Total 95.00")))
        assertNotEquals(BrowserPolicy.fingerprint(a), BrowserPolicy.fingerprint(a.copy(text = "Place order now")))
    }

    // ---- allow-list ----

    @Test fun siteListMatchesHostAndSubdomainsOnly() {
        val l = setOf("example.org")
        assertTrue(SiteList.allows(l, "example.org"))
        assertTrue(SiteList.allows(l, "www.Example.org."))
        assertFalse(SiteList.allows(l, "badexample.org"))
        assertFalse(SiteList.allows(l, "example.org.evil.net"))
        assertFalse(SiteList.allows(emptySet(), "example.org"))
    }

    @Test fun siteEntriesAreNormalised() {
        assertEquals("example.org", SiteList.host("https://Example.org/path?q=1"))
        assertEquals("example.org", SiteList.host(" example.org "))
        assertNull(SiteList.host("localhost"))
        assertNull(SiteList.host(""))
    }

    // ---- URL guard ----

    private fun refused(u: String) = try { BrowserUrl.check(u); false } catch (e: RhException) { true }

    @Test fun onlyHttpAndHttpsAreOpened() {
        assertFalse(refused("https://example.org/a"))
        assertFalse(refused("http://192.168.1.1:8080/"))
        assertFalse(refused("http://localhost:3000/"))
        assertFalse(refused("http://host.tailnet.example/"))
        assertTrue(refused("javascript:alert(1)"))
        assertTrue(refused("file:///etc/passwd"))
        assertTrue(refused("intent://x#Intent;end"))
        assertTrue(refused("data:text/html,hi"))
        assertTrue(refused("not a url"))
    }
}
