package app.caboose.mail

/**
 * Who a mail was from before a relay sent it on from a mask. What a relay writes about that counts only when the mail provably came from the
 * relay, because anybody can write the same words into a mail. The shared cases are in `relay-senders.json`.
 */
object Relay {
    /** [domains] are those a relay sends from, and [headers] name the first sender. [named]: its From name does so too, as "reply@shop.example [via Relay]", and that counts. */
    private class Known(val name: String, val domains: List<String>, val headers: List<String>, val named: Boolean = false, /** The header with its own check of the first sender. */ val checks: String = "")

    // Only relays whose own code or help says how they write it. DuckDuckGo and Apple do not say, so they are not here.
    private val known = listOf(
        // Firefox Relay: `generate_from_header` in emails/utils.py and `_handle_received` in emails/views.py of github.com/mozilla/fx-private-relay
        Known("Firefox Relay", listOf("mozmail.com", "relay.firefox.com"), listOf("resent-from"), named = true),
        // SimpleLogin, when the person let it add its headers: app/email/headers.py and email_handler.py of github.com/simple-login/app. The name
        // does not count: a person who writes from an alias picks it. The domain: simplelogin.io/docs/getting-started/reverse-alias
        Known("SimpleLogin", listOf("simplelogin.co"), listOf("x-simplelogin-original-from")),
        // addy.io: app/Mail/ForwardEmail.php of github.com/anonaddy/anonaddy. The domains: addy.io/faq
        Known("addy.io", listOf("anonaddy.com", "anonaddy.me", "addy.io"), listOf("x-anonaddy-original-from-header", "x-anonaddy-original-sender"), checks = "x-anonaddy-authentication-results"),
    )

    private val via = Regex("^\\s*\"?(.*?)\\s*\\[via [^\\]]+]\"?\\s*$", RegexOption.IGNORE_CASE)

    /** The first sender and their name of the mail [p], or null when no known relay brought it to the mailbox [address] at [provider]. */
    fun original(p: Parsed, address: String, provider: String): Pair<String, String>? {
        val (name, from) = Mime.firstAddress(p.header("from"))
        val r = known.firstOrNull { under(Mime.domain(from), it.domains) } ?: return null
        if (!proven(p.trace, r.domains, address, provider)) return null
        val told = r.headers.firstNotNullOfOrNull { h -> Mime.address(p.header(h)).takeIf { '@' in it.second } }
        if (!r.named) return told?.let { (n, a) -> a to n.ifEmpty { Forwarded.domainName(a) } }
        val inner = via.find(name)?.groupValues?.get(1) ?: return null
        val sender = inName(inner, told?.second) ?: return null
        return sender to told?.first.orEmpty().ifEmpty { Mime.address(inner).let { (n, a) -> if (a == sender) n else "" } }.ifEmpty { Forwarded.domainName(sender) }
    }

    /** The name of the relay that provably brought the mail [p], and whether it says that it checked the first sender [address] itself. Null when none did. */
    fun through(p: Parsed, to: String, provider: String): Pair<String, Boolean>? {
        val first = original(p, to, provider)?.first ?: return null
        val r = known.first { under(Mime.domain(Mime.firstAddress(p.header("from")).second), it.domains) }
        val said = if (r.checks.isEmpty()) emptyList() else check(p.header(r.checks)).said; val domain = Mime.domain(first)
        return r.name to (said.none { it.what == "dmarc" && it.result == "fail" } && said.any { it.result == "pass" && (it.what == "dmarc" && near(it.domain("header.from"), domain) || it.what == "dkim" && it.domain("header.d").let { d -> d.isNotEmpty() && under(domain, d) }) })
    }

    private val ends = Regex("[\\s<>\"(),;]+")
    /** The relay cuts an address at 71 letters. */
    private const val CUT = 60
    /**
     * The sender in the From name [s]: its last address, since a person's name can hold one too. [told] stands in a header that the relay does
     * not vouch for, so it only fills in an address that the relay cut, and one that says something else makes both worth nothing.
     */
    private fun inName(s: String, told: String?): String? {
        val last = s.split(ends).lastOrNull { it.isNotEmpty() }?.lowercase() ?: return null
        val stem = last.removeSuffix("...").removeSuffix("\u2026")
        if (stem != last) return told?.takeIf { stem.length >= CUT && it.startsWith(stem) }
        return last.takeIf { '@' in it && (told == null || told == it) }
    }

    private fun under(host: String, domain: String) = host == domain || host.endsWith(".$domain")
    private fun under(host: String, domains: Collection<String>) = domains.any { under(host, it) }

    /**
     * True when the person's own provider found the mail to be from one of [domains]. [trace] has the Received and Authentication-Results headers,
     * the newest first. The provider writes its result on top, and those below it may have come with the mail.
     */
    internal fun proven(trace: List<Pair<String, String>>, domains: List<String>, address: String, provider: String): Boolean {
        val own = Mime.domain(address); val outlook = provider == Providers.outlook.name || own in Providers.microsoftDomains
        val big = Providers.table.filter { it.name == provider || own in it.domains }.flatMap { it.takes + it.domains } + if (outlook) listOf(MICROSOFT) else emptyList()
        val hosts = big + listOf(own).filter { it.isNotEmpty() }
        val taken = trace.filter { it.first == "received" }; val by = taken.firstNotNullOfOrNull { by(it.second) }; val first = taken.firstOrNull()?.let { by(it.second) }
        // An own server and mailbox.org sign with a name that is no host. It counts on top, before a server of somebody else had the mail.
        val foreign = trace.indexOfFirst { (k, v) -> k == "received" && by(v)?.let { !under(it, hosts) && (first == null || !near(it, first)) } == true }
        val top = trace.indexOfFirst { it.first == "authentication-results" }
        val bare = if (big.isEmpty() && top >= 0 && (foreign < 0 || top < foreign)) check(trace[top].second).host.takeIf { '.' !in it } else null
        var silent: String? = null
        for ((_, v) in trace.filter { it.first == "authentication-results" }) {
            val c = check(v)
            if (c.host != bare && !under(c.host, hosts) && (by == null || !near(c.host, by))) return false
            // iCloud writes one header for each check, each with a name of its own, and others write more than one with the same name.
            if (silent != null && silent != c.host && !(under(silent, ICLOUD) && under(c.host, ICLOUD))) return false
            silent = c.host
            val policy = c.said.filter { it.what == "dmarc" }; val keys = c.said.filter { it.what == "dkim" }
            if (policy.isEmpty() && keys.isEmpty()) continue
            if (policy.any { it.result == "fail" }) return false
            return policy.isNotEmpty() && policy.all { it.result == "pass" && under(it.domain("header.from"), domains) } ||
                keys.any { it.result == "pass" && (under(it.domain("header.d"), domains) || under(it.domain("header.i"), domains)) }
        }
        return false
    }

    private class Said(val what: String, val result: String, val props: Map<String, String>) {
        fun domain(k: String) = props[k].orEmpty().substringAfterLast('@').lowercase()
    }
    private class Check(val host: String, val said: List<Said>)

    /** Outlook leaves out the name of the server that checked. */
    private const val MICROSOFT = "outlook.com"
    private const val ICLOUD = "icloud.com"
    private val equals = Regex("\\s*=\\s*"); private val blank = Regex("\\s+")

    private fun check(v: String): Check {
        val parts = bare(v).split(';').map { it.replace(equals, "=").trim() }
        val named = '=' !in parts[0]
        val said = parts.drop(if (named) 1 else 0).mapNotNull { s ->
            val words = s.split(blank).filter { '=' in it }.map { it.substringBefore('=').lowercase() to it.substringAfter('=') }
            words.firstOrNull()?.let { (k, r) -> Said(k.substringBefore('/'), r.lowercase(), words.drop(1).toMap()) }
        }
        return Check(if (named) parts[0].split(blank)[0].lowercase() else MICROSOFT, said)
    }

    /** [v] without its comments, and with nothing in its quoted parts that divides a header. Both can hold words of the sender, also a bracket in quotes in a comment. */
    private fun bare(v: String): String {
        val out = StringBuilder(); var quoted = false; var depth = 0; var i = 0
        while (i < v.length) {
            val c = v[i]
            when {
                c == '\\' && (quoted || depth > 0) -> i++
                c == '"' -> quoted = !quoted
                depth > 0 -> if (!quoted) { if (c == '(') depth++ else if (c == ')') depth-- }
                c.code > 127 || quoted && (c == ';' || c == '=' || c.isWhitespace()) -> out.append('_')
                c == '(' && !quoted -> { depth++; out.append(' ') }
                else -> out.append(c)
            }
            i++
        }
        return out.toString()
    }

    private val byHost = Regex("(?i)(?:^|\\s)by\\s+([a-z0-9.-]+\\.[a-z][a-z0-9-]*)(?=[\\s;]|$)")
    private val inside = listOf("internal", "local", "lan", "localdomain")
    /** The server that a Received header says took the mail. Null for an address in numbers and for a name inside a provider's own network. */
    private fun by(v: String): String? = byHost.find(bare(v))?.groupValues?.get(1)?.lowercase()?.takeIf { it.substringAfterLast('.') !in inside }

    /** Two servers of one provider: one name holds the other, or they stand side by side in one domain. */
    private fun near(a: String, b: String): Boolean {
        fun up(h: String) = h.substringAfter('.', "")
        return a == b || '.' in a && under(b, a) || '.' in b && under(a, b) || '.' in up(a) && up(a) == up(b)
    }
}
