package app.caboose.shop

import app.caboose.net.Http
import app.caboose.net.RhException
import app.caboose.net.whole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** The price of a shop page, read by code from structured data. */
object PriceRead {
    /** [gone]: the offer says the item is sold out for good, sold or no longer listed. */
    /**
     * [shipsTo]: the countries the shop says it delivers this to, as ISO codes, empty when it does not say. [availability]: the
     * schema.org state, like InStock or OutOfStock, empty when not stated. One offer of one shop; a watch keeps a list of them.
     */
    /** [used]: the shop's data says used, refurbished or damaged. [facts]: the colour, size and model of its data. */
    data class Price(val cents: Long, val currency: String, val deliveryCents: Long, val listCents: Long, val title: String = "", val gone: Boolean = false,
        val shipsTo: List<String> = emptyList(), val availability: String = "", val used: Boolean = false, val facts: List<String> = emptyList())

    private val script = Regex("(?is)<script\\b[^>]*\\btype\\s*=\\s*[\"']application/ld\\+json[\"'][^>]*>(.*?)</script\\s*>")
    private val tag = Regex("(?is)<[^>]+>")

    fun of(html: String, pageUrl: String): Price? {
        val products = ArrayList<JsonObject>()
        for (m in script.findAll(html)) {
            val content = m.groupValues[1].trim()
            val el = runCatching { Json.parseToJsonElement(content) }.getOrNull() ?: continue
            collect(el, products)
        }
        if (products.isNotEmpty()) {
            // A page may describe the product several times, some without offers, and list others beside it. The page's own product
            // with an offer comes first, else the only product with an offer.
            val offered = products.filter { it["offers"] != null && it["offers"] !is JsonNull }
            val chosen = offered.firstOrNull { p -> p.s("url") == pageUrl || p.s("@id") == pageUrl }
                ?: offered.singleOrNull()
                ?: return if (offered.isEmpty()) microdata(html) else null
            return fromProduct(chosen)
        }
        return microdata(html)
    }

    private fun JsonElement.s(k: String) = (this as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.s(k: String) = this[k]?.s(k).orEmpty()

    private fun collect(el: JsonElement, out: MutableList<JsonObject>) {
        when (el) {
            is JsonArray -> el.forEach { collect(it, out) }
            is JsonObject -> {
                val type = el["@type"]
                val product = when (type) {
                    is JsonPrimitive -> type.contentOrNull == "Product"
                    is JsonArray -> type.any { (it as? JsonPrimitive)?.contentOrNull == "Product" }
                    else -> false
                }
                if (product) out += el
                el["@graph"]?.let { collect(it, out) }
            }
            else -> {}
        }
    }

    private fun fromProduct(p: JsonObject): Price? {
        val offersEl = p["offers"] ?: return null
        val offers = when (offersEl) {
            is JsonArray -> offersEl.filterIsInstance<JsonObject>()
            is JsonObject -> listOf(offersEl)
            else -> emptyList()
        }
        val offer = offers.firstOrNull { it.s("@type").endsWith("Offer") } ?: offers.firstOrNull() ?: return null
        val aggregate = offer.s("@type").contains("Aggregate", true)
        val priceText = (if (aggregate) offer.s("lowPrice").ifEmpty { offer.s("price") } else offer.s("price")).ifEmpty { offer.s("lowPrice") }
        val cents = ShopText.cents(priceText) ?: return null
        val currency = offer.s("priceCurrency").ifEmpty { p.s("priceCurrency") }
        val delivery = deliveryOf(offer) ?: -1L
        val list = listOfSpec(offer)
        val title = p.s("name")
        val availability = offer.s("availability").substringAfterLast('/')
        return Price(cents, currency, delivery, list, title, gone = availability in GONE, shipsTo = shipsTo(offer), availability = availability,
            used = listOf(offer, p).map { it.s("itemCondition").substringAfterLast('/') }.any { it.isNotEmpty() && !it.startsWith("New", true) },
            facts = listOf("color", "size", "model", "mpn").flatMap { words(p[it]) })
    }

    /** The text of a value, which may be a list or an object with a name. */
    private fun words(e: JsonElement?): List<String> = when (e) {
        is JsonPrimitive -> listOfNotNull(e.contentOrNull?.trim()?.takeIf { it.isNotEmpty() })
        is JsonArray -> e.flatMap(::words)
        is JsonObject -> words(e["name"] as? JsonPrimitive)
        else -> emptyList()
    }

    private fun deliveryOf(offer: JsonObject): Long? {
        val sd = offer["shippingDetails"] ?: return null
        val list = when (sd) { is JsonArray -> sd.filterIsInstance<JsonObject>(); is JsonObject -> listOf(sd); else -> emptyList() }
        for (o in list) {
            val rate = o["shippingRate"] ?: continue
            val rates = when (rate) { is JsonArray -> rate.filterIsInstance<JsonObject>(); is JsonObject -> listOf(rate); else -> emptyList() }
            for (r in rates) {
                val value = r.s("value").ifEmpty { r.s("price") }
                ShopText.cents(value)?.let { return it }
            }
        }
        return null
    }

    private fun shipsTo(offer: JsonObject): List<String> {
        fun all(e: JsonElement?): List<JsonObject> = when (e) { is JsonArray -> e.filterIsInstance<JsonObject>(); is JsonObject -> listOf(e); else -> emptyList() }
        fun codes(e: JsonElement?): List<String> = when (e) {
            is JsonPrimitive -> listOfNotNull(e.contentOrNull?.trim()?.takeIf { it.length == 2 }?.uppercase())
            is JsonArray -> e.flatMap { codes(it) }
            is JsonObject -> codes(e["addressCountry"])
            else -> emptyList()
        }
        return all(offer["shippingDetails"]).flatMap { d -> all(d["shippingDestination"]).flatMap { codes(it["addressCountry"]) } }.distinct()
    }

    private fun listOfSpec(offer: JsonObject): Long {
        val spec = offer["priceSpecification"] ?: return -1L
        val list = when (spec) { is JsonArray -> spec.filterIsInstance<JsonObject>(); is JsonObject -> listOf(spec); else -> emptyList() }
        for (s in list) {
            val type = s.s("priceType")
            if (type.contains("ListPrice", true) || type.contains("StrikethroughPrice", true)) {
                ShopText.cents(s.s("price"))?.let { return it }
            }
        }
        return -1L
    }

    private val GONE = setOf("SoldOut", "Discontinued")

    private val metaTag = Regex("(?is)<(?:meta|span|div|data)\\b[^>]*>")
    private val attr = Regex("(?is)([\\w-]+)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))")
    private fun microdata(html: String): Price? {
        var price: Long? = null; var currency = ""
        for (m in metaTag.findAll(html)) {
            val tagText = m.value
            val attrs = HashMap<String, String>()
            for (a in attr.findAll(tagText)) attrs[a.groupValues[1].lowercase()] = a.groupValues[2].ifEmpty { a.groupValues[3] }.ifEmpty { a.groupValues[4] }
            when (attrs["itemprop"]?.lowercase()) {
                "price" -> if (price == null) price = ShopText.cents(attrs["content"])
                "pricecurrency" -> if (currency.isEmpty()) currency = attrs["content"].orEmpty()
            }
        }
        val c = price ?: return null
        return Price(c, currency.trim(), -1, -1)
    }
}

/** What a check writes and reads on the phone. */
interface ShopStore {
    suspend fun robots(host: String): ShopRobots?
    suspend fun putRobots(r: ShopRobots)
    suspend fun prices(watchId: Long): List<ShopPrice>
    suspend fun addPrice(p: ShopPrice): Long
    suspend fun updateWatch(w: ShopWatch)
    suspend fun deals(watchId: Long): List<ShopDeal>
    suspend fun addDeal(d: ShopDeal): Long
    suspend fun markDealsGone(watchId: Long, cents: Long)
}

class DbShopStore(private val dao: ShopDao) : ShopStore {
    override suspend fun robots(host: String) = dao.robots(host)
    override suspend fun putRobots(r: ShopRobots) = dao.putRobots(r)
    override suspend fun prices(watchId: Long) = dao.pricesOnce(watchId)
    override suspend fun addPrice(p: ShopPrice) = dao.insertPrice(p)
    override suspend fun updateWatch(w: ShopWatch) = dao.updateWatch(w)
    override suspend fun deals(watchId: Long) = dao.dealsOnce(watchId)
    override suspend fun addDeal(d: ShopDeal) = dao.insertDeal(d)
    override suspend fun markDealsGone(watchId: Long, cents: Long) = dao.goneBelow(watchId, cents)
}

/** One answer from a shop, with the headers that a next check sends back. */
data class FetchResult(val status: Int, val body: String, val etag: String = "", val modified: String = "", val url: String = "")

/** The app's own agent reads a shop page. Redirects and the address check are as in Web.page. */
object ShopFetch {
    private const val DAY = 86_400_000L
    private const val MAX_REDIRECTS = 5
    private val client by lazy { Http.client.newBuilder().followRedirects(false).followSslRedirects(false).callTimeout(25, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build() }

    suspend fun get(start: String, headers: Map<String, String> = emptyMap(), accept: String = "text/html,text/plain;q=0.9,*/*;q=0.5"): FetchResult {
        var url = withContext(Dispatchers.IO) { runCatching { app.caboose.agent.Ssrf.check(start) }.getOrNull() } ?: return FetchResult(0, "")
        var hops = 0
        while (true) {
            val rq = Request.Builder().url(url).header("User-Agent", Http.agent).header("Accept", accept)
            headers.forEach { (k, v) -> if (v.isNotEmpty()) rq.header(k, v) }
            val b = rq.get().build()
            var nextUrl: String? = null
            var out: FetchResult? = null
            try {
                client.newCall(b).whole { r ->
                    if (r.code in setOf(301, 302, 303, 307, 308)) {
                        val loc = r.header("Location") ?: return@whole null
                        if (++hops > MAX_REDIRECTS) return@whole null
                        val next = url.resolve(loc) ?: return@whole null
                        nextUrl = withContext(Dispatchers.IO) { runCatching { app.caboose.agent.Ssrf.check(next.toString()).toString() }.getOrNull() }
                        return@whole null
                    }
                    val (bytes, _) = withContext(Dispatchers.IO) { app.caboose.agent.Web.readCapped(r.body.source()) }
                    val body = if (r.code == 304) "" else String(bytes, Charsets.UTF_8)
                    out = FetchResult(r.code, body, r.header("ETag").orEmpty(), r.header("Last-Modified").orEmpty(), url.toString())
                    null
                }
            } catch (_: Exception) { return FetchResult(0, "") }
            out?.let { return it }
            val next = nextUrl ?: return FetchResult(0, "")
            url = next.toHttpUrlOrNull() ?: return FetchResult(0, "")
        }
    }

    suspend fun robotsFor(url: String, store: ShopStore, now: Long): Pair<ShopRobots, String> =
        app.caboose.net.PoliteFetch.robotsFor(url, store, now)
}

/** One polite check of one watched page: robots, conditional request, structured price, and a model read only where the page needs one. */
object ShopCheck {
    /** Faults of the plain check that the browser may get past, when the person has Your shopping open. */
    val BROWSER_FAULTS = setOf(ShopWatch.ROBOTS, ShopWatch.ANSWERED, ShopWatch.NOPRICE)

    /** One check of a watch in Caboose's browser, as the person's visit when they open Your shopping. */
    suspend fun rendered(store: ShopStore, watch: ShopWatch, now: Long, ask: suspend (String) -> PageRead.Result?, browser: suspend (String) -> String?): ShopWatch {
        fun fault(code: String) = watch.copy(checkedAt = now, fault = code, faultSince = if (watch.fault == code && watch.faultSince > 0) watch.faultSince else now)
        val html = runCatching { browser(watch.url) }.getOrNull()
        val got = html?.let { ShopWatchDraft.rendered(watch.url, watch.host, it, ask) }
        val takes = takes(watch.takesUsed, (got as? ShopWatchDraft.ReadResult.Ok)?.page?.price?.used == true)
        val updated = when {
            html == null -> fault(ShopWatch.ANSWERED)
            takes == null -> fault(ShopWatch.USED)
            got is ShopWatchDraft.ReadResult.Ok -> {
                val p = got.page.price
                store.addPrice(ShopPrice(watchId = watch.id, at = now, cents = p.cents, deliveryCents = p.deliveryCents, listCents = p.listCents, currency = p.currency.ifBlank { watch.currency }, source = ShopPrice.BROWSER, stated30Cents = got.page.stated30Cents, sold = p.availability == ShopPrice.OUT))
                ended(store, watch, p.currency, total(p.cents, p.deliveryCents))
                watch.copy(checkedAt = now, fault = "", faultSince = 0, currency = p.currency.ifBlank { watch.currency }, takesUsed = takes)
            }
            got is ShopWatchDraft.ReadResult.Fail -> fault(got.fault)
            else -> fault(ShopWatch.NOPRICE)
        }
        store.updateWatch(updated)
        return updated
    }

    suspend fun check(store: ShopStore, watch: ShopWatch, now: Long, pageRead: (suspend (String) -> PageRead.Result?)? = null): ShopWatch {
        val (robots, path) = ShopFetch.robotsFor(watch.url, store, now)
        if (app.caboose.net.Robots.allows(robots.body, robots.status, path) != "allowed") {
            val faultSince = if (watch.fault == ShopWatch.ROBOTS && watch.faultSince > 0) watch.faultSince else now
            val updated = watch.copy(checkedAt = now, fault = ShopWatch.ROBOTS, faultSince = faultSince)
            store.updateWatch(updated)
            return updated
        }
        val headers = LinkedHashMap<String, String>()
        if (watch.etag.isNotBlank()) headers["If-None-Match"] = watch.etag
        if (watch.modified.isNotBlank()) headers["If-Modified-Since"] = watch.modified
        val res = ShopFetch.get(watch.url, headers)
        if (res.status == 304) {
            val last = store.prices(watch.id).lastOrNull()
            if (last != null) store.addPrice(ShopPrice(watchId = watch.id, at = now, cents = last.cents, deliveryCents = last.deliveryCents, listCents = last.listCents, currency = last.currency, source = ShopPrice.SAME, stated30Cents = last.stated30Cents, sold = last.sold))
            val updated = watch.copy(checkedAt = now, fault = "", faultSince = 0, etag = res.etag.ifBlank { watch.etag }, modified = res.modified.ifBlank { watch.modified })
            store.updateWatch(updated)
            return updated
        }
        if (res.status == 404 || res.status == 410) return gone(store, watch, now)
        if (res.status in 200..299) {
            val price = PriceRead.of(res.body, res.url.ifBlank { watch.url })
            if (price?.gone == true) return gone(store, watch, now)
            if (price != null) {
                val takes = takes(watch.takesUsed, price.used) ?: return faulty(store, watch, ShopWatch.USED, now)
                var stated30 = -1L
                if (price.listCents >= 0) {
                    val result = readModel(res.body, pageRead)
                    if (result == null) return serverFault(store, watch, now)
                    stated30 = result.stated30Cents
                }
                store.addPrice(ShopPrice(watchId = watch.id, at = now, cents = price.cents, deliveryCents = price.deliveryCents, listCents = price.listCents, currency = price.currency.ifBlank { watch.currency }, source = ShopPrice.PAGE, stated30Cents = stated30, sold = price.availability == ShopPrice.OUT))
                ended(store, watch, price.currency, total(price.cents, price.deliveryCents))
                val updated = watch.copy(checkedAt = now, fault = "", faultSince = 0, etag = res.etag, modified = res.modified, title = price.title.ifBlank { watch.title }, currency = price.currency.ifBlank { watch.currency }, takesUsed = takes)
                store.updateWatch(updated)
                return updated
            }
            val result = readModel(res.body, pageRead)
            if (result == null) return serverFault(store, watch, now)
            if (result.gone) return gone(store, watch, now)
            if (result.cents < 0) {
                val updated = (if (result.many) ShopWatch.MANY else ShopWatch.NOPRICE).let { f -> watch.copy(checkedAt = now, fault = f, faultSince = if (watch.fault == f && watch.faultSince > 0) watch.faultSince else now) }
                store.updateWatch(updated)
                return updated
            }
            val takes = takes(watch.takesUsed, result.used) ?: return faulty(store, watch, ShopWatch.USED, now)
            val total = total(result.cents, result.deliveryCents)
            store.addPrice(ShopPrice(watchId = watch.id, at = now, cents = result.cents, deliveryCents = result.deliveryCents, listCents = result.listCents, currency = result.currency.ifBlank { watch.currency }, source = ShopPrice.MODEL, stated30Cents = result.stated30Cents, sold = result.stock == "out"))
            ended(store, watch, result.currency, total)
            val updated = watch.copy(checkedAt = now, fault = "", faultSince = 0, etag = res.etag, modified = res.modified,
                title = result.title.ifBlank { watch.title }, currency = result.currency.ifBlank { watch.currency }, pieces = if (result.pieces > 0) result.pieces else watch.pieces, piecesKnown = watch.piecesKnown || result.pieces > 0, unit = result.unit.ifBlank { watch.unit }, takesUsed = takes)
            store.updateWatch(updated)
            return updated
        }
        val updated = watch.copy(checkedAt = now, fault = ShopWatch.ANSWERED, faultSince = if (watch.fault == ShopWatch.ANSWERED && watch.faultSince > 0) watch.faultSince else now)
        store.updateWatch(updated)
        return updated
    }

    private suspend fun readModel(html: String, pageRead: (suspend (String) -> PageRead.Result?)?): PageRead.Result? {
        if (pageRead == null) return null
        return pageRead(PageRead.visible(html))
    }

    private suspend fun gone(store: ShopStore, watch: ShopWatch, now: Long) = faulty(store, watch, ShopWatch.GONE, now)
    private suspend fun serverFault(store: ShopStore, watch: ShopWatch, now: Long) = faulty(store, watch, ShopWatch.SERVER, now)
    private suspend fun faulty(store: ShopStore, watch: ShopWatch, fault: String, now: Long): ShopWatch {
        val updated = watch.copy(checkedAt = now, fault = fault, faultSince = if (watch.fault == fault && watch.faultSince > 0) watch.faultSince else now)
        store.updateWatch(updated)
        return updated
    }

    /** Takes back the drops that a new sum of [total] is above. A page that changed its currency has none left. */
    suspend fun ended(store: ShopStore, watch: ShopWatch, currency: String, total: Long) =
        store.markDealsGone(watch.id, if (currency.isNotBlank() && currency != watch.currency) Long.MAX_VALUE else total)

    /** What a page that [takes] used ones or not takes after a day on which it sold a [used] one or a new one, see [ShopWatch.takesUsed]. Null: the price of the day does not count. */
    fun takes(takes: Int, used: Boolean): Int? = if (takes >= 0) takes.takeIf { it == 1 || !used } else if (used) 1 else 0

    fun total(cents: Long, deliveryCents: Long): Long = cents + if (deliveryCents >= 0) deliveryCents else 0
}
