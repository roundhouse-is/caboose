import Foundation

/// One item discovered from an RSS, Atom, or JSON Feed, or a parent blog index page.
nonisolated struct FeedItem: Equatable, Sendable {
    var id: String
    var url: String
    var title: String
    var publishedAt: String = ""
    var summary: String = ""
}

nonisolated enum FeedFormat: String, Equatable, Sendable {
    case rss
    case atom
    case json = "json_feed"
}

nonisolated struct ParsedFeed: Equatable, Sendable {
    var format: FeedFormat
    var title: String
    var siteUrl: String = ""
    var items: [FeedItem]
}

/// Slice 1 pure RSS 2.0 / Atom 1.0 / JSON Feed parser, `<link rel="alternate">` autodiscovery,
/// and parent blog-index discovery for dated blog post permalinks. Zero network calls.
nonisolated enum WatchFeeds {
    private static let linkTag = Pattern(#"(?is)<link\b([^>]*)>"#)
    private static let attrPair = Pattern(#"(?is)([\w:-]+)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>/'"]+))"#)
    private static let anchorTag = Pattern(#"(?is)<a\b[^>]*?\bhref\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))[^>]*>(.*?)</a\s*>"#)
    private static let monthWords = Pattern(#"(?i)(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec|january|february|march|april|june|july|august|september|october|november|december|januar|februar|maerz|märz|mai|juni|juli|oktober|dezember|(?:19|20)\d{2}[-_](?:0[1-9]|1[0-2]))"#)
    private static let yearMonthPath = Pattern(#"(?i)/(?:19|20)\d{2}/(?:0[1-9]|1[0-2])/"#)
    private static let yearSegment = Pattern(#"^(?:19|20)\d{2}$"#)
    private static let blogSections: Set<String> = [
        "blog", "log", "posts", "news", "journal", "articles",
        "updates", "notes", "entries", "changelog", "announcements",
    ]
    private static let skipSegments: Set<String> = [
        "tag", "tags", "category", "categories", "author", "authors",
        "page", "pages", "feed", "rss", "atom", "archive", "archives",
        "search", "login", "signin", "signup", "account", "about", "contact", "privacy", "terms",
    ]
    private static let feedExtensions = [".xml", ".rss", ".atom", ".json"]
    private static let maxFeedItems = 100

    // MARK: Feed autodiscovery

    /// Finds public `<link rel="alternate">` RSS/Atom/JSON Feed URLs declared in HTML.
    static func discoverFeeds(html: String, baseUrl: URL) -> [URL] {
        var out: [URL] = []
        var seen = Set<String>()
        for match in linkTag.each(html) {
            let attrs = parseAttrs(match.groups[1])
            let rel = (attrs["rel"] ?? "").lowercased().split(whereSeparator: \.isWhitespace).map(String.init)
            guard rel.contains("alternate") else { continue }
            let rawType = (attrs["type"] ?? "").split(separator: ";", maxSplits: 1).first.map { $0.trimmingCharacters(in: .whitespaces).lowercased() } ?? ""
            let href = Web.decode(attrs["href"] ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let title = Web.decode(attrs["title"] ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            guard !href.isEmpty else { continue }
            let isFeed: Bool = switch rawType {
            case "application/rss+xml", "text/rss+xml", "application/atom+xml", "text/atom+xml", "application/feed+json": true
            case "application/json": href.lowercased().contains("feed") || title.lowercased().contains("feed")
            default: false
            }
            guard isFeed,
                  let resolved = URL(string: href, relativeTo: baseUrl)?.absoluteURL,
                  let scheme = resolved.scheme?.lowercased(), scheme == "http" || scheme == "https",
                  PageReading.isPublic(resolved.absoluteString) else { continue }
            let cleaned = StandingWatchRules.cleanUrl(resolved.absoluteString)
            let key = StandingWatchRules.canonicalUrl(cleaned)
            if seen.insert(key).inserted, let cleanUrl = URL(string: cleaned) {
                out.append(cleanUrl)
            }
        }
        return out
    }

    // MARK: Dated permalink and parent blog-index discovery

    /// True when a URL looks like a dated or nested blog post permalink under a blog/log section,
    /// where future updates appear as sibling posts rather than modifying the original URL.
    static func isDatedPostPermalink(_ url: URL) -> Bool {
        parentIndexURLs(for: url).isEmpty == false
    }

    /// Returns candidate parent listing URLs (e.g., `/blog`, `/log`) for a dated/nested post permalink.
    static func parentIndexURLs(for url: URL) -> [URL] {
        guard let scheme = url.scheme?.lowercased(), scheme == "http" || scheme == "https",
              let host = url.host, PageReading.isPublic(url.absoluteString) else { return [] }
        let segments = url.path.split(separator: "/").map(String.init).filter { !$0.isEmpty }
        guard segments.count >= 2 else { return [] }
        let last = segments.last!
        guard !blogSections.contains(last.lowercased()) else { return [] }
        let lower = segments.map { $0.lowercased() }
        let blogDirIdx = lower.dropLast().lastIndex(where: { blogSections.contains($0) })
        let chosen: [String]?
        if let blogDirIdx {
            chosen = Array(segments[0...blogDirIdx])
        } else if yearMonthPath.matches(url.path) {
            let yearIdx = lower.firstIndex(where: { yearSegment.matches($0) }) ?? 0
            chosen = yearIdx > 0 ? Array(segments[0..<yearIdx]) : []
        } else if segments.count == 2 && monthWords.matches(last) {
            chosen = [segments[0]]
        } else {
            chosen = nil
        }
        guard let chosen else { return [] }
        var comps = URLComponents()
        comps.scheme = scheme
        comps.host = host
        comps.port = url.port
        comps.path = chosen.isEmpty ? "/" : "/" + chosen.joined(separator: "/")
        return comps.url.map { [$0] } ?? []
    }

    /// Extracts same-host post links nested under `indexUrl`'s path prefix, excluding the index itself,
    /// `originalUrl`, feeds, and taxonomy/pagination links.
    static func extractBlogIndexLinks(html: String, indexUrl: URL, originalUrl: URL) -> [FeedItem] {
        let indexKey = StandingWatchRules.canonicalUrl(indexUrl.absoluteString)
        let originalKey = StandingWatchRules.canonicalUrl(originalUrl.absoluteString)
        let indexPath = indexUrl.path.hasSuffix("/") ? String(indexUrl.path.dropLast()) : indexUrl.path
        guard let indexHost = indexUrl.host?.lowercased() else { return [] }
        let normHost = indexHost.hasPrefix("www.") ? String(indexHost.dropFirst(4)) : indexHost

        var out: [FeedItem] = []
        var seen = Set<String>()
        for m in anchorTag.each(html) {
            let rawHref = Web.decode(m.groups[1] + m.groups[2] + m.groups[3]).trimmingCharacters(in: .whitespacesAndNewlines)
            guard !rawHref.isEmpty, !rawHref.hasPrefix("#"), !rawHref.lowercased().hasPrefix("mailto:"),
                  !rawHref.lowercased().hasPrefix("javascript:") else { continue }
            guard let u = URL(string: rawHref, relativeTo: indexUrl)?.absoluteURL,
                  let scheme = u.scheme?.lowercased(), scheme == "http" || scheme == "https",
                  let h = u.host?.lowercased() else { continue }
            let cleanHost = h.hasPrefix("www.") ? String(h.dropFirst(4)) : h
            guard cleanHost == normHost, PageReading.isPublic(u.absoluteString), !PageKinds.isAd(u.absoluteString) else { continue }
            let path = u.path.hasSuffix("/") ? String(u.path.dropLast()) : u.path
            let lowerPath = path.lowercased()
            if !indexPath.isEmpty && !lowerPath.hasPrefix(indexPath.lowercased() + "/") { continue }
            if indexPath.isEmpty && !yearMonthPath.matches(u.path) { continue }
            let segs = u.path.split(separator: "/").map { $0.lowercased() }.filter { !$0.isEmpty }
            guard !segs.isEmpty, !segs.contains(where: { skipSegments.contains($0) }),
                  !feedExtensions.contains(where: { lowerPath.hasSuffix($0) }) else { continue }
            let cleaned = StandingWatchRules.cleanUrl(u.absoluteString)
            let key = StandingWatchRules.canonicalUrl(cleaned)
            guard key != indexKey, key != originalKey, seen.insert(key).inserted else { continue }
            let label = String(Web.plain(m.groups[4]).trimmingCharacters(in: .whitespacesAndNewlines).prefix(200))
            out.append(FeedItem(id: key, url: cleaned, title: label))
            if out.count >= maxFeedItems { break }
        }
        return out
    }

    // MARK: Feed parsing (JSON Feed, RSS 2.0, Atom 1.0)

    static func parse(data: Data, contentType: String = "", baseUrl: URL? = nil) -> ParsedFeed? {
        guard !data.isEmpty, data.count <= 2_000_000 else { return nil }
        let ct = contentType.lowercased()
        let text = String(decoding: data, as: UTF8.self).trimmingCharacters(in: CharacterSet(charactersIn: "\u{FEFF}").union(.whitespacesAndNewlines))
        guard !text.isEmpty else { return nil }
        if ct.contains("json") || text.hasPrefix("{") {
            return parseJSONFeed(text, baseUrl: baseUrl)
        }
        let lower = text.lowercased()
        if lower.hasPrefix("<!doctype html") || lower.hasPrefix("<html") {
            return nil
        }
        if ct.contains("xml") || ct.contains("rss") || ct.contains("atom") || text.hasPrefix("<") {
            return parseXMLFeed(data, baseUrl: baseUrl)
        }
        return nil
    }

    static func parseJSONFeed(_ text: String, baseUrl: URL? = nil) -> ParsedFeed? {
        guard let root = JSON.parse(text), root.fields != nil else { return nil }
        let version = (root["version"]?.text ?? "").lowercased()
        let itemsJson = root["items"]?.items
        guard version.contains("jsonfeed.org/version") || root["home_page_url"] != nil else { return nil }
        guard let itemsJson else { return nil }
        let feedTitle = (root["title"]?.text ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        let siteUrl = resolve(root["home_page_url"]?.text ?? "", baseUrl: baseUrl)
        var items: [FeedItem] = []
        for row in itemsJson.prefix(maxFeedItems) {
            let rawUrl = (row["url"]?.text ?? row["external_url"]?.text ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let resolved = resolve(rawUrl, baseUrl: baseUrl)
            let cleanResolved = resolved.isEmpty ? "" : StandingWatchRules.cleanUrl(resolved)
            let id = (row["id"]?.text ?? row["id"]?.word ?? cleanResolved).trimmingCharacters(in: .whitespacesAndNewlines)
            guard !cleanResolved.isEmpty || !id.isEmpty else { continue }
            let title = (row["title"]?.text ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let published = (row["date_published"]?.text ?? row["date_modified"]?.text ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let normDate = SearchNormal.day(published)
            let rawSummary = row["summary"]?.text ?? row["content_text"]?.text ?? row["content_html"]?.text ?? ""
            let summary = String(Web.plain(rawSummary).prefix(StandingWatchRules.maxQuoteChars))
            items.append(FeedItem(
                id: id.isEmpty ? cleanResolved : id,
                url: cleanResolved,
                title: title,
                publishedAt: normDate.isEmpty ? published : normDate,
                summary: summary
            ))
        }
        return ParsedFeed(format: .json, title: feedTitle, siteUrl: siteUrl, items: items)
    }

    static func parseXMLFeed(_ data: Data, baseUrl: URL? = nil) -> ParsedFeed? {
        let delegate = FeedXMLParser(baseUrl: baseUrl, maxItems: maxFeedItems, maxSummary: StandingWatchRules.maxQuoteChars)
        let parser = XMLParser(data: data)
        parser.shouldProcessNamespaces = false
        parser.shouldReportNamespacePrefixes = false
        parser.shouldResolveExternalEntities = false
        parser.delegate = delegate
        guard parser.parse(), let format = delegate.format else { return nil }
        return ParsedFeed(format: format, title: delegate.feedTitle, siteUrl: delegate.siteUrl, items: delegate.items)
    }

    /// Returns items not already present in `seenIds` (matches Android `WatchFeeds.newItems`: checks id and canonical URL).
    static func newItems(in feed: [FeedItem], seenIds: Set<String>) -> [FeedItem] {
        var out: [FeedItem] = []
        var localSeen = Set<String>()
        for item in feed {
            let key = item.url.isEmpty ? "" : StandingWatchRules.canonicalUrl(item.url)
            let idHit = !item.id.isEmpty && seenIds.contains(item.id)
            let urlHit = !key.isEmpty && seenIds.contains(key)
            if idHit || urlHit { continue }
            let dedup = key.isEmpty ? item.id : key
            if !dedup.isEmpty && localSeen.insert(dedup).inserted { out.append(item) }
        }
        return out
    }

    static func seenKeys(of items: [FeedItem]) -> [String] {
        var out: [String] = []
        var seen = Set<String>()
        for item in items {
            if !item.id.isEmpty && seen.insert(item.id).inserted { out.append(item.id) }
            if !item.url.isEmpty {
                let canon = StandingWatchRules.canonicalUrl(item.url)
                if !canon.isEmpty && seen.insert(canon).inserted { out.append(canon) }
            }
        }
        return out
    }

    // MARK: Helpers

    private static func resolve(_ raw: String, baseUrl: URL?) -> String {
        let t = Web.decode(raw).trimmingCharacters(in: .whitespacesAndNewlines)
        guard !t.isEmpty else { return "" }
        guard let u = URL(string: t, relativeTo: baseUrl)?.absoluteURL,
              let scheme = u.scheme?.lowercased(), scheme == "http" || scheme == "https" else { return "" }
        var comps = URLComponents(url: u, resolvingAgainstBaseURL: false)
        comps?.fragment = nil
        return comps?.url?.absoluteString ?? u.absoluteString
    }

    private static func parseAttrs(_ raw: String) -> [String: String] {
        var out: [String: String] = [:]
        for m in attrPair.each(raw) {
            let key = m.groups[1].lowercased()
            let val = !m.groups[2].isEmpty ? m.groups[2] : (!m.groups[3].isEmpty ? m.groups[3] : m.groups[4])
            out[key] = val
        }
        return out
    }
}

/// Safe `XMLParserDelegate` for RSS 2.0 and Atom 1.0 with external entity resolution disabled.
nonisolated private final class FeedXMLParser: NSObject, XMLParserDelegate {
    let baseUrl: URL?
    let maxItems: Int
    let maxSummary: Int
    var format: FeedFormat?
    var feedTitle = ""
    var siteUrl = ""
    var items: [FeedItem] = []

    private var stack: [String] = []
    private var inItem = false
    private var buffer = ""
    private var itemId = ""
    private var itemUrl = ""
    private var itemTitle = ""
    private var itemDate = ""
    private var itemSummary = ""
    private var atomHasAlternate = false

    init(baseUrl: URL?, maxItems: Int, maxSummary: Int) {
        self.baseUrl = baseUrl
        self.maxItems = maxItems
        self.maxSummary = maxSummary
    }

    private func localName(_ elementName: String) -> String {
        let lower = elementName.lowercased()
        if let colon = lower.lastIndex(of: ":") {
            return String(lower[lower.index(after: colon)...])
        }
        return lower
    }

    func parser(_ parser: XMLParser, didStartElement elementName: String, namespaceURI: String?, qualifiedName qName: String?, attributes attributeDict: [String: String] = [:]) {
        let full = elementName.lowercased()
        let name = localName(full)
        stack.append(full)
        buffer = ""

        if stack.count == 1 {
            if name == "rss" || name == "rdf" {
                format = .rss
            } else if name == "feed" {
                format = .atom
            } else {
                parser.abortParsing()
            }
            return
        }
        guard format != nil else {
            parser.abortParsing()
            return
        }
        if (name == "item" || name == "entry") && items.count < maxItems {
            inItem = true
            itemId = ""
            itemUrl = ""
            itemTitle = ""
            itemDate = ""
            itemSummary = ""
            atomHasAlternate = false
        } else if name == "link" {
            let lowerAttrs = Dictionary(uniqueKeysWithValues: attributeDict.map { ($0.key.lowercased(), $0.value) })
            if let href = lowerAttrs["href"]?.trimmingCharacters(in: .whitespacesAndNewlines), !href.isEmpty {
                let rel = (lowerAttrs["rel"] ?? "alternate").lowercased()
                if inItem {
                    if rel == "alternate" && !atomHasAlternate {
                        itemUrl = href
                        atomHasAlternate = true
                    } else if itemUrl.isEmpty && rel != "enclosure" && rel != "self" {
                        itemUrl = href
                    }
                } else if siteUrl.isEmpty && (rel == "alternate" || rel.isEmpty) {
                    siteUrl = resolve(href)
                }
            }
        }
    }

    func parser(_ parser: XMLParser, foundCharacters string: String) {
        buffer.append(string)
    }

    func parser(_ parser: XMLParser, foundCDATA CDATABlock: Data) {
        if let s = String(data: CDATABlock, encoding: .utf8) {
            buffer.append(s)
        }
    }

    func parser(_ parser: XMLParser, didEndElement elementName: String, namespaceURI: String?, qualifiedName qName: String?) {
        let full = elementName.lowercased()
        let name = localName(full)
        let text = buffer.trimmingCharacters(in: .whitespacesAndNewlines)

        if inItem {
            switch name {
            case "title":
                if itemTitle.isEmpty { itemTitle = Web.plain(text) }
            case "link":
                if itemUrl.isEmpty && !text.isEmpty { itemUrl = text }
            case "guid", "id":
                if itemId.isEmpty && !text.isEmpty { itemId = text }
            case "pubdate", "published", "updated", "date":
                if itemDate.isEmpty && !text.isEmpty {
                    let norm = SearchNormal.day(text)
                    itemDate = norm.isEmpty ? text : norm
                }
            case "description", "summary":
                if itemSummary.isEmpty && !text.isEmpty { itemSummary = String(Web.plain(text).prefix(maxSummary)) }
            case "content", "encoded":
                if itemSummary.isEmpty && !text.isEmpty { itemSummary = String(Web.plain(text).prefix(maxSummary)) }
            case "item", "entry":
                let resolved = resolve(itemUrl)
                let cleaned = resolved.isEmpty ? "" : StandingWatchRules.cleanUrl(resolved)
                let id = itemId.isEmpty ? cleaned : itemId
                if !id.isEmpty || !cleaned.isEmpty {
                    items.append(FeedItem(
                        id: id.isEmpty ? cleaned : id,
                        url: cleaned,
                        title: itemTitle,
                        publishedAt: itemDate,
                        summary: itemSummary
                    ))
                }
                inItem = false
            default:
                break
            }
        } else {
            let parent = stack.dropLast().last.map(localName) ?? ""
            if name == "title" && feedTitle.isEmpty && !text.isEmpty && (parent == "channel" || parent == "feed") {
                feedTitle = Web.plain(text)
            } else if name == "link" && siteUrl.isEmpty && !text.isEmpty && parent == "channel" {
                siteUrl = resolve(text)
            }
        }

        if !stack.isEmpty { stack.removeLast() }
        buffer = ""
    }

    private func resolve(_ raw: String) -> String {
        let t = Web.decode(raw).trimmingCharacters(in: .whitespacesAndNewlines)
        guard !t.isEmpty else { return "" }
        guard let u = URL(string: t, relativeTo: baseUrl)?.absoluteURL,
              let scheme = u.scheme?.lowercased(), scheme == "http" || scheme == "https" else { return "" }
        var comps = URLComponents(url: u, resolvingAgainstBaseURL: false)
        comps?.fragment = nil
        return comps?.url?.absoluteString ?? u.absoluteString
    }
}
