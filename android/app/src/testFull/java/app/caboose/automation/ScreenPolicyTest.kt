package app.caboose.automation

import app.caboose.browser.Secret
import app.caboose.browser.Act
import org.junit.Assert.*
import org.junit.Test

class ScreenPolicyTest {
    private val own = "is.roundhouse.caboose"
    private fun el(label: String, kind: String = "button", value: String = "", id: String = "", near: String = "", secret: Secret? = null) = ScreenEl(0, kind, label, value, id, secret, near = near)
    private fun shot(vararg items: Any, pkg: String = "org.example", title: String = "") = Shot(pkg, "Example", title, items.toList(), null, false)
    private fun classify(label: String, kind: String = "button", vararg rest: Any) = el(label, kind).let { ScreenPolicy.classify(it, shot(it, *rest)) }

    @Test fun neverAvailableApps() {
        listOf("com.android.settings" to "Settings", "com.samsung.android.settings" to "Settings", own to "Caboose", "com.x8bit.bitwarden" to "Bitwarden", "com.starlingbank.android" to "Starling",
            "de.sparkasse.app" to "S-App", "com.example.x" to "Example Bank", "com.google.android.apps.walletnfcrel" to "Google Wallet", "com.google.android.permissioncontroller" to "Permission controller",
            "com.google.android.apps.authenticator2" to "Authenticator", "com.paypal.android.p2pmobile" to "PayPal", "com.android.systemui" to "System UI").forEach { (p, l) -> assertTrue(p, ScreenPolicy.blocked(p, l, own)) }
    }

    @Test fun ordinaryAppsMayBeAdded() {
        listOf("com.android.chrome" to "Chrome", "org.mozilla.firefox" to "Firefox", "com.google.android.apps.maps" to "Maps", "com.whatsapp" to "WhatsApp", "com.android.vending" to "Play Store", "org.example.river" to "Embankment Walks")
            .forEach { (p, l) -> assertFalse(p, ScreenPolicy.blocked(p, l, own)) }
    }

    @Test fun actsThatReachTheWorldAsk() {
        assertEquals(Act.Send, classify("Send")); assertEquals(Act.Buy, classify("Buy now")); assertEquals(Act.Post, classify("Post")); assertEquals(Act.Delete, classify("Delete", "item"))
        assertEquals(Act.Submit, classify("Confirm")); assertEquals(Act.Submit, classify("Save"))
    }

    @Test fun movingAroundDoesNotAsk() {
        listOf("Home", "Search", "Show more", "Next", "Done", "Continue").forEach { assertNull(it, classify(it)) }
        assertNull(classify("Next", "button", el("Search or type URL", "field")))
    }

    @Test fun nextAsksWhenThereAreValuesToSend() = assertEquals(Act.Submit, classify("Next", "button", el("Your name", "field", "Ada")))

    @Test fun aLongRowIsJudgedByItsOpeningWords() {
        assertNull(classify("Alice Example, yesterday, Lunch on Friday? Please confirm and send me the total", "item"))
        assertEquals(Act.Buy, classify("Buy this now for a very special price that only lasts until midnight", "item"))
    }

    @Test fun enterIsFreeOnlyInASearchBox() {
        assertNull(ScreenPolicy.classifyEnter(el("Search or type URL", "field")))
        assertNull(ScreenPolicy.classifyEnter(el("", "field", id = "com.android.chrome:id/url_bar")))
        assertEquals(Act.Submit, ScreenPolicy.classifyEnter(el("Message", "field")))
    }

    @Test fun secretAndDisabledFieldsAreNotTyped() {
        assertTrue(ScreenPolicy.mayType(el("Name", "field")))
        assertFalse(ScreenPolicy.mayType(el("password, hidden", "field", secret = Secret.Password)))
        assertFalse(ScreenPolicy.mayType(el("Name", "field").copy(enabled = false)))
        assertFalse(ScreenPolicy.mayType(el("Name")))
    }

    @Test fun theCardShowsEveryValue() {
        val b = el("Place order", near = "Day pass")
        val f = ScreenPolicy.facts(b, shot("Checkout", "Total 9.50 EUR", el("Name", "field", "Ada"), el("password, hidden", "field", secret = Secret.Password), b), Act.Buy)
        assertEquals(listOf("Screen: Checkout", "Next to: Day pass", "Name: Ada", "Field: password, hidden", "Amount shown: Total 9.50 EUR"), f)
    }

    @Test fun momentsThatAreTheUsers() {
        fun a(vararg i: Any, pkg: String = "org.example") = ScreenPolicy.attention(shot(*i, pkg = pkg))
        assertEquals(Attention.Unreadable, a())
        assertEquals(Attention.Captcha, a("Verify you are human"))
        assertEquals(Attention.SignIn, a(el("x", "field", secret = Secret.Password)))
        assertEquals(Attention.Code, a(el("x", "field", secret = Secret.Code)))
        assertEquals(Attention.Payment, a(el("x", "field", secret = Secret.Card)))
        assertEquals(Attention.Payment, a("Google Play balance", pkg = "com.android.vending"))
        assertNull(a("Google Play balance"))
        assertNull(a("Hello"))
    }

    // ---- allow-list ----

    private val apps = listOf("com.android.chrome" to "Chrome", "com.google.android.apps.maps" to "Maps", "a.b" to "Simple Notes", "c.d" to "Notes", "e.f" to "Photo Editor", "g.h" to "Photo Vault")

    @Test fun namesFindOneAppOrNone() {
        fun m(s: String) = ScreenRules.match(apps, s)?.second
        assertEquals("Chrome", m("chrome")); assertEquals("Chrome", m("Google Chrome")); assertEquals("Maps", m("the maps app")); assertEquals("Notes", m("Notes")); assertEquals("Simple Notes", m("simple notes")); assertEquals("Maps", m("com.google.android.apps.maps"))
        assertNull(m("photo")); assertNull(m("Banking")); assertNull(m("")); assertNull(m("app"))
    }

    @Test fun newAppsAskFirstAndRowsAreKept() {
        var d = ScreenRules.add(ScreenData(), "a.b", "B")
        assertEquals(AppRule("a.b", "B", AppMode.Ask, false), d.apps.single())
        d = ScreenRules.add(ScreenRules.trust(ScreenRules.mode(d, "a.b", AppMode.Allowed), "a.b", true), "a.b", "B")
        assertEquals(AppRule("a.b", "B", AppMode.Allowed, true), d.apps.single())
        assertEquals(d, ScreenRules.decode(ScreenRules.encode(d)))
        assertTrue(ScreenRules.remove(d, "a.b").apps.isEmpty())
    }

    @Test fun aBrokenFileIsAnEmptyList() = assertEquals(ScreenData(), ScreenRules.decode("{nope"))

    @Test fun theToolIsDecidedWhenTheChatStarts() {
        assertTrue(ScreenRules.offers(known = false, first = true, on = true))
        assertFalse(ScreenRules.offers(known = false, first = true, on = false))
        assertFalse("switched on later", ScreenRules.offers(known = false, first = false, on = true))
        assertTrue("switched off later", ScreenRules.offers(known = true, first = false, on = false))
    }
}
