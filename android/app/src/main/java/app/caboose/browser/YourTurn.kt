package app.caboose.browser

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Moments that are the user's to act on, in the app's own words. The browser and the screen lane share them. */
enum class YourTurn(val title: String, private val words: String) {
    Captcha("YOUR TURN: CAPTCHA", "This {place} wants to check you are a person. Solve it, then {back}."),
    SignIn("YOUR TURN: SIGN IN", "Sign in yourself. Caboose will not see your password."),
    Code("YOUR TURN: CODE", "Enter the code, then {back}."),
    Payment("YOUR TURN: PAYMENT", "Caboose does not enter card details. Enter them yourself.");

    fun copy(place: String, back: String) = words.replace("{place}", place).replace("{back}", back)
}

enum class Secret { Password, Code, Card }

/** What kind of secret a field holds, judged by what the field is called. */
object Secrets {
    private val code = Regex("(?i)(passcode|\\botp\\b|one.?time|verification|\\b2fa\\b|two.?factor|security code|auth(entication)? code|\\bpin( ?code)?\\b|sms code|\\b\\d.?digit code)")
    private val card = Regex("(?i)(\\bcvv\\b|\\bcvc\\b|card.?(num|no\\b)|credit card|debit card|\\biban\\b)")
    private val date = Regex("(?i)(expir(y|ation) date|\\bmm ?/ ?yy)")
    private val pass = Regex("(?i)(passw|pass ?phrase|\\bpwd\\b)")

    /** An id or a field name as words: `cardNumber` and `card_number` read the same. */
    fun words(id: String) = id.substringAfterLast('/').replace(Regex("([a-z])([A-Z])"), "$1 $2").replace(Regex("[^A-Za-z0-9]+"), " ").trim()

    /** [password] is the field's own flag. [dates]: an expiry date alone means a card; on the web it may be a passport's. */
    fun of(name: String, password: Boolean, dates: Boolean = true): Secret? = when {
        isCard(name) || (dates && date.containsMatchIn(name)) -> Secret.Card
        code.containsMatchIn(name) -> Secret.Code
        password || pass.containsMatchIn(name) -> Secret.Password
        else -> null
    }

    fun isCard(name: String) = card.containsMatchIn(name)
}

/** A visible frame of the page. Its content belongs to another site, so only its title, name and address are known. */
data class Frame(val title: String = "", val name: String = "", val src: String = "")

/** Finds the moments on a web page. It goes by markup: field types, names and the frames captcha and card services use, never by the prose. */
object PageTurns {
    private val notTyped = setOf("submit", "button", "image", "reset", "checkbox", "radio", "file", "hidden", "range", "color", "search", "email")
    private val cardFrame = Regex("(?i)((card|payment)[a-z ]*input|hosted field (number|cvv))")
    private val captchaHosts = listOf("hcaptcha.com", "challenges.cloudflare.com", "arkoselabs.com", "funcaptcha.com", "captcha-delivery.com")

    /** [auto] is the field's autocomplete attribute, which is the page's own statement of what goes in. */
    fun secret(tag: String, type: String, name: String, words: String, auto: String): Secret? {
        if (tag !in setOf("input", "textarea") || type in notTyped) return null
        val a = auto.lowercase().split(' ')
        return when {
            "postal-code" in a -> null
            a.any { it == "cc-number" || it == "cc-csc" || it.startsWith("cc-exp") } -> Secret.Card
            "one-time-code" in a -> Secret.Code
            else -> Secrets.of(words + " " + Secrets.words(name), type == "password", dates = false)
        }
    }

    fun isCaptcha(f: Frame): Boolean {
        val u = f.src.toHttpUrlOrNull() ?: return false
        val ours = captchaHosts.any { u.host == it || u.host.endsWith(".$it") } ||
            (u.host.removePrefix("www.") in setOf("google.com", "recaptcha.net") && u.encodedPath.startsWith("/recaptcha/"))
        // An invisible check shows only its badge. The puzzle it may open is a frame of its own.
        val puzzle = "/bframe" in u.encodedPath || "frame=challenge" in f.src
        return ours && (puzzle || "size=invisible" !in f.src)
    }

    fun isCard(f: Frame) = (f.title + " " + Secrets.words(f.name)).let { Secrets.isCard(it) || cardFrame.containsMatchIn(it) }

    /** Fields come before a captcha: a sign-in form often has both, and the user does them in one go. */
    fun of(els: List<El>, frames: List<Frame>, captcha: Boolean): YourTurn? = when {
        els.any { it.kind == Secret.Card } || frames.any(::isCard) -> YourTurn.Payment
        els.any { it.kind == Secret.Code } -> YourTurn.Code
        els.any { it.kind == Secret.Password } -> YourTurn.SignIn
        captcha -> YourTurn.Captcha
        else -> null
    }
}

/** What to do about a page. Mail: the code may be in the user's mail, so the agent gets one chance to use that first. */
enum class Meet { Go, Mail, Stop }

/** Remembers which moment the user already handed back from, so a page that still shows it does not ask in a loop. */
class HandOver {
    private var handled: Pair<YourTurn, String>? = null
    private var mailed: String? = null

    fun reset() { handled = null; mailed = null }
    fun done(t: YourTurn, host: String) { handled = t to host }

    fun meet(t: YourTurn?, host: String, mail: Boolean): Meet = when {
        t == null -> { reset(); Meet.Go }
        handled == t to host -> Meet.Go
        t == YourTurn.Code && mail && mailed != host -> { mailed = host; Meet.Mail }
        else -> Meet.Stop
    }

    companion object {
        const val MAIL = "The page asks for a one-time code. If it was sent by e-mail, get it with email_verification_code. Otherwise call browser_read and the user will be asked to enter it.\n"
        fun after(t: YourTurn) = "The page needed the user (${t.title.substringAfter(": ").lowercase()}). They tapped Continue. This is the page now.\n"
        fun still(t: YourTurn) = "The page still shows something only the user can do (${t.title.substringAfter(": ").lowercase()}). Work around it, or tell them what is left to do.\n"
        const val KEPT = "The user took the page over and has not handed it back. Tell them what is left to do, and stop."
        fun waiting(t: YourTurn) = "The user has not done their part yet (${t.title.substringAfter(": ").lowercase()}). Tell them what is left to do, and stop."
    }
}
