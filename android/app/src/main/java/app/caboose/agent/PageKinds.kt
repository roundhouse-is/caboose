package app.caboose.agent

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** What kind of page an address names, as far as the address tells it. Tested on both phones against `found-links.json` and `answer-links.json`. */
internal object PageKinds {
    private fun HttpUrl.parts() = pathSegments.filter { it.isNotEmpty() }.map { it.lowercase() }
    private val language = Regex("[a-z]{2}([-_][a-z]{2})?")
    private val first = setOf("index", "home", "default", "start", "startseite")

    /** The first page of a site, also that of one language. */
    fun isHome(u: HttpUrl): Boolean = u.query.isNullOrEmpty() && u.parts().let { p -> p.dropWhile(language::matches).let { l -> l.isEmpty() || l.size == 1 && l[0].substringBefore('.') in first } && p.size <= 2 }

    private val door = setOf("login", "log-in", "signin", "sign-in", "sign_in", "auth", "oauth", "oauth2", "sso", "anmelden", "anmeldung", "einloggen", "connexion", "accedi")
    /** A page that asks who is there. */
    fun isSignIn(u: HttpUrl): Boolean = u.host.substringBefore('.').let { it in door || it == "accounts" } || u.parts().any { it.substringBefore('.') in door }

    /** Both belong to one site: the same host, or one is a part of the other. */
    fun sameSite(a: HttpUrl, b: HttpUrl): Boolean { val x = a.host.removePrefix("www."); val y = b.host.removePrefix("www."); return x == y || x.endsWith(".$y") || y.endsWith(".$x") }

    private val engine = Regex("(www\\.)?(google|yandex)\\.[a-z.]+|(www\\.|html\\.|lite\\.)?duckduckgo\\.com|(www\\.|cn\\.)?bing\\.com|([a-z]+\\.)?search\\.yahoo\\.com|(www\\.)?(ecosia\\.org|startpage\\.com|qwant\\.com|kagi\\.com|baidu\\.com)|search\\.brave\\.com")
    private val asks = setOf("q", "p", "query", "text", "wd")
    private val lists = setOf("search", "html", "lite", "s", "sp", "do", "web", "images", "news", "videos")
    /** What a search site lists for some words. It is the answer to a question and no page of its own. */
    fun isResults(url: String): Boolean {
        val u = url.toHttpUrlOrNull() ?: return false
        if (!engine.matches(u.host) || asks.none { !u.queryParameter(it).isNullOrEmpty() }) return false
        return u.parts().firstOrNull().let { it == null || it in lists }
    }

    private val ads = Regex("(www\\.)?(googleadservices\\.com|doubleclick\\.net)|.+\\.(googleadservices\\.com|doubleclick\\.net|googlesyndication\\.com)")
    /** The way through an advertisement: it counts the tap and leads wherever somebody paid for. */
    fun isAd(url: String): Boolean {
        val u = url.toHttpUrlOrNull() ?: return false; val first = u.parts().firstOrNull().orEmpty()
        return ads.matches(u.host) || engine.matches(u.host) && (first in setOf("aclick", "aclk", "y.js", "cbclk") || first == "pagead" || u.queryParameter("ad_domain") != null)
    }
}
