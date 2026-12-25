package app.caboose.automation

import app.caboose.bills.BankApps
import app.caboose.bills.Checks
import app.caboose.browser.Act
import app.caboose.browser.BrowserPolicy
import app.caboose.browser.El
import app.caboose.browser.Secret
import app.caboose.browser.YourTurn

/** Moments when the agent stops and the user acts. The text is the app's own, never the other app's. */
enum class Attention(val title: String, val copy: String, val retry: Boolean = false) {
    Captcha(YourTurn.Captcha),
    SignIn(YourTurn.SignIn),
    Code(YourTurn.Code),
    Payment(YourTurn.Payment),
    AndroidAsks("YOUR TURN: ANDROID ASKS", "Android is asking about a permission. Decide it yourself."),
    Unreadable("NOT READABLE", "This screen cannot be read by Caboose."),
    Stuck("STUCK", "The screen did not change. Choose what to do.", retry = true);

    constructor(t: YourTurn) : this(t.title, t.copy("screen", "hand back"))
}

object ScreenPolicy {
    private val blockedPkgs = setOf(
        "android", "com.android.systemui", "com.android.packageinstaller", "com.google.android.packageinstaller", "com.android.intentresolver",
        // Password managers and code apps.
        "com.x8bit.bitwarden", "com.bitwarden.authenticator", "com.agilebits.onepassword", "com.onepassword.android", "com.lastpass.lpandroid", "com.dashlane",
        "proton.android.pass", "com.kunzisoft.keepass.free", "com.kunzisoft.keepass.libre", "com.callpod.android_apps.keeper", "io.enpass.app", "com.siber.roboform",
        "com.azure.authenticator", "com.authy.authy", "com.beemdevelopment.aegis", "com.samsung.android.samsungpass", "com.samsung.android.authfw",
        // Money apps whose names do not say so.
        "com.google.android.apps.walletnfcrel", "com.google.android.apps.nbu.paisa.user", "com.samsung.android.spay", "com.paypal.android.p2pmobile", "com.venmo", "com.squareup.cash",
        "com.revolut.revolut", "com.transferwise.android", "de.number26.android", "co.uk.getmondo", "com.phonepe.app", "net.one97.paytm", "com.myklarna", "com.coinbase.android", "com.binance.dev", "io.metamask",
    )
    private val permissionPkgs = setOf("com.android.permissioncontroller", "com.google.android.permissioncontroller")
    private val blockedWord = Regex("(?i)(\\bbank|bank\\b|\\bbanking\\b|\\bbanque\\b|\\bbanco\\b|sparkasse|raiffeisen|\\bwallet\\b|\\bpasswords?\\b|\\bpasskeys?\\b|authenticator|keepass|1password|nordpass)")

    /** Apps the user cannot allow, so nothing on a screen can talk anyone into it. Money apps are found by name, which is a best effort. */
    fun blocked(pkg: String, label: String, own: String): Boolean {
        val p = pkg.lowercase()
        val parts = p.split('.', '_'); val words = parts.joinToString(" ")
        return p == own || p in blockedPkgs || p in permissionPkgs || "settings" in parts ||
            listOf(label, words).any { blockedWord.containsMatchIn(it) || BankApps.names.containsMatchIn(it) }
    }

    fun permissionDialog(pkg: String) = pkg in permissionPkgs

    private val chrome = setOf("com.android.chrome", "com.chrome.beta", "com.chrome.dev", "com.chrome.canary")
    private val firefox = Regex("org\\.mozilla\\.(firefox|firefox_beta|fenix|focus|klar)")
    /** Chrome and Firefox carry the line that says Android offers no direct route to them. */
    fun isBrowser(pkg: String) = pkg in chrome || firefox.matches(pkg)

    private val strong = Regex("(?i)\\b(submit|confirm|save|apply|register|sign ?up|sign ?in|log ?in|agree|accept)\\b")
    private val searchField = Regex("(?i)(search|\\burl\\b|address bar|web address|find|filter|omnibox|look up)")

    fun isSearch(e: ScreenEl) = searchField.containsMatchIn(e.label + " " + e.id.substringAfterLast('/').replace('_', ' '))

    /**
     * The word list: the last fallback, when no model answers. Null when a tap only opens, reads or moves. The words come from the other app and lean towards asking.
     * A long row is judged by its opening words, so that a mail about a payment is not itself a payment.
     */
    fun classify(e: ScreenEl, s: Shot): Act? {
        val words = if (e.kind == "button") e.label else e.label.take(40)
        val act = BrowserPolicy.classify(El(0, "button", text = words))
        if (act != Act.Submit || strong.containsMatchIn(words)) return act
        // Next, Continue and Done move between pages unless there are values to send.
        return act.takeIf { s.els.any { it.kind == "field" && !isSearch(it) } }
    }

    /** Enter in a search or address box is navigation. Anywhere else it may send what was typed. */
    fun classifyEnter(e: ScreenEl): Act? = if (isSearch(e)) null else Act.Submit

    fun consequence(a: Act): String = when (a) {
        Act.Delete -> "This cannot be undone."
        Act.Buy -> "This will place the order or take a payment."
        Act.Send -> "This will send a message."
        Act.Post -> "This will publish it."
        Act.Submit -> "This sends the values to the app."
        Act.Unsure -> a.consequence
    }

    fun mayType(e: ScreenEl) = e.kind == "field" && e.secret == null && e.enabled

    internal val money = Regex("(?i)([€$£¥₹] ?\\d[\\d.,]*|\\d[\\d.,]* ?([€$£¥₹]|\\b(eur|usd|gbp|chf|inr|jpy|cad|aud)\\b))")

    /** Every value an approval is about: the card shows these, and any change to them cancels it. */
    fun facts(e: ScreenEl, s: Shot, a: Act): List<String> = buildList {
        (s.title.takeIf { it.isNotBlank() && it != s.app } ?: s.items.firstOrNull()?.let { if (it is ScreenEl) it.label else it.toString() })?.let { add("Screen: " + it.take(80)) }
        if (e.near.isNotBlank()) add("Next to: " + e.near.take(120))
        s.els.filter { it.kind == "field" && (it.value.isNotEmpty() || it.secret != null) }.take(8).forEach { add(if (it.secret != null) "Field: ${it.label}" else "${it.label.ifBlank { "Text" }}: ${it.value}") }
        if (a == Act.Buy) (s.texts + s.els.map { it.label }).filter { money.containsMatchIn(it) }.distinct().take(4).forEach { add("Amount shown: " + it.take(120)) }
    }

    private val iban = Regex("(?<![A-Za-z0-9])[A-Z]{2}[0-9]{2}(?: ?[A-Z0-9]){11,30}(?![A-Za-z0-9])")
    private val ibanField = Regex("(?i)\\biban\\b")
    /**
     * Whether this screen names an account to pay to: a field for an IBAN, or an IBAN whose checksum is right. It is the one sure sign of a
     * transfer in an app that is not known as a bank, so what is pressed there asks in auto mode too. An amount alone is on every shop page.
     */
    fun transfers(s: Shot): Boolean = s.els.any { it.kind == "field" && ibanField.containsMatchIn(it.label) } ||
        (s.texts + s.els.flatMap { listOf(it.label, it.value) }).any { t -> iban.findAll(t).any { m -> account(m.value) } }
    /** The text behind an account may run on in capitals, so a longer find is cut to the length of its country. */
    private fun account(found: String) = Checks.compact(found).let { c -> Checks.length(c.take(2))?.let { Checks.account(c.take(it)) } == true }

    private val captcha = Regex("(?i)(verify (that )?you('| a)?re (a )?human|confirm (that )?you('| a)?re (a )?human|i.?m not a robot|\\bcaptcha\\b|unusual traffic)")
    private val storePay = Regex("(?i)(1-tap buy|payment method|google play balance|add (a )?(credit|debit)|redeem code)")

    /** What on this screen is the user's to do, if anything. */
    fun attention(s: Shot): Attention? = when {
        s.items.isEmpty() -> Attention.Unreadable
        s.items.any { captcha.containsMatchIn(if (it is ScreenEl) it.label else it.toString()) } -> Attention.Captcha
        s.els.any { it.secret == Secret.Card } -> Attention.Payment
        s.pkg == "com.android.vending" && s.items.any { storePay.containsMatchIn(if (it is ScreenEl) it.label else it.toString()) } -> Attention.Payment
        s.els.any { it.secret == Secret.Code } -> Attention.Code
        s.els.any { it.secret == Secret.Password } -> Attention.SignIn
        else -> null
    }
}
