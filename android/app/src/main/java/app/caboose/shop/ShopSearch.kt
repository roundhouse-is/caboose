package app.caboose.shop

import app.caboose.agent.Addresses
import app.caboose.agent.Builtins
import app.caboose.agent.FoundLinks
import app.caboose.net.Scored
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Links shared to Caboose, and product name searches for watches. */
object ShopLinks {
    /** The one web link a shared text holds, or empty when it holds none or more than one. */
    fun one(text: String): String {
        val all = Addresses.all(text)
        return if (all.size == 1) all[0] else ""
    }

    /** The address that [link] of the assistant stands for, or null when no real source gave it or it is a page of search results. The person's own is theirs, and what only a connected server or another tool said is no source for what is kept. */
    fun given(link: String, known: FoundLinks.Known): FoundLinks.Found? = known.pick(link)?.takeIf { it.from == FoundLinks.From.PERSON || it.from != FoundLinks.From.TOOL && !isSearch(it.url, it.priced) }

    private val searchPaths = setOf("search", "catalogsearch", "searchresult", "searchresults", "search-results", "search_results", "sch", "suche", "suchen", "suchergebnis", "suchergebnisse", "recherche", "buscar", "busqueda", "cerca", "ricerca", "zoeken", "szukaj")
    private val searchNames = setOf("q", "query", "search", "searchterm", "search_query", "searchquery", "search_value", "searchvalue", "search_term", "searchtext", "_nkw", "suchbegriff", "suche")
    private val shortNames = setOf("s", "k", "keyword", "keywords", "text", "term")

    /**
     * A page of search results is no product, whatever it lists first. Told by the parts of its address that sites share. [priced]: its
     * source gave it with a price, so the words of a search in the address of a product do not count.
     */
    fun isSearch(url: String, priced: Boolean = false): Boolean {
        val u = url.toHttpUrlOrNull() ?: return false
        val path = u.pathSegments.filter { it.isNotEmpty() }.map { it.lowercase().substringBefore('.') }
        val asked = u.queryParameterNames.filter { n -> u.queryParameterValues(n).any { !it.isNullOrEmpty() } }.map { it.lowercase() }.toSet()
        if (path.any { it in searchPaths }) return true
        val words = asked.any { it in searchNames }
        // Short names mean other things on the page of a product.
        if (path.isEmpty() || path.last() == "s") return words || asked.any { it in shortNames }
        return words && !priced
    }

    fun isLink(text: String): Boolean = one(text).isNotEmpty() || runCatching { java.net.URI(text.trim()).scheme in setOf("http", "https") && java.net.URI(text.trim()).host != null }.getOrDefault(false)
}

object ShopNameSearch {
    const val MAX_RESULTS = 16
    const val MAX_PAGES = 10
    const val MATCH = 0.6
    const val DOUBT = 0.25

    data class Pick(
        val host: String, val url: String, val title: String, val price: PriceRead.Price,
        val etag: String = "", val modified: String = "", val ticked: Boolean = true, val doubt: Boolean = false,
        val source: String = ShopPrice.PAGE, val stated30Cents: Long = -1, val pieces: Int = 0, val unit: String = "",
        /** What the person named and the page does not state, see [Wants.note]. */
        val note: String = "",
        /** The person asked for a used one, or the page sells one. */
        val used: Boolean = false,
    )
    /** The person's country and its currency. A shop must price in that currency and, where it says where it delivers, deliver there. */
    data class Home(val country: String = "", val currency: String = "") {
        fun fits(p: PriceRead.Price): Boolean =
            (currency.isEmpty() || p.currency.isBlank() || p.currency.equals(currency, true)) &&
                (country.isEmpty() || p.shipsTo.isEmpty() || p.shipsTo.any { it.equals(country, true) })
        /** The currency of a price. A page that names none means the one of the person's country. */
        fun unit(currency: String): String = currency.ifBlank { this.currency.ifEmpty { "EUR" } }
        companion object {
            fun of(country: String): Home = Home(country.uppercase(), runCatching { java.util.Currency.getInstance(java.util.Locale("", country)).currencyCode }.getOrNull().orEmpty())
        }
    }

    data class Draft(val name: String, val picks: List<Pick>, val doubts: List<Pick>, val read: Int = 0) {
        val all: List<Pick> get() = picks + doubts
    }

    /** How a search by name ended: a draft, nothing with a price, or no web search answered. */
    sealed interface Outcome {
        data class Found(val draft: Draft) : Outcome
        data class Nothing(val read: Int) : Outcome
        data object Refused : Outcome
    }

    /** Normalized names are equal after case and spaces. */
    fun sameName(a: String, b: String): Boolean = norm(a) == norm(b) && norm(a).isNotEmpty()
    private fun norm(s: String) = s.trim().lowercase().replace(Regex("\\s+"), " ")

    /** The verb a person adds to search for a shop, in their language. It makes the engine show shops before reviews and forums. */
    fun shopQuery(name: String, language: String): String {
        val verb = when (language.lowercase().substringBefore('-').substringBefore('_')) {
            "de" -> "kaufen"; "fr" -> "acheter"; "es" -> "comprar"; "it" -> "comprare"; "nl" -> "kopen"; "pl" -> "kup"; "pt" -> "comprar"
            "sv" -> "köpa"; "da" -> "køb"; "nb", "no" -> "kjøp"; "fi" -> "osta"; "cs" -> "koupit"
            else -> "buy"
        }
        return "${name.trim()} $verb"
    }

    /**
     * The known order of a search by name, so the model makes one call: the name as the person wrote it and the name with a shopping
     * word, side by side, then one page per shop from both lists, read side by side. The person asked for it, so a shop's page is read
     * as their visit. Wikipedia alone is not a web search: its pages have no shop, so that ends as [Outcome.Refused].
     */
    suspend fun find(
        name: String,
        language: String,
        home: Home,
        search: suspend (String) -> List<Builtins.Hit>,
        read: suspend (String) -> ShopWatchDraft.ReadResult,
        score: suspend (String) -> Double?,
        wants: suspend () -> Wants? = { Wants() },
        look: suspend (ShopWatchDraft.ReadPage) -> PageLook? = { null },
        onPage: (read: Int, of: Int) -> Unit = { _, _ -> },
    ): Outcome = coroutineScope {
        val lists = listOf(name.trim(), shopQuery(name, language)).map { q ->
            async { try { search(q) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null } }
        }.awaitAll()
        // The engine answered when one list came from it, even an empty one; Wikipedia's alone does not count.
        val answered = lists.any { it != null && it.none { h -> h.wikipediaOnly } }
        val hits = lists.filterNotNull().flatten().filter { !it.wikipediaOnly }
        if (hits.isEmpty()) return@coroutineScope if (answered) Outcome.Nothing(0) else Outcome.Refused
        val d = run(name, hits, read, score, home, wants, look, onPage)
        if (d.all.isEmpty()) Outcome.Nothing(d.read) else Outcome.Found(d)
    }

    /**
     * Reads one page for each of at most [MAX_PAGES] shops among the first [MAX_RESULTS] links, side by side, then judges each against
     * the product name with the decision model's score. A shop that does not price in the person's currency, or says it does not
     * deliver to their country, is left out, and so is a list, and a used one or that of a private person unless [wants] says so. When the
     * model gave no score, a page with a price is kept as a doubt for the person to tick, unless its name is the same. So is a page that
     * does not state what the person named, and every page when nobody could read their words. [onPage] hears how many pages are done of how many, for a person who waits.
     */
    suspend fun run(
        name: String,
        hits: List<Builtins.Hit>,
        read: suspend (String) -> ShopWatchDraft.ReadResult,
        score: suspend (String) -> Double?,
        home: Home = Home(),
        wants: suspend () -> Wants? = { Wants() },
        look: suspend (ShopWatchDraft.ReadPage) -> PageLook? = { null },
        onPage: (read: Int, of: Int) -> Unit = { _, _ -> },
    ): Draft = coroutineScope {
        val fixed = async { wants() }
        val links = hits.map { it.url.trim() }.filter { (it.startsWith("http://") || it.startsWith("https://")) && !ShopLinks.isSearch(it) }
            .distinctBy { it.substringBefore('#') }
            .take(MAX_RESULTS)
            .distinctBy { ShopWatchDraft.hostOf(it) }
            .take(MAX_PAGES)
        val done = java.util.concurrent.atomic.AtomicInteger()
        onPage(0, links.size)
        val pages = links.map { url -> async { (read(url) as? ShopWatchDraft.ReadResult.Ok)?.page.also { onPage(done.incrementAndGet(), links.size) } } }.awaitAll().filterNotNull()
        val asked = fixed.await()
        val priced = pages.distinctBy { it.host }.filter { !it.price.gone && home.fits(it.price) && (asked?.used == true || !it.price.used) }
        val fit = priced.map { p -> async { p.takeIf { look(it)?.fits(asked) != false } } }.awaitAll().filterNotNull()
        val scores = fit.map { p -> async { score(p.title.ifBlank { name }) } }.awaitAll()
        val picks = fit.zip(scores).mapNotNull { (page, pct) ->
            val (ticked, doubt) = state(pct, page.title, name)
            val note = asked?.note(page.title, page.url, page.price.facts, page.pieces).orEmpty()
            val sure = ticked && asked != null && note.isEmpty()
            if (!ticked && !doubt) null
            else Pick(page.host, page.url, page.title.ifBlank { name }, page.price.copy(currency = home.unit(page.price.currency)), page.etag, page.modified, sure, !sure, page.source, page.stated30Cents, page.pieces, page.unit, note, asked?.used == true || page.price.used)
        }
        val order = picks.sortedWith(compareBy<Pick>({ if (it.doubt) 1 else 0 }, { it.price.cents + if (it.price.deliveryCents >= 0) it.price.deliveryCents else 0 }))
        Draft(name, order.filter { !it.doubt }, order.filter { it.doubt }, pages.size)
    }

    /** Thresholds of the decision model's chance that a page is the product the person named. No score: the person decides. */
    fun state(score: Double?, title: String, name: String): Pair<Boolean, Boolean> = when {
        score == null -> if (sameName(name, title)) true to false else false to true
        score >= MATCH -> true to false
        score >= DOUBT -> false to true
        else -> false to false
    }
}
