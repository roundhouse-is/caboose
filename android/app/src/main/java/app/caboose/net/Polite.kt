package app.caboose.net

import app.caboose.shop.ShopFetch
import app.caboose.shop.ShopRobots
import app.caboose.shop.ShopStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** robots.txt for the token Caboose, after RFC 9309. */
object Robots {
    fun allows(body: String, status: Int, path: String): String {
        if (status == 0 || status >= 500) return "notnow"
        if (status in 400..499) return "allowed"
        class Group(val agents: MutableSet<String> = linkedSetOf(), val rules: MutableList<Pair<Boolean, String>> = ArrayList())
        val groups = ArrayList<Group>(); var cur = Group(); var seenRule = false
        fun flush() { if (cur.agents.isNotEmpty()) groups += cur; cur = Group(); seenRule = false }
        for (raw in body.replace("\r\n", "\n").replace('\r', '\n').lines()) {
            val noComment = raw.substringBefore('#').trim()
            if (noComment.isEmpty()) { flush(); continue }
            val i = noComment.indexOf(':'); if (i < 0) continue
            val key = noComment.substring(0, i).trim().lowercase(); val value = noComment.substring(i + 1).trim()
            when {
                key == "user-agent" -> { if (seenRule) flush(); cur.agents += value.lowercase() }
                key == "allow" || key == "disallow" -> {
                    seenRule = true
                    if (value.isNotEmpty()) cur.rules += (key == "allow") to value
                }
            }
        }
        flush()
        val own = groups.filter { "caboose" in it.agents }
        val chosen = if (own.isNotEmpty()) own else groups.filter { "*" in it.agents }
        val rules = chosen.flatMap { it.rules }
        var bestLen = -1; var bestAllow = false
        for ((allow, pattern) in rules) {
            if (!matches(pattern, path)) continue
            if (pattern.length > bestLen || pattern.length == bestLen && allow) { bestLen = pattern.length; bestAllow = allow }
        }
        return if (bestLen >= 0 && !bestAllow) "refused" else "allowed"
    }

    private fun matches(pattern: String, path: String): Boolean {
        val end = pattern.endsWith("$")
        val body = if (end) pattern.dropLast(1) else pattern
        val regex = "^" + body.split("*").joinToString(".*") { Regex.escape(it) } + if (end) "$" else ""
        return Regex(regex).containsMatchIn(path)
    }
}


/** Polite reading of pages that no store owns, such as a practice's site. Keeps the shop's robots table. */
object PoliteFetch {
    private const val DAY = 86_400_000L

    suspend fun robotsFor(url: String, store: ShopStore, now: Long): Pair<ShopRobots, String> {
        val parsed = withContext(Dispatchers.IO) { runCatching { app.caboose.agent.Ssrf.check(url) }.getOrNull() } ?: return ShopRobots("", 0, now, "") to ""
        val host = parsed.host.lowercase()
        val path = parsed.encodedPath + (parsed.encodedQuery?.let { "?$it" } ?: "")
        val cached = store.robots(host)
        val robots = if (cached != null && now - cached.at in 0 until DAY) cached else {
            val base = parsed.newBuilder().encodedPath("/robots.txt").query(null).fragment(null).build().toString()
            val res = ShopFetch.get(base, accept = "text/plain,*/*;q=0.5")
            ShopRobots(host, res.status, now, res.body).also { store.putRobots(it) }
        }
        return robots to path
    }
}
