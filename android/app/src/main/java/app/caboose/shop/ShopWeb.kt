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

/** The price of a shop page, read by code from structured data. */
object PriceRead {
    data class Price(val cents: Long, val currency: String, val deliveryCents: Long, val listCents: Long, val title: String = "")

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
            val chosen = if (products.size == 1) products[0] else products.firstOrNull { p ->
                val url = p.s("url"); val id = p.s("@id")
                url == pageUrl || id == pageUrl
            } ?: return null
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
        val currency = offer.s("priceCurrency").ifEmpty { p.s("priceCurrency") }.ifEmpty { "EUR" }
        val delivery = deliveryOf(offer) ?: -1L
        val list = listOfSpec(offer)
        val title = p.s("name")
        return Price(cents, currency, delivery, list, title)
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
        return Price(c, currency.ifBlank { "EUR" }, -1, -1)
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

    suspend fun robotsFor(url: String, store: ShopStore, now: Long): Pair<ShopRobots, String> {
        val parsed = withContext(Dispatchers.IO) { runCatching { app.caboose.agent.Ssrf.check(url) }.getOrNull() } ?: return ShopRobots("", 0, now, "") to ""
        val host = parsed.host.lowercase()
        val path = parsed.encodedPath + (parsed.encodedQuery?.let { "?$it" } ?: "")
        val cached = store.robots(host)
        val robots = if (cached != null && now - cached.at in 0 until DAY) cached else {
            val base = parsed.newBuilder().encodedPath("/robots.txt").query(null).fragment(null).build().toString()
            val res = get(base, accept = "text/plain,*/*;q=0.5")
            ShopRobots(host, res.status, now, res.body).also { store.putRobots(it) }
        }
        return robots to path
    }
}

/** One polite check of one watched page: robots, conditional request, structured price, and a model read only where the page needs one. */
object ShopCheck {
    suspend fun check(store: ShopStore, watch: ShopWatch, now: Long, pageRead: (suspend (String) -> PageRead.Result?)? = null): ShopWatch {
        val (robots, path) = ShopFetch.robotsFor(watch.url, store, now)
        if (Robots.allows(robots.body, robots.status, path) != "allowed") {
            val updated = watch.copy(checkedAt = now, fault = ShopWatch.ROBOTS, faultSince = if (watch.fault == ShopWatch.ROBOTS && watch.faultSince > 0) watch.faultSince else now)
            store.updateWatch(updated)
            return updated
        }
        val headers = LinkedHashMap<String, String>()
        if (watch.etag.isNotBlank()) headers["If-None-Match"] = watch.etag
        if (watch.modified.isNotBlank()) headers["If-Modified-Since"] = watch.modified
        val res = ShopFetch.get(watch.url, headers)
        if (res.status == 304) {
            val last = store.prices(watch.id).lastOrNull()
            if (last != null) store.addPrice(ShopPrice(watchId = watch.id, at = now, cents = last.cents, deliveryCents = last.deliveryCents, listCents = last.listCents, currency = last.currency, source = ShopPrice.SAME, stated30Cents = last.stated30Cents))
            val updated = watch.copy(checkedAt = now, fault = "", faultSince = 0, etag = res.etag.ifBlank { watch.etag }, modified = res.modified.ifBlank { watch.modified })
            store.updateWatch(updated)
            return updated
        }
        if (res.status in 200..299) {
            val price = PriceRead.of(res.body, res.url.ifBlank { watch.url })
            if (price != null) {
                var stated30 = -1L
                if (price.listCents >= 0) {
                    val result = readModel(res.body, pageRead)
                    if (result == null) return serverFault(store, watch, now)
                    stated30 = result.stated30Cents
                }
                store.addPrice(ShopPrice(watchId = watch.id, at = now, cents = price.cents, deliveryCents = price.deliveryCents, listCents = price.listCents, currency = price.currency, source = ShopPrice.PAGE, stated30Cents = stated30))
                store.markDealsGone(watch.id, total(price.cents, price.deliveryCents))
                val updated = watch.copy(checkedAt = now, fault = "", faultSince = 0, etag = res.etag, modified = res.modified, title = price.title.ifBlank { watch.title }, currency = price.currency.ifBlank { watch.currency })
                store.updateWatch(updated)
                return updated
            }
            val result = readModel(res.body, pageRead)
            if (result == null) return serverFault(store, watch, now)
            if (result.cents < 0) {
                val updated = watch.copy(checkedAt = now, fault = ShopWatch.NOPRICE, faultSince = if (watch.fault == ShopWatch.NOPRICE && watch.faultSince > 0) watch.faultSince else now)
                store.updateWatch(updated)
                return updated
            }
            val total = total(result.cents, result.deliveryCents)
            store.addPrice(ShopPrice(watchId = watch.id, at = now, cents = result.cents, deliveryCents = result.deliveryCents, listCents = result.listCents, currency = result.currency, source = ShopPrice.MODEL, stated30Cents = result.stated30Cents))
            store.markDealsGone(watch.id, total)
            val updated = watch.copy(checkedAt = now, fault = "", faultSince = 0, etag = res.etag, modified = res.modified,
                title = result.title.ifBlank { watch.title }, currency = result.currency.ifBlank { watch.currency }, pieces = if (result.pieces > 0) result.pieces else watch.pieces, unit = result.unit.ifBlank { watch.unit })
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

    private suspend fun serverFault(store: ShopStore, watch: ShopWatch, now: Long): ShopWatch {
        val updated = watch.copy(checkedAt = now, fault = ShopWatch.SERVER, faultSince = if (watch.fault == ShopWatch.SERVER && watch.faultSince > 0) watch.faultSince else now)
        store.updateWatch(updated)
        return updated
    }

    fun total(cents: Long, deliveryCents: Long): Long = cents + if (deliveryCents >= 0) deliveryCents else 0
}
