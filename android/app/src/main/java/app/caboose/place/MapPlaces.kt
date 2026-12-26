package app.caboose.place

import app.caboose.agent.Ssrf
import app.caboose.agent.Web
import app.caboose.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.net.URLDecoder
import java.util.concurrent.TimeUnit

/**
 * What a shared map link says by itself. The page behind it is drawn by scripts and has nothing to read, but the address holds the name,
 * the street or the point. A short link is asked only where it leads. The cases are shared with the iPhone app, see `map-links.json`.
 */
object MapPlaces {
    data class Found(val name: String = "", val address: String = "", val spot: Spot? = null)

    private const val HOPS = 6
    private val google = Regex("""^(?:www\.|maps\.)?google\.[a-z]{2,3}(?:\.[a-z]{2})?$""")
    private val consent = Regex("""^consent\.google\.[a-z]{2,3}(?:\.[a-z]{2})?$""")
    private val pin = Regex("""!3d(-?\d+(?:\.\d+)?)!4d(-?\d+(?:\.\d+)?)""")
    private val view = Regex("""/@(-?\d+(?:\.\d+)?),(-?\d+(?:\.\d+)?)""")
    private val osmHash = Regex("""map=\d+(?:\.\d+)?/(-?\d+(?:\.\d+)?)/(-?\d+(?:\.\d+)?)""")

    private class Parts(raw: String) {
        private val rest = raw.trim().substringAfter("://", "")
        val web = Regex("(?i)^https?://").containsMatchIn(raw.trim())
        val host = rest.takeWhile { it !in "/?#" }.substringBefore(':').lowercase()
        val path = rest.dropWhile { it !in "/?#" }.takeWhile { it !in "?#" }
        val hash = rest.substringAfter('#', "")
        private val query = rest.substringBefore('#').substringAfter('?', "").split('&').filter { '=' in it }.associate { it.substringBefore('=') to text(it.substringAfter('=')) }
        fun q(vararg k: String) = k.firstNotNullOfOrNull { query[it]?.trim()?.ifEmpty { null } }.orEmpty()
    }
    private fun text(s: String) = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)
    private fun spot(lat: String, lon: String) = PlaceText.spot("$lat, $lon")
    private fun apple(p: Parts) = p.host == "maps.apple.com" || p.host == "maps.apple"
    private fun osm(p: Parts) = p.host.removePrefix("www.") == "openstreetmap.org"
    private fun maps(p: Parts) = google.matches(p.host) && (p.host.startsWith("maps.") || p.path.startsWith("/maps"))

    /** A link that holds nothing but the way to the long one. */
    private fun short(p: Parts) = p.host == "maps.app.goo.gl" || (p.host == "goo.gl" && p.path.startsWith("/maps/")) || (p.host == "maps.apple" && p.path.startsWith("/p/")) ||
        p.host == "osm.org" || (osm(p) && p.path.startsWith("/go/"))

    /** Whether the address is one of a map, so that nothing of it is cut off before it is read. */
    fun isMap(raw: String): Boolean = raw.trim().startsWith("geo:", true) || Parts(raw).let { it.web && (short(it) || apple(it) || osm(it) || maps(it) || consent.matches(it.host)) }

    /** The words of a query: a point, or a name and its address, which a shared place has in one line. */
    private fun words(q: String): Found {
        val said = PlaceText.flat(q); PlaceText.spot(said)?.let { return Found(spot = it) }
        val name = said.substringBefore(',').trim(); val rest = said.substringAfter(',', "").trim()
        // "Hafenstraße 3, 31785 Kornmark" is an address alone.
        return if (rest.isEmpty()) Found(name) else if (name.any { it.isDigit() }) Found(address = said) else Found(name, rest)
    }

    /** What [raw] says, or null when it names no place. */
    fun parse(raw: String): Found? {
        val s = raw.trim()
        if (s.startsWith("geo:", true)) {
            val at = PlaceText.spot(s.drop(4).takeWhile { it !in "?;" })?.takeUnless { it.lat == 0.0 && it.lon == 0.0 }
            val q = text(s.substringAfter("?", "").split('&').firstOrNull { it.startsWith("q=") }?.drop(2).orEmpty())
            val label = Regex("""^(.*?)\s*\((.+)\)\s*$""").find(q)
            val w = words(label?.groupValues?.get(1) ?: q)
            return found(Found(label?.groupValues?.get(2)?.trim() ?: w.name, w.address, w.spot ?: at))
        }
        val p = Parts(s); if (!p.web) return null
        if (osm(p)) return found(Found(spot = if (p.q("mlat").isNotEmpty()) spot(p.q("mlat"), p.q("mlon")) else if (p.path.length > 1) null else osmHash.find(p.hash)?.let { spot(it.groupValues[1], it.groupValues[2]) }))
        if (apple(p)) {
            val at = PlaceText.spot(p.q("coordinate", "ll", "sll")); val w = words(p.q("q", "query", "daddr", "destination")); val address = PlaceText.flat(p.q("address"))
            return found(Found(PlaceText.flat(p.q("name")).ifEmpty { w.name.takeUnless { it == address }.orEmpty() }, address.ifEmpty { w.address }, at ?: w.spot))
        }
        if (!maps(p)) return null
        val path = p.path.split('/').filter { it.isNotEmpty() }.dropWhile { it == "maps" }
        val named = if (path.getOrNull(0) in listOf("place", "search")) path.getOrNull(1)?.takeUnless { it.startsWith("@") || it.startsWith("data=") }?.let { words(text(it)) } else null
        val w = named ?: words(p.q("query", "q", "destination", "daddr"))
        val at = (pin.findAll(p.path).lastOrNull() ?: view.find(p.path).takeUnless { path.getOrNull(0) == "dir" })?.let { spot(it.groupValues[1], it.groupValues[2]) } ?: PlaceText.spot(p.q("ll"))
        return found(w.copy(spot = w.spot ?: at))
    }
    private fun found(f: Found) = f.takeIf { it.name.isNotEmpty() || it.address.isNotEmpty() || it.spot != null }

    /** Where a link leads next, or null. Only the head of the answer is read. A test puts its own here. */
    internal var next: suspend (String) -> String? = { url -> withContext(Dispatchers.IO) {
        client.newCall(okhttp3.Request.Builder().url(Ssrf.check(url)).header("User-Agent", "Mozilla/5.0").build()).execute().use { r -> if (r.isRedirect) r.header("Location")?.let { r.request.url.resolve(it)?.toString() } else null }
    } }
    private val client by lazy { Http.client.newBuilder().followRedirects(false).followSslRedirects(false).callTimeout(10, TimeUnit.SECONDS).build() }

    /** The place that [raw] stands for, following a short link through map sites and nowhere else. Null: it is read like any page. */
    suspend fun find(raw: String): Found? {
        var url = raw.trim()
        repeat(HOPS) {
            if (!isMap(url)) return null
            val p = Parts(url)
            if (consent.matches(p.host)) { url = p.q("continue"); return@repeat }
            if (!short(p)) return parse(url)
            url = try { next(url) } catch (_: java.io.IOException) { null } ?: return null
        }
        return null
    }

    /** The place in words, or null when [raw] is no map or says none. */
    private suspend fun words(raw: String, near: suspend (Spot) -> Place?): String? {
        val f = find(raw) ?: return null
        return listOf(f.name, f.address).filter { it.isNotEmpty() }.joinToString(", ").ifEmpty { f.spot?.let { near(it) }?.let { it.line.ifEmpty { it.area } }.orEmpty() }.ifEmpty { null }
    }

    /** The call [a] with the place in words where a location is a map link, since not each model opens the link first. */
    suspend fun named(a: JsonObject, near: suspend (Spot) -> Place?): JsonObject = JsonObject(a.mapValues { (k, v) ->
        val link = (v as? JsonPrimitive)?.contentOrNull.orEmpty()
        if (k == "location" && isMap(link)) words(link, near)?.let(::JsonPrimitive) ?: v
        else if (v is JsonArray) JsonArray(v.map { if (it is JsonObject) named(it, near) else it }) else v
    })

    /** The place as a page. [near] gives the address of a bare point. */
    suspend fun page(raw: String, near: suspend (Spot) -> Place?): Web.Page? {
        val f = find(raw) ?: return null
        val by = if (f.name.isEmpty() && f.address.isEmpty()) f.spot?.let { near(it) }?.let { it.line.ifEmpty { it.area } }.orEmpty() else ""
        val lines = listOfNotNull("This link is a place on a map.", "Name: ${f.name}".takeIf { f.name.isNotEmpty() }, "Address: ${f.address}".takeIf { f.address.isNotEmpty() },
            "Nearest address: $by".takeIf { by.isNotEmpty() }, f.spot?.let { "Point: ${PlaceText.coords(it)}" })
        return Web.Page(raw.trim(), f.name.ifEmpty { f.address.ifEmpty { by.ifEmpty { "Place on a map" } } }, lines.joinToString("\n"), emptyList(), false)
    }
}
