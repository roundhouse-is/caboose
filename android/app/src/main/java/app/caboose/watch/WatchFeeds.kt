package app.caboose.watch

import app.caboose.agent.HtmlText
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Slice 1 pure feed discovery and parsing: `<link rel="alternate">` RSS/Atom/JSON Feed
 * autodiscovery, parent blog-index discovery for dated post permalinks, and a pure-Kotlin
 * RSS/Atom/JSON Feed parser (no Android XML dependency, no DTD expansion).
 */
object WatchFeeds {
    const val FORMAT_RSS = "rss"
    const val FORMAT_ATOM = "atom"
    const val FORMAT_JSON_FEED = "json_feed"

    data class FeedLink(val url: String, val type: String, val title: String = "")
    data class FeedItem(
        val id: String,
        val url: String,
        val title: String,
        val summary: String = "",
        val published: String = "",
    )
    data class ParsedFeed(
        val format: String,
        val title: String,
        val siteUrl: String = "",
        val items: List<FeedItem>,
    )

    private val linkTag = Regex("(?is)<link\\b([^>]*)>")
    private val anchorTag = Regex("(?is)<a\\b[^>]*?\\bhref\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))[^>]*>(.*?)</a\\s*>")
    private val attrRx = Regex("(?is)([\\w:-]+)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>/'\"]+))")
    private val xmlTagRx = Regex("(?is)<[^>]+>")
    private val cdataRx = Regex("(?is)<!\\[CDATA\\[(.*?)]]>")
    private val yearMonthPath = Regex("(?i)/(?:19|20)\\d{2}/(?:0[1-9]|1[0-2])/")
    private val monthWordSlug = Regex("(?i)(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec|" +
        "january|february|march|april|june|july|august|september|october|november|december|" +
        "januar|februar|maerz|märz|mai|juni|juli|oktober|dezember|" +
        "(?:19|20)\\d{2}[-_](?:0[1-9]|1[0-2]))")
    private val blogDirNames = setOf(
        "blog", "log", "posts", "news", "journal", "articles",
        "updates", "notes", "entries", "changelog", "announcements",
    )
    private val skipIndexSegments = setOf(
        "tag", "tags", "category", "categories", "author", "authors",
        "page", "pages", "feed", "rss", "atom", "archive", "archives",
        "search", "login", "signin", "signup", "account", "about", "contact", "privacy", "terms",
    )
    private val feedExtensions = listOf(".xml", ".rss", ".atom", ".json")
    private val htmlTagRx = Regex("(?is)<html(?:\\s|>|/|$)")
    private val htmlRootRx = Regex("(?is)^<html(?:\\s|>|/|$)")
    private val atomRootRx = Regex("(?is)^<feed(?:\\s|>|/|$)")
    private val rssRootRx = Regex("(?is)^<(?:rss|rdf:rdf)(?:\\s|>|/|$)")
    private val channelTagRx = Regex("(?is)<channel(?:\\s|>|/|$)")
    private val itemTagRx = Regex("(?is)<item(?:\\s|>|/|$)")

    private val json = Json { ignoreUnknownKeys = true }

    fun discoverFeedLinks(html: String, baseUrl: String): List<FeedLink> {
        val base = baseUrl.toHttpUrlOrNull()
        val seen = LinkedHashSet<String>()
        val out = ArrayList<FeedLink>()
        for (m in linkTag.findAll(html)) {
            val attrs = parseAttrs(m.groupValues[1])
            val rels = attrs["rel"].orEmpty().lowercase().split(Regex("\\s+")).toSet()
            if ("alternate" !in rels) continue
            val rawType = attrs["type"].orEmpty().trim().lowercase().substringBefore(';').trim()
            val href = HtmlText.decode(attrs["href"].orEmpty()).trim()
            if (href.isEmpty()) continue
            val title = HtmlText.decode(attrs["title"].orEmpty()).trim()
            val isFeed = when (rawType) {
                "application/rss+xml", "text/rss+xml",
                "application/atom+xml", "text/atom+xml",
                "application/feed+json" -> true
                "application/json" -> href.lowercase().contains("feed") || title.lowercase().contains("feed")
                else -> false
            }
            if (!isFeed) continue
            val abs = resolveHttp(base, href) ?: continue
            val key = WatchDedup.canonicalKey(abs)
            if (seen.add(key)) out += FeedLink(WatchDedup.cleanUrl(abs), rawType, title)
        }
        return out
    }

    /**
     * For a dated or nested blog post permalink (such as `/blog/november-log` or `/log/winter-build-log`
     * or `/2027/01/post-slug`), returns the parent index URL so later posts are found even when the
     * original post stays 304. Returns null for root URLs, single-segment non-post pages, or index pages.
     */
    fun parentIndexUrl(url: String): String? {
        val parsed = url.toHttpUrlOrNull() ?: return null
        if (parsed.scheme != "http" && parsed.scheme != "https") return null
        val segments = parsed.pathSegments.filter { it.isNotBlank() }
        if (segments.size < 2) return null
        val last = segments.last()
        if (last.lowercase() in blogDirNames) return null
        val lowerSegments = segments.map { it.lowercase() }
        val blogDirIdx = lowerSegments.dropLast(1).indexOfLast { it in blogDirNames }
        val indexSegments: List<String>? = when {
            blogDirIdx >= 0 -> segments.subList(0, blogDirIdx + 1)
            yearMonthPath.containsMatchIn(parsed.encodedPath) -> {
                val yearIdx = lowerSegments.indexOfFirst { it.matches(Regex("(?:19|20)\\d{2}")) }
                if (yearIdx > 0) segments.subList(0, yearIdx) else emptyList()
            }
            segments.size == 2 && monthWordSlug.containsMatchIn(last) -> segments.subList(0, 1)
            else -> null
        }
        val chosen = indexSegments ?: return null
        val indexPath = if (chosen.isEmpty()) "/" else "/" + chosen.joinToString("/")
        return parsed.newBuilder()
            .encodedPath(indexPath)
            .query(null)
            .fragment(null)
            .build()
            .toString()
    }

    /**
     * Extracts same-host post links nested under [indexUrl]'s path prefix, excluding the index itself,
     * [originalPostUrl], feeds, and taxonomy/pagination links.
     */
    fun discoverIndexPosts(html: String, indexUrl: String, originalPostUrl: String): List<FeedItem> {
        val index = indexUrl.toHttpUrlOrNull() ?: return emptyList()
        val indexHost = index.host.lowercase().removePrefix("www.")
        val indexPath = index.encodedPath.trimEnd('/')
        val indexKey = WatchDedup.canonicalKey(indexUrl)
        val originalKey = if (originalPostUrl.isNotBlank()) WatchDedup.canonicalKey(originalPostUrl) else ""
        val seen = LinkedHashSet<String>()
        val out = ArrayList<FeedItem>()
        for (m in anchorTag.findAll(html)) {
            val href = HtmlText.decode(m.groupValues[1].ifEmpty { m.groupValues[2] }.ifEmpty { m.groupValues[3] }).trim()
            if (href.isEmpty() || href.startsWith("#") || href.startsWith("mailto:", true) || href.startsWith("javascript:", true)) continue
            val abs = resolveHttp(index, href) ?: continue
            val parsed = abs.toHttpUrlOrNull() ?: continue
            if (parsed.host.lowercase().removePrefix("www.") != indexHost) continue
            val path = parsed.encodedPath.trimEnd('/')
            val lowerPath = path.lowercase()
            if (indexPath.isNotEmpty() && !lowerPath.startsWith(indexPath.lowercase() + "/")) continue
            if (indexPath.isEmpty() && !yearMonthPath.containsMatchIn(parsed.encodedPath)) continue
            val segs = parsed.pathSegments.filter { it.isNotBlank() }.map { it.lowercase() }
            if (segs.isEmpty()) continue
            if (segs.any { it in skipIndexSegments }) continue
            if (feedExtensions.any { lowerPath.endsWith(it) }) continue
            val cleaned = WatchDedup.cleanUrl(abs)
            val key = WatchDedup.canonicalKey(cleaned)
            if (key == indexKey || key == originalKey) continue
            if (!seen.add(key)) continue
            val label = stripTags(m.groupValues[4]).trim().take(200)
            out += FeedItem(id = key, url = cleaned, title = label)
        }
        return out
    }

    fun parseFeed(body: String, baseUrl: String): ParsedFeed? {
        val trimmed = body.trimStart('\uFEFF').trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("{")) return parseJsonFeed(trimmed, baseUrl)
        val stripped = stripXmlProlog(trimmed) ?: return null
        if (stripped.isEmpty() || htmlRootRx.containsMatchIn(stripped)) return null
        return when {
            atomRootRx.containsMatchIn(stripped) -> parseAtom(stripped, baseUrl)
            rssRootRx.containsMatchIn(stripped) -> parseRss(stripped, baseUrl)
            !htmlTagRx.containsMatchIn(stripped) &&
                channelTagRx.containsMatchIn(stripped) &&
                itemTagRx.containsMatchIn(stripped) -> parseRss(stripped, baseUrl)
            else -> null
        }
    }

    /** Strips leading BOM, whitespace, XML declarations, comments, and non-HTML doctypes. Returns null for HTML doctypes. */
    private fun stripXmlProlog(raw: String): String? {
        var i = 0
        val n = raw.length
        while (i < n) {
            while (i < n && (raw[i].isWhitespace() || raw[i] == '\uFEFF')) i++
            if (i >= n) return null
            if (raw.startsWith("<?", i)) {
                val end = raw.indexOf("?>", i + 2)
                if (end < 0) return null
                i = end + 2
                continue
            }
            if (raw.startsWith("<!--", i)) {
                val end = raw.indexOf("-->", i + 4)
                if (end < 0) return null
                i = end + 3
                continue
            }
            if (raw.regionMatches(i, "<!doctype", 0, 9, ignoreCase = true)) {
                val after = i + 9
                if (after < n && raw[after].isWhitespace()) {
                    var j = after
                    while (j < n && raw[j].isWhitespace()) j++
                    if (raw.regionMatches(j, "html", 0, 4, ignoreCase = true)) {
                        val endName = j + 4
                        if (endName >= n || raw[endName].isWhitespace() || raw[endName] == '>' || raw[endName] == '[') {
                            return null
                        }
                    }
                }
                var k = after
                var inBrackets = false
                var inQuote = '\u0000'
                while (k < n) {
                    val c = raw[k]
                    if (inQuote != '\u0000') {
                        if (c == inQuote) inQuote = '\u0000'
                    } else if (c == '"' || c == '\'') {
                        inQuote = c
                    } else if (c == '[' && !inBrackets) {
                        inBrackets = true
                    } else if (c == ']' && inBrackets) {
                        inBrackets = false
                    } else if (c == '>' && !inBrackets) {
                        break
                    }
                    k++
                }
                if (k >= n) return null
                i = k + 1
                continue
            }
            break
        }
        return raw.substring(i)
    }

    fun newItems(items: List<FeedItem>, seenIds: Set<String>): List<FeedItem> =
        items.filter { item ->
            val key = WatchDedup.canonicalKey(item.url)
            val idHit = item.id.isNotBlank() && item.id in seenIds
            val urlHit = key.isNotBlank() && key in seenIds
            !idHit && !urlHit
        }

    fun seenKeysOf(items: List<FeedItem>): List<String> = buildList {
        for (item in items) {
            if (item.id.isNotBlank()) add(item.id)
            if (item.url.isNotBlank()) add(WatchDedup.canonicalKey(item.url))
        }
    }.distinct()

    private fun parseJsonFeed(raw: String, baseUrl: String): ParsedFeed? {
        val obj = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
        val version = (obj["version"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val itemsArr = obj["items"] as? JsonArray ?: return null
        if (!version.contains("jsonfeed.org/version", ignoreCase = true) && !obj.containsKey("home_page_url")) return null
        val base = baseUrl.toHttpUrlOrNull()
        val feedTitle = (obj["title"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
        val siteUrl = resolveHttp(base, (obj["home_page_url"] as? JsonPrimitive)?.contentOrNull.orEmpty()).orEmpty()
        val items = itemsArr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val rawUrl = (o["url"] as? JsonPrimitive)?.contentOrNull
                ?: (o["external_url"] as? JsonPrimitive)?.contentOrNull
                ?: ""
            val url = resolveHttp(base, rawUrl)?.let(WatchDedup::cleanUrl).orEmpty()
            val id = (o["id"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty().ifBlank { url }
            if (id.isBlank() && url.isBlank()) return@mapNotNull null
            val title = (o["title"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
            val summaryRaw = (o["summary"] as? JsonPrimitive)?.contentOrNull
                ?: (o["content_text"] as? JsonPrimitive)?.contentOrNull
                ?: (o["content_html"] as? JsonPrimitive)?.contentOrNull
                ?: ""
            val summary = stripTags(summaryRaw).take(WatchLimits.MAX_QUOTE_CHARS)
            val published = (o["date_published"] as? JsonPrimitive)?.contentOrNull
                ?: (o["date_modified"] as? JsonPrimitive)?.contentOrNull
                ?: ""
            FeedItem(id = id, url = url, title = title, summary = summary, published = published.trim())
        }
        return ParsedFeed(FORMAT_JSON_FEED, feedTitle, siteUrl, items)
    }

    private fun parseAtom(xml: String, baseUrl: String): ParsedFeed {
        val base = baseUrl.toHttpUrlOrNull()
        val headerPart = xml.substringBefore("<entry", xml)
        val feedTitle = stripTags(firstTagBody(headerPart, "title").orEmpty()).trim()
        val siteUrl = atomLink(headerPart, base).orEmpty()
        val items = findBlocks(xml, "entry").mapNotNull { entry ->
            val url = atomLink(entry, base)?.let(WatchDedup::cleanUrl).orEmpty()
            val id = decodeXml(firstTagBody(entry, "id").orEmpty()).trim().ifBlank { url }
            if (id.isBlank() && url.isBlank()) return@mapNotNull null
            val title = stripTags(firstTagBody(entry, "title").orEmpty()).trim()
            val summaryRaw = firstTagBody(entry, "summary")
                ?: firstTagBody(entry, "content")
                ?: ""
            val summary = stripTags(summaryRaw).take(WatchLimits.MAX_QUOTE_CHARS)
            val published = decodeXml(
                firstTagBody(entry, "published")
                    ?: firstTagBody(entry, "updated")
                    ?: ""
            ).trim()
            FeedItem(id = id, url = url, title = title, summary = summary, published = published)
        }
        return ParsedFeed(FORMAT_ATOM, feedTitle, siteUrl, items)
    }

    private fun parseRss(xml: String, baseUrl: String): ParsedFeed {
        val base = baseUrl.toHttpUrlOrNull()
        val channelPart = xml.substringBefore("<item", xml)
        val feedTitle = stripTags(firstTagBody(channelPart, "title").orEmpty()).trim()
        val siteUrl = resolveHttp(base, decodeXml(firstTagBody(channelPart, "link").orEmpty()).trim()).orEmpty()
        val items = findBlocks(xml, "item").mapNotNull { item ->
            val rawLink = decodeXml(firstTagBody(item, "link").orEmpty()).trim()
            val url = resolveHttp(base, rawLink)?.let(WatchDedup::cleanUrl).orEmpty()
            val guid = decodeXml(firstTagBody(item, "guid").orEmpty()).trim()
            val id = guid.ifBlank { url }
            if (id.isBlank() && url.isBlank()) return@mapNotNull null
            val title = stripTags(firstTagBody(item, "title").orEmpty()).trim()
            val summaryRaw = firstTagBody(item, "description")
                ?: firstTagBody(item, "content:encoded")
                ?: ""
            val summary = stripTags(summaryRaw).take(WatchLimits.MAX_QUOTE_CHARS)
            val published = decodeXml(
                firstTagBody(item, "pubDate")
                    ?: firstTagBody(item, "dc:date")
                    ?: ""
            ).trim()
            FeedItem(id = id, url = url, title = title, summary = summary, published = published)
        }
        return ParsedFeed(FORMAT_RSS, feedTitle, siteUrl, items)
    }

    private fun atomLink(xml: String, base: okhttp3.HttpUrl?): String? {
        var fallback: String? = null
        for (m in linkTag.findAll(xml)) {
            val attrs = parseAttrs(m.groupValues[1])
            val href = decodeXml(attrs["href"].orEmpty()).trim()
            if (href.isEmpty()) continue
            val abs = resolveHttp(base, href) ?: continue
            val rel = attrs["rel"].orEmpty().trim().lowercase()
            if (rel.isEmpty() || rel == "alternate") return abs
            if (fallback == null && rel != "self") fallback = abs
        }
        return fallback
    }

    private fun findBlocks(xml: String, tagName: String): List<String> {
        val rx = Regex("(?is)<${Regex.escape(tagName)}\\b[^>]*>(.*?)</${Regex.escape(tagName)}\\s*>")
        return rx.findAll(xml).map { it.groupValues[1] }.toList()
    }

    private fun firstTagBody(xml: String, tagName: String): String? {
        val rx = Regex("(?is)<${Regex.escape(tagName)}\\b[^>]*>(.*?)</${Regex.escape(tagName)}\\s*>")
        return rx.find(xml)?.groupValues?.get(1)
    }

    private fun parseAttrs(raw: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (m in attrRx.findAll(raw)) {
            val k = m.groupValues[1].lowercase()
            val v = m.groupValues[2].ifEmpty { m.groupValues[3] }.ifEmpty { m.groupValues[4] }
            out[k] = v
        }
        return out
    }

    private fun resolveHttp(base: okhttp3.HttpUrl?, raw: String): String? {
        if (raw.isBlank()) return null
        val resolved = (base?.resolve(raw) ?: raw.toHttpUrlOrNull()) ?: return null
        if (resolved.scheme != "http" && resolved.scheme != "https") return null
        return resolved.newBuilder().fragment(null).build().toString()
    }

    private fun decodeXml(raw: String): String {
        val unwrapped = cdataRx.replace(raw) { it.groupValues[1] }
        return HtmlText.decode(unwrapped)
    }

    private fun stripTags(raw: String): String {
        val unwrapped = cdataRx.replace(raw) { it.groupValues[1] }
        val decodedFirst = HtmlText.decode(unwrapped)
        return HtmlText.decode(xmlTagRx.replace(decodedFirst, " "))
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
