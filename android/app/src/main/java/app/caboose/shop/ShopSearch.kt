package app.caboose.shop

import app.caboose.agent.Builtins
import app.caboose.net.Scored

/** Links shared to Caboose, and product name searches for watches. */
object ShopLinks {
    private val link = Regex("https?://[^\\s<>\"']+")

    /** The one web link a shared text holds, or empty when it holds none or more than one. */
    fun one(text: String): String {
        val all = link.findAll(text).map { it.value.trimEnd('.', ',', ';', ')', ']', '!', '?') }.distinct().toList()
        return if (all.size == 1) all[0] else ""
    }

    fun isLink(text: String): Boolean = one(text).isNotEmpty() || runCatching { java.net.URI(text.trim()).scheme in setOf("http", "https") && java.net.URI(text.trim()).host != null }.getOrDefault(false)
}

object ShopNameSearch {
    const val MAX_RESULTS = 8
    const val MAX_PAGES = 5
    const val MATCH = 0.6
    const val DOUBT = 0.25

    data class Pick(
        val host: String, val url: String, val title: String, val price: PriceRead.Price,
        val etag: String = "", val modified: String = "", val ticked: Boolean = true, val doubt: Boolean = false,
        val source: String = ShopPrice.PAGE, val stated30Cents: Long = -1, val pieces: Int = 0, val unit: String = "",
    )
    data class Draft(val name: String, val picks: List<Pick>, val doubts: List<Pick>) {
        val all: List<Pick> get() = picks + doubts
    }

    /** Normalized names are equal after case and spaces. */
    fun sameName(a: String, b: String): Boolean = norm(a) == norm(b) && norm(a).isNotEmpty()
    private fun norm(s: String) = s.trim().lowercase().replace(Regex("\\s+"), " ")

    /**
     * Reads at most [MAX_PAGES] of the first [MAX_RESULTS] links whose host is not on the closed list, at most one shop per host,
     * then judges each page against the product name with the decision model's score, or equal names when none answered.
     */
    suspend fun run(
        name: String,
        hits: List<Builtins.Hit>,
        read: suspend (String) -> ShopWatchDraft.ReadResult,
        score: suspend (String) -> Double?,
    ): Draft {
        val links = hits.map { it.url.trim() }.filter { it.startsWith("http://") || it.startsWith("https://") }
            .filter { !Closed.urlClosed(it) }
            .distinctBy { it.substringBefore('#') }
            .take(MAX_RESULTS)
        val picks = ArrayList<Pick>(); val seenHosts = HashSet<String>(); var attempted = 0
        for (url in links) {
            if (attempted >= MAX_PAGES) break
            attempted++
            val got = read(url)
            if (got !is ShopWatchDraft.ReadResult.Ok) continue
            val page = got.page
            if (page.host in seenHosts || Closed.isClosed(page.host)) continue
            seenHosts += page.host
            val pct = score(page.title.ifBlank { name })
            val ticked = if (pct == null) sameName(name, page.title) else pct >= MATCH
            val doubt = if (pct == null) false else pct in DOUBT..<MATCH
            if (!ticked && !doubt) continue
            picks += Pick(page.host, page.url, page.title.ifBlank { name }, page.price, page.etag, page.modified, ticked, doubt, page.source, page.stated30Cents, page.pieces, page.unit)
        }
        val order = picks.sortedWith(compareBy<Pick>({ if (it.doubt) 1 else 0 }, { it.price.cents + if (it.price.deliveryCents >= 0) it.price.deliveryCents else 0 }))
        return Draft(name, order.filter { !it.doubt }, order.filter { it.doubt })
    }

    /** Thresholds of the decision model's chance that a page is the product the person named. */
    fun state(score: Double?, title: String, name: String): Pair<Boolean, Boolean> = when {
        score == null -> sameName(name, title) to false
        score >= MATCH -> true to false
        score >= DOUBT -> false to true
        else -> false to false
    }
}
