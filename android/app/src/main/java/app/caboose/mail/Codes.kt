package app.caboose.mail

/** The few facts about one message that code and link extraction need. [dateMs] is epoch millis, [account] the mailbox it is in. */
data class CodeMail(val fromDomain: String, val subject: String, val text: String, val dateMs: Long, val links: List<String> = emptyList(), val account: String = "")

sealed interface CodeResult {
    data object None : CodeResult
    data object Ambiguous : CodeResult
    /** [value] is a code or a link. It goes to [MailSecrets] and never into a tool result. */
    data class Found(val kind: String, val value: String, val fromDomain: String, val ageS: Long, val account: String = "") : CodeResult
}

/** One-time code and magic link extraction. Code only, no model. */
object Codes {
    const val DEFAULT_WITHIN_S = 600
    private val keyword = Regex("(?i)\\b(code|verification|one-time|otp|passcode|security code|sign in|login|log in)\\b")
    private const val REACH = 80
    private const val TEXT_HEAD = 600
    private val digits = Regex("(?<![A-Za-z0-9/.:,\\-\$#£€])\\d{4,8}(?![A-Za-z0-9/:\\-]|[.,]\\d)")
    private val alnum = Regex("(?<![A-Za-z0-9])(?=[A-Z0-9]*\\d)(?=[A-Z0-9]*[A-Z])[A-Z0-9]{6,8}(?![A-Za-z0-9])")
    private val link = Regex("https?://[^\\s<>\"')\\]]+")
    private val linkWords = Regex("(?i)(sign ?in|log ?in|verify|confirm)")
    private val errorBefore = Regex("(?i)\\b(?:error|err|errno|status|fehler)(?:[ _-]?code)?\\s*[:=]?\\s*$")

    private fun neighbourDigits(s: String, start: Int, end: Int): Boolean {
        // "0800 123 4567": a group of digits next to another one is a phone number, not a code.
        val before = s.substring(0, start)
        val after = s.substring(end)
        return Regex("\\d[ \\-]$").containsMatchIn(before) || Regex("^[ \\-]\\d").containsMatchIn(after)
    }

    private fun lookalike(s: String, from: Int, window: String, m: MatchResult): Boolean {
        val v = m.value
        val before = window.substring(0, m.range.first)
        val fullBefore = s.substring(maxOf(0, from + m.range.first - 32), from + m.range.first)
        val after = window.substring(m.range.last + 1)
        if (v.length == 4 && v.toInt() in 1990..2100) return true
        if (Regex("(?i)(#|ref\\.?:?\\s?|\\$)\\s*$").containsMatchIn(before)) return true
        if (errorBefore.containsMatchIn(fullBefore)) return true
        if (Regex("(?i)^\\s?(usd|eur|gbp|dollars?|euros?|%|am|pm)\\b").containsMatchIn(after)) return true
        return neighbourDigits(window, m.range.first, m.range.last + 1)
    }

    /** Candidates in [s]: a token within 80 characters after a keyword. */
    fun candidates(s: String): Set<String> {
        val out = linkedSetOf<String>()
        for (k in keyword.findAll(s)) {
            val from = k.range.last + 1
            val window = s.substring(from, minOf(s.length, from + REACH))
            for (m in digits.findAll(window)) if (!lookalike(s, from, window, m)) out += m.value
            for (m in alnum.findAll(window)) if (!lookalike(s, from, window, m)) out += m.value
        }
        return out
    }

    private fun ofMail(m: CodeMail): Set<String> {
        val inSubject = candidates(m.subject)
        return if (inSubject.isNotEmpty()) inSubject else candidates(m.text.take(TEXT_HEAD))
    }

    private fun linkOf(m: CodeMail): Set<String> {
        val found = linkedSetOf<String>()
        for (l in link.findAll(m.text)) {
            val around = m.text.substring(maxOf(0, l.range.first - 80), minOf(m.text.length, l.range.last + 80))
            if (linkWords.containsMatchIn(around)) found += l.value.trimEnd('.', ',', ';')
        }
        m.links.filter { linkWords.containsMatchIn(m.text) && it.startsWith("http") }.forEach { found += it }
        return found
    }

    fun find(mail: List<CodeMail>, nowMs: Long, withinS: Int = DEFAULT_WITHIN_S, hint: String = ""): CodeResult {
        val within = withinS.coerceIn(1, 600)
        val pool = mail.filter { (nowMs - it.dateMs) / 1000 in 0..within.toLong() }
            .filter { hint.isBlank() || it.fromDomain.contains(hint.trim().lowercase()) }
            .sortedByDescending { it.dateMs }
        for (kind in listOf("code", "link")) {
            for (m in pool) {
                val c = if (kind == "code") ofMail(m) else linkOf(m)
                if (c.isEmpty()) continue
                if (c.size > 1) return CodeResult.Ambiguous
                return CodeResult.Found(kind, c.first(), m.fromDomain, (nowMs - m.dateMs) / 1000, m.account)
            }
        }
        return CodeResult.None
    }
}

/** Where a magic link may open. A link opens only over https and only on the site the browser is on, or a subdomain of it. */
object MagicLink {
    enum class Verdict { Open, Ask, Refused }

    fun hostOf(url: String): String = runCatching { java.net.URI(url.trim()).host }.getOrNull().orEmpty().lowercase().trimEnd('.')

    fun decide(link: String, browserHost: String): Verdict {
        val u = runCatching { java.net.URI(link.trim()) }.getOrNull() ?: return Verdict.Refused
        if (u.scheme?.lowercase() != "https" || u.host.isNullOrBlank()) return Verdict.Refused
        val h = u.host.lowercase().trimEnd('.')
        val site = browserHost.lowercase().trimEnd('.')
        return if (site.isNotEmpty() && (h == site || h.endsWith(".$site"))) Verdict.Open else Verdict.Ask
    }
}

class MailSecretException(message: String) : Exception(message)

/**
 * Codes and links held in memory only. The model gets a reference, the browser lane resolves it once.
 * A reference ends 10 minutes after it was made, at the first take, on [clear], or when the process dies.
 */
class MailSecrets(private val clock: () -> Long = System::currentTimeMillis) {
    private class Entry(val value: String, val kind: String, val at: Long, val account: String)
    private val map = HashMap<String, Entry>()
    private var next = 0

    @Synchronized fun put(value: String, kind: String, account: String = MailKeys.FIRST): String {
        prune()
        val ref = "c${++next}"
        map[ref] = Entry(value, kind, clock(), account)
        return ref
    }

    /** The value, once. A second call, a late call or an unknown reference is an error. */
    @Synchronized fun take(ref: String): String {
        prune()
        val e = map.remove(ref.trim()) ?: throw MailSecretException("That reference is used up or has expired. Ask for a new code.")
        return e.value
    }

    @Synchronized fun kindOf(ref: String): String? = map[ref.trim()]?.kind
    /** Forgets what came from the mail of one account. */
    @Synchronized fun clear(account: String) { map.entries.removeAll { it.value.account == account } }
    @Synchronized private fun prune() { val t = clock(); map.entries.removeAll { t - it.value.at > TTL_MS } }

    companion object {
        const val TTL_MS = 600_000L
        const val PREFIX = "mailref:"
        val shared = MailSecrets()
    }
}
