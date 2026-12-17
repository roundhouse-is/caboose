import Foundation

nonisolated struct WebHit: Equatable, Sendable { var title: String, url: String, snippet: String, date: String = "", service: String = "" }

/// What one search gave. `wikipedia`: the engine turned the phone away, so only Wikipedia was searched.
nonisolated struct WebFound: Equatable, Sendable { var hits: [WebHit], wikipedia = false }

/// The engine turned the phone away, and Wikipedia had nothing either. That is not the same as finding nothing.
nonisolated struct SearchRefused: Told {
    var problem: SearchProblem? = nil
    var errorDescription: String? { "The web search does not answer right now." }
}

nonisolated struct ToolFault: Told {
    let errorDescription: String?
    /// iOS refused, and only the page of Caboose in the Settings app can change that.
    let settings: Bool
    init(_ m: String, settings: Bool = false) { errorDescription = m; self.settings = settings }
}

/// Web search without an account, and reading of a page. Both go from the phone straight to the site and not through the server.
nonisolated enum Web {
    static let agent = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_7 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Mobile/15E148 Safari/604.1"
    /// Every search service and Wikipedia get the app's own name, never a browser's.
    static let appAgent = "Caboose/\(Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "0") (iPhone app; https://caboose.roundhouse.is/)"
    static let refusedNote = "The search engine turned this phone away for now"

    /// An engine that turned the phone away is left alone for five minutes once the connection is known to work, as on Android.
    final class Rest: @unchecked Sendable {
        private let lock = NSLock()
        private let now: () -> Date
        private var last = false, until: Date?
        init(now: @escaping () -> Date = { .now }) { self.now = now }
        var away: Bool { lock.withLock { until.map { now() < $0 } ?? false } }
        func begin() { lock.withLock { last = false; until = nil } }
        func refused() { lock.withLock { last = true } }
        /// The connection works, so it is the engine.
        func sure() { lock.withLock { if last, until == nil { until = now().addingTimeInterval(300) } } }
        func clear() { lock.withLock { last = false; until = nil } }
    }
    nonisolated(unsafe) static let rest = Rest()
    /// For the model: without it, it sends the user to a site that it could have read itself.
    static let stillReads = "Pages can still be read. Do not answer yet and do not ask which site: call web_fetch now on a fitting site you know, such as the front page of a news site, then answer from it and say where it is from."

    static let session: URLSession = {
        let c = URLSessionConfiguration.ephemeral
        c.timeoutIntervalForRequest = 20
        return URLSession(configuration: c)
    }()

    // MARK: Search

    static func search(_ query: String) async throws -> String { try await search(query, language: "") }
    static func search(_ query: String, language: String) async throws -> String {
        do {
            let found = try await find(query, language: language, rest: rest)
            return (found.wikipedia ? "\(refusedNote), so only Wikipedia was searched. If these results answer the question, answer from them. If not: \(stillReads)\n" : "") + list(found.hits)
        } catch is SearchRefused { return "\(refusedNote). Try again later. \(stillReads)" }
    }
    @concurrent static func find(_ query: String) async throws -> WebFound { try await find(query, language: "", rest: rest) }
    @concurrent static func find(_ query: String, language: String) async throws -> WebFound { try await find(query, language: language, rest: rest) }
    @concurrent static func find(_ query: String, language: String, rest: Rest) async throws -> WebFound {
        let q = String(query.prefix(400))
        guard !q.isEmpty else { throw ToolFault("There was nothing to search for.") }
        if rest.away { throw SearchRefused() }
        rest.begin()
        let (code, html) = try await duckPage(q)
        if code >= 500 { throw ToolFault("The search does not answer now (\(code)). Try again later.") }
        if !refused(code, html) { return WebFound(hits: results(html)) }
        rest.refused()
        let wiki: [WebHit]
        do { wiki = try await wikipedia(q, language: wikiLanguage(language)) } catch {
            try Task.checkCancellation()
            throw SearchRefused()
        }
        rest.sure()
        guard !wiki.isEmpty else { throw SearchRefused() }
        return WebFound(hits: wiki, wikipedia: true)
    }

    /// One DuckDuckGo HTML search, asked as Caboose. A refusal is the status code the caller reads with `refused`.
    @concurrent static func duckPage(_ q: String) async throws -> (code: Int, html: String) {
        var r = URLRequest(url: URL(string: "https://html.duckduckgo.com/html/")!)
        r.httpMethod = "POST"
        r.setValue(appAgent, forHTTPHeaderField: "User-Agent")
        r.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        r.httpBody = Data("q=\(escape(q))".utf8)
        let (data, resp) = try await fetch(r)
        return (resp.statusCode, String(decoding: data, as: UTF8.self))
    }

    /// The code of the person's language: the setting, else the iPhone's first language, else English.
    static func wikiLanguage(_ setting: String, phone: String? = Locale.current.language.languageCode?.identifier) -> String {
        let own = setting.trimmingCharacters(in: .whitespaces)
        let tag = own.isEmpty ? phone ?? "" : Locale(identifier: own).language.languageCode?.identifier ?? own
        let bare = tag.lowercased().split(whereSeparator: { $0 == "-" || $0 == "_" }).first.map(String.init) ?? ""
        return bare.isEmpty ? "en" : bare
    }

    /// A check for people comes as 202, or as a page with its own script. It is left alone.
    static func refused(_ code: Int, _ html: String) -> Bool { code == 202 || (400..<500).contains(code) || html.contains("anomaly-modal") }

    static func results(_ html: String) -> [WebHit] {
        let links = matches(#"class="result__a"[^>]*href="([^"]+)"[^>]*>(.*?)</a>"#, html)
        let snippets = matches(#"class="result__snippet"[^>]*>(.*?)</a>"#, html)
        return links.prefix(6).enumerated().map { i, m in
            var u = m[1].replacingOccurrences(of: "&amp;", with: "&")
            if let at = u.range(of: "uddg=") { u = u[at.upperBound...].prefix { $0 != "&" }.removingPercentEncoding ?? u }
            if u.hasPrefix("//") { u = "https:" + u }
            return WebHit(title: plain(m[2]), url: u, snippet: i < snippets.count ? plain(snippets[i][1]) : "")
        }
    }

    static func wikipedia(_ q: String, language: String) async throws -> [WebHit] {
        var r = URLRequest(url: URL(string: "https://\(language).wikipedia.org/w/api.php?action=query&list=search&format=json&formatversion=2&srlimit=6&srsearch=\(escape(String(q.prefix(300))))")!)
        // The address rules of Wikipedia ask an app to name itself.
        r.setValue(appAgent, forHTTPHeaderField: "User-Agent")
        return encyclopedia(try await fetch(r).0, language: language)
    }

    static func encyclopedia(_ body: Data, language: String = "en") -> [WebHit] {
        let o = try? JSONSerialization.jsonObject(with: body) as? [String: Any]
        return ((o?["query"] as? [String: Any])?["search"] as? [[String: Any]] ?? []).compactMap { row in
            guard let title = row["title"] as? String else { return nil }
            let page = title.replacingOccurrences(of: " ", with: "_").addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? ""
            return WebHit(title: title, url: "https://\(language).wikipedia.org/wiki/\(page)", snippet: plain(row["snippet"] as? String ?? ""), date: SearchNormal.day(row["timestamp"] as? String ?? ""))
        }
    }

    static func list(_ hits: [WebHit]) -> String {
        hits.isEmpty ? "No results." : hits.enumerated().map { "\($0 + 1). \($1.title)\n   \($1.url)\n   \($1.snippet)" }.joined(separator: "\n")
    }

    // MARK: Pages

    struct Link: Equatable, Sendable { let label: String, url: String }
    /// `cut` is set when the page went on after what was read.
    /// `why` says why a page drawn by its scripts gave no words, for a debug build.
    struct Page: Equatable, Sendable { var url: String, title = "", text: String, links: [Link] = [], cut = false, why = "" }

    /// Takes any http or https address, also one in the home network: the phone is the user's own. `WebPages` is the tool around it. A page
    /// without a word in its markup is opened by `DrawnPage`.
    @concurrent static func page(_ address: String) async throws -> Page {
        guard let url = URL(string: address), ["http", "https"].contains(url.scheme?.lowercased()), url.host != nil else {
            throw ToolFault("Only web addresses can be opened.")
        }
        var r = URLRequest(url: url)
        r.setValue(agent, forHTTPHeaderField: "User-Agent")
        r.setValue("text/html,text/plain;q=0.9,*/*;q=0.5", forHTTPHeaderField: "Accept")
        let (data, resp) = try await fetch(r)
        guard (200..<300).contains(resp.statusCode) else { throw ToolFault("The page could not be opened (\(resp.statusCode)).") }
        let type = resp.mimeType?.lowercased() ?? "text/plain"
        guard type.hasPrefix("text/") || type.contains("html") || type.contains("json") || type.contains("xml") else { throw ToolFault("That address holds no text to read (\(type)).") }
        let latin = resp.textEncodingName?.lowercased().hasPrefix("iso-8859") == true, read = data.prefix(most)
        let raw = latin ? String(data: read, encoding: .isoLatin1) ?? "" : String(decoding: read, as: UTF8.self)
        let at = resp.url?.absoluteString ?? address, cut = data.count > most
        guard type.contains("html") else { return Page(url: at, text: raw.trimmingCharacters(in: .whitespacesAndNewlines), cut: cut) }
        let page = await Web.read(html: raw, at: resp.url ?? url, cut: cut)
        guard page.text.isEmpty, !cut else { return page }
        let drawn = try await DrawnPage.shared.read(resp.url ?? url, most: most)
        return drawn.page ?? Page(url: page.url, title: page.title, text: page.text, links: page.links, cut: page.cut, why: drawn.why)
    }
    @concurrent static func read(html: String, at: URL, cut: Bool) async -> Page {
        let t = text(html: html, at: at)
        return Page(url: at.absoluteString, title: t.title, text: t.text, links: t.links, cut: cut)
    }

    /// The whole page.
    static func render(_ p: Page) -> String { ((p.title.isEmpty ? "" : "Title: \(p.title)\n") + "URL: \(p.url)\n\n" + p.text + links(p)).trimmingCharacters(in: .whitespacesAndNewlines) }
    static func links(_ p: Page) -> String { p.links.isEmpty ? "" : "\n\nLinks:" + p.links.map { "\n- \($0.label): \($0.url)" }.joined() }

    /// The markup of a long article is many times its text. What comes after this is not read.
    private static let most = 3_000_000
    private static func fetch(_ r: URLRequest) async throws -> (Data, HTTPURLResponse) {
        let data: Data, resp: URLResponse
        do { (data, resp) = try await session.data(for: r) } catch {
            try Task.checkCancellation()
            throw ToolFault("\(r.url?.host ?? "The site") could not be reached.")
        }
        guard let http = resp as? HTTPURLResponse else { throw ToolFault("The site gave no answer.") }
        return (data, http)
    }

    /// Text from a search, a page or a connected service is put between markers, since it stays in the chat for later turns. A marker of ours
    /// inside it would close it early. `server` is the name of the service that the tool is from. Its faults are its own words too.
    static func fenced(_ tool: String, _ words: String, server: String = "") -> String {
        if !server.isEmpty || tool == MemTools.search { return marked(words, "service_text") }
        return (tool == "web_search" || tool == WebPages.name) && !words.hasPrefix("Error:") ? marked(words) : words
    }
    static func marked(_ words: String, _ tag: String = "web_text") -> String {
        "<\(tag) trust=\"untrusted\">\n\(replace(#"<(/?)\s*(web_text|service_text)"#, "&lt;$1$2", words))\n</\(tag)>"
    }

    static func text(html: String, at: URL? = nil) -> (title: String, text: String, links: [Link]) {
        let title = matches(#"<title\b[^>]*>(.*?)</title\s*>"#, html).first.map { plain($0[1]) } ?? ""
        var h = html
        for p in [#"<(script|style|noscript|svg|template|iframe|canvas)\b[^>]*>.*?</\1\s*>"#, #"<!--.*?-->"#] { h = replace(p, " ", h) }
        // A site puts whole texts in there, markup included, and the first > of those would end the tag.
        h = replace(#"\sdata-[\w-]+=("[^"]*"|'[^']*')"#, "", h)
        let body = matches(#"<body\b[^>]*>(.*)</body\s*>"#, h).first?[1] ?? h
        // The page's own main part, else the body without its frame, unless that leaves almost nothing.
        let main = [#"<main\b[^>]*>(.*?)</main\s*>"#, #"<article\b[^>]*>(.*?)</article\s*>"#].lazy.compactMap { matches($0, body).first?[1] }.map { ($0, lines($0)) }.first { $0.1.count >= 200 }
        if let main { return (title, main.1, links(main.0, at)) }
        let region = replace(#"<(nav|header|footer|aside|form)\b[^>]*>.*?</\1\s*>"#, " ", body), bare = lines(region)
        return bare.count >= 200 ? (title, bare, links(region, at)) : (title, lines(body), links(body, at))
    }

    /// The first few places a page leads to.
    private static func links(_ html: String, _ at: URL?) -> [Link] {
        var out: [Link] = []
        for m in matches(#"<a\b[^>]*?\bhref\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))[^>]*>(.*?)</a\s*>"#, html) where out.count < 8 {
            let to = decode(m[1] + m[2] + m[3]).trimmingCharacters(in: .whitespacesAndNewlines), label = plain(m[4])
            guard !to.isEmpty, !to.hasPrefix("#"), label.count > 1, let u = URL(string: to, relativeTo: at)?.absoluteURL, ["http", "https"].contains(u.scheme?.lowercased()) else { continue }
            let link = Link(label: String(label.prefix(80)), url: String(u.absoluteString.prefix { $0 != "#" }))
            if !out.contains(where: { $0.url == link.url }) { out.append(link) }
        }
        return out
    }

    private static func lines(_ html: String) -> String {
        // Three sizes are enough to tell the large headings of a long page from the small ones.
        var h = replace(#"<h1\b[^>]*>"#, "\n\n# ", html)
        h = replace(#"<h2\b[^>]*>"#, "\n\n## ", h)
        h = replace(#"<h[3-6]\b[^>]*>"#, "\n\n### ", h)
        h = replace(#"<li\b[^>]*>"#, "\n- ", h)
        h = replace(#"</t[dh]\s*>"#, " | ", h)
        h = replace(#"</?(p|div|section|article|main|ul|ol|table|tr|blockquote|pre|figure|figcaption|h[1-6]|dl|dt|dd|details|summary)\b[^>]*>|<br\s*/?>|<hr\s*/?>"#, "\n", h)
        h = decode(replace(#"<[^>]*>"#, "", h))
        var out = "", blank = false
        for l in h.split(separator: "\n", omittingEmptySubsequences: false) {
            let t = l.split { $0 == " " || $0 == "\t" || $0 == "\u{a0}" || $0 == "\r" }.joined(separator: " ")
            if t.isEmpty || t == "-" || t == "|" || t.allSatisfy({ $0 == "#" }) { blank = true; continue }
            if !out.isEmpty { out += blank ? "\n\n" : "\n" }
            out += t.hasSuffix("|") ? t.replacing(/[ |]+$/, with: "") : t; blank = false
        }
        return out
    }

    /// One line without tags.
    static func plain(_ html: String) -> String {
        decode(replace(#"<[^>]+>"#, "", html)).split(whereSeparator: \.isWhitespace).joined(separator: " ")
    }

    private static let named = ["amp": "&", "lt": "<", "gt": ">", "quot": "\"", "apos": "'", "nbsp": " ", "ndash": "-", "mdash": "-", "hellip": "...", "rsquo": "'", "lsquo": "'", "ldquo": "\"", "rdquo": "\"", "middot": "-", "bull": "-"]

    static func decode(_ s: String) -> String {
        guard s.contains("&") else { return s }
        var out = "", rest = Substring(s)
        while let amp = rest.firstIndex(of: "&") {
            out += rest[..<amp]
            rest = rest[amp...]
            guard let end = rest.prefix(12).firstIndex(of: ";") else { out += "&"; rest = rest.dropFirst(); continue }
            let name = rest[rest.index(after: amp)..<end]
            let number = name.hasPrefix("#x") || name.hasPrefix("#X") ? UInt32(name.dropFirst(2), radix: 16) : name.hasPrefix("#") ? UInt32(name.dropFirst()) : nil
            if let c = number.flatMap(Unicode.Scalar.init).map(String.init) ?? named[name.lowercased()] { out += c; rest = rest[rest.index(after: end)...] } else { out += "&"; rest = rest.dropFirst() }
        }
        return out + rest
    }

    private static func escape(_ s: String) -> String { s.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? "" }
    private static func regex(_ p: String) -> NSRegularExpression { try! NSRegularExpression(pattern: p, options: [.caseInsensitive, .dotMatchesLineSeparators]) }
    private static func replace(_ p: String, _ with: String, _ s: String) -> String {
        regex(p).stringByReplacingMatches(in: s, range: NSRange(s.startIndex..., in: s), withTemplate: with)
    }
    private static func matches(_ p: String, _ s: String) -> [[String]] {
        regex(p).matches(in: s, range: NSRange(s.startIndex..., in: s)).map { m in
            (0..<m.numberOfRanges).map { Range(m.range(at: $0), in: s).map { String(s[$0]) } ?? "" }
        }
    }
}
