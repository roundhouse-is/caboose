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

/// The page answered with a refusal or another status that is not a page to read.
nonisolated struct PageAnswered: Error, Told {
    let status: Int
    let page: Web.Page?
    var errorDescription: String? { "The page could not be opened (\(status))." }
}

/// Text from another source is put between markers, so it stays data in later turns. The words and marks are those of Android.
nonisolated enum WebText {
    static let webTag = "web_text", serviceTag = "service_text"
    private static let safeMark = Finder(#"(?i)<(/?)\s*(web_text|service_text)"#)
    private static let open = Finder(#"^<(?:web_text|service_text) trust="untrusted">\n"#)
    /// With what a computer says, see `ComputerTools`.
    private static let anyOpen = Finder(#"<(?:web_text|service_text|computer_text) trust="untrusted">\n?"#)
    private static let close = Finder(#"\n</(?:web_text|service_text|computer_text)>"#)

    static func safe(_ s: String) -> String { safeMark.replacing(s) { "&lt;\($0[1])\($0[2])" } }
    static func web(_ shown: String) -> String { "<\(webTag) trust=\"untrusted\">\n\(safe(shown))\n</\(webTag)>" }
    static func service(_ shown: String) -> String { "<\(serviceTag) trust=\"untrusted\">\n\(safe(shown))\n</\(serviceTag)>" }
    static let marks = web("").count

    static func wrap(_ tool: String, _ shown: String) -> String {
        if !["web_search", "web_fetch", "research"].contains(tool) || shown.hasPrefix("Error:") { return shown }
        return web(shown)
    }
    @MainActor static func wrap(_ tool: Tool, _ shown: String) -> String {
        if tool.reads != nil || tool.name == MemTools.search || !tool.server.isEmpty { return service(shown) }
        return wrap(tool.name, shown)
    }
    /// For the screen: `s` without a mark at its start.
    static func plain(_ s: String) -> String {
        let t = open.replacing(s) { _ in "" }
        return t == s ? s : close.replacing(t) { _ in "" }
    }
    static func unfenced(_ s: String) -> String { close.replacing(anyOpen.replacing(s) { _ in "" }) { _ in "" } }
}

/// Web search without an account, and reading of a page. Both go from the phone straight to the site and not through the server.
nonisolated enum Web {
    static let agent = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_7 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Mobile/15E148 Safari/604.1"
    /// Every search service and Wikipedia get the app's own name, never a browser's.
    static let appAgent = "Caboose/\(Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "0") (iPhone app; https://caboose.roundhouse.is/)"
    /// The line under an answer when a search did not work and asking again can help. The reason is on the card and never in this line. The Android app says the same.
    static let didNotWork = "The web search did not work. Ask again in a little while."
    /// The same where asking again does not help: the key was refused or the allowance is used up.
    static let inSettings = "That service needs a look in Settings."
    static let needsSettings = "The web search did not work. \(inSettings)"
    /// Beside a search that found something, as the end of the source line.
    static let oneDidNotWork = "One of the web searches did not work.", someDidNotWork = "Some of the web searches did not work."
    static func failedNote(_ problem: SearchProblem?) -> String { problem?.inSettings == true ? needsSettings : didNotWork }
    static func isDidNotWork(_ note: String) -> Bool { note == didNotWork || note == needsSettings }
    /// What a service said in its own words, after "It said:", is not ours to show: it can name a key or an address.
    static func withoutQuote(_ why: String) -> String {
        var w = (why.components(separatedBy: " It said:").first ?? why).trimmingCharacters(in: .whitespaces)
        if w.hasSuffix(".") { w.removeLast() }
        return w
    }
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
        return URLSession(configuration: c, delegate: NoRedirect(), delegateQueue: nil)
    }()

    // MARK: Search

    static func search(_ query: String) async throws -> String { try await search(query, language: "") }
    static func search(_ query: String, language: String, ephemeral: Bool = false) async throws -> String {
        do {
            let found = try await find(query, language: language, rest: rest, ephemeral: ephemeral)
            return (found.wikipedia ? "\(refusedNote), so only Wikipedia was searched. If these results answer the question, answer from them. If not: \(stillReads)\n" : "") + list(found.hits)
        } catch is SearchRefused { return "\(refusedNote). Try again later. \(stillReads)" }
    }
    @concurrent static func find(_ query: String) async throws -> WebFound { try await find(query, language: "", rest: rest) }
    @concurrent static func find(_ query: String, language: String) async throws -> WebFound { try await find(query, language: language, rest: rest) }
    @concurrent static func find(_ query: String, language: String, rest: Rest, ephemeral: Bool = false) async throws -> WebFound {
        let q = String(query.prefix(400))
        guard !q.isEmpty else { throw ToolFault("There was nothing to search for.") }
        if rest.away { throw SearchRefused() }
        rest.begin()
        let (code, html) = try await duckPage(q, where: .now(language), ephemeral: ephemeral)
        if code >= 500 { throw ToolFault("The search does not answer now (\(code)). Try again later.") }
        if !refused(code, html) { return WebFound(hits: results(html)) }
        rest.refused()
        let wiki: [WebHit]
        do { wiki = try await wikipedia(q, language: wikiLanguage(language), ephemeral: ephemeral) } catch {
            try Task.checkCancellation()
            throw SearchRefused()
        }
        rest.sure()
        guard !wiki.isEmpty else { throw SearchRefused() }
        return WebFound(hits: wiki, wikipedia: true)
    }

    /// One DuckDuckGo HTML search, asked as Caboose. A refusal is the status code the caller reads with `refused`.
    @concurrent static func duckPage(_ q: String, where w: SearchWhere, ephemeral: Bool = false) async throws -> (code: Int, html: String) {
        let (data, resp) = try await fetch(duckRequest(q, where: w, ephemeral: ephemeral))
        return (resp.statusCode, String(decoding: data, as: UTF8.self))
    }

    /// The region of `w` in DuckDuckGo's own spelling; none when it has no such region.
    static func duckRequest(_ q: String, where w: SearchWhere, ephemeral: Bool = false) -> URLRequest {
        var r = URLRequest(url: URL(string: "https://html.duckduckgo.com/html/")!)
        r.httpMethod = "POST"
        r.setValue(appAgent, forHTTPHeaderField: "User-Agent")
        r.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        if ephemeral { EphemeralHeaders.apply(to: &r) }
        let kl = SearchParams.duck(w)
        r.httpBody = Data(("q=\(escape(q))" + (kl.isEmpty ? "" : "&kl=\(kl)")).utf8)
        return r
    }

    /// The code of the person's language: the setting, else the iPhone's first language, else English.
    static func wikiLanguage(_ setting: String, phone: String? = Locale.current.language.languageCode?.identifier) -> String {
        let own = setting.trimmingCharacters(in: .whitespaces)
        let tag = own.isEmpty ? phone ?? "" : Locale(identifier: own).language.languageCode?.identifier ?? own
        let bare = tag.lowercased().split(whereSeparator: { $0 == "-" || $0 == "_" }).first.map(String.init) ?? ""
        return bare.isEmpty ? "en" : bare
    }

    /// A check for people comes as 202, or as a page with its own script. It is left alone.
    static func refused(_ code: Int, _ html: String) -> Bool { code == 202 || (300..<500).contains(code) || html.contains("anomaly-modal") }

    static func results(_ html: String) -> [WebHit] {
        let links = matches(#"class="result__a"[^>]*href="([^"]+)"[^>]*>(.*?)</a>"#, html)
        let snippets = matches(#"class="result__snippet"[^>]*>(.*?)</a>"#, html)
        return links.enumerated().map { i, m in
            var u = m[1].replacingOccurrences(of: "&amp;", with: "&")
            if let at = u.range(of: "uddg=") { u = u[at.upperBound...].prefix { $0 != "&" }.removingPercentEncoding ?? u }
            if u.hasPrefix("//") { u = "https:" + u }
            return WebHit(title: plain(m[2]), url: u, snippet: i < snippets.count ? plain(snippets[i][1]) : "")
        }.filter { !PageKinds.isAd($0.url) }.prefix(6).map(\.self)
    }

    static func wikipedia(_ q: String, language: String, ephemeral: Bool = false) async throws -> [WebHit] {
        var r = URLRequest(url: URL(string: "https://\(language).wikipedia.org/w/api.php?action=query&list=search&format=json&formatversion=2&srlimit=6&srsearch=\(escape(String(q.prefix(300))))")!)
        // The address rules of Wikipedia ask an app to name itself.
        r.setValue(appAgent, forHTTPHeaderField: "User-Agent")
        if ephemeral { EphemeralHeaders.apply(to: &r) }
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
    /// One picture of the main part, in page order. `alt` is the image's alt text, `caption` its figure caption.
    struct Picture: Equatable, Sendable {
        let address: String, alt: String, caption: String, figure: Bool
        var words: String { (caption.isEmpty ? alt : caption).trimmingCharacters(in: .whitespacesAndNewlines) }
    }
    /// `cut` is set when the page went on after what was read.
    /// `why` says why a page drawn by its scripts gave no words, for a debug build.
    struct Page: Equatable, Sendable { var url: String, title = "", text: String, links: [Link] = [], cut = false, why = "", pictures: [Picture] = [], readBy = "", signIn = false, form = false, via: [String] = []
        /// The check of the decision model did not take `text` for the main part of the page.
        var doubt = false
        /// The words outside `text`, and what of them says how to reach the people of the page.
        var beside = "", contact = ""
        /// The page says of itself that it is not free, so that `text` may be only its start.
        var paid = false
        /// With the contact lines in the text, for a reader that looks for facts.
        func facts() -> Page { var p = self; p.text = Web.withContact(text, contact); return p }
    }

    /// `raw` as an address with its beginning, which people and models leave out: `library.example/hours` is on https. An IP address or a name of
    /// the home network needs its `http://`, since https is mostly wrong there. What is no address stays as it is.
    static func whole(_ raw: String) -> String {
        let t = raw.trimmingCharacters(in: .whitespacesAndNewlines), full = "https://\(t)"
        return Addresses.isShort(t) && PageReading.isPublic(full) ? full : t
    }

    /// Takes any http or https address, also one in the home network: the phone is the user's own. `WebPages` is the tool around it. A page
    /// without a word in its markup is opened by `DrawnPage`.
    @concurrent static func page(_ address: String, ephemeral: Bool = false) async throws -> Page {
        guard let url = URL(string: whole(address)), ["http", "https"].contains(url.scheme?.lowercased()), url.host != nil else {
            throw ToolFault("Only web addresses can be opened.")
        }
        var r = URLRequest(url: url)
        r.setValue(agent, forHTTPHeaderField: "User-Agent")
        r.setValue("text/html,text/plain;q=0.9,*/*;q=0.5", forHTTPHeaderField: "Accept")
        if ephemeral { EphemeralHeaders.apply(to: &r) }
        let redirects = RedirectLog()
        redirects.add(url.absoluteString)
        let (data, resp) = try await fetch(r, delegate: redirects)
        guard (200..<300).contains(resp.statusCode) else { throw PageAnswered(status: resp.statusCode, page: nil) }
        let type = resp.mimeType?.lowercased() ?? "text/plain"
        guard type.hasPrefix("text/") || type.contains("html") || type.contains("json") || type.contains("xml") else { throw ToolFault("That address holds no text to read (\(type)).") }
        let latin = resp.textEncodingName?.lowercased().hasPrefix("iso-8859") == true, read = data.prefix(most)
        let raw = latin ? String(data: read, encoding: .isoLatin1) ?? "" : String(decoding: read, as: UTF8.self)
        let at = resp.url?.absoluteString ?? address, cut = data.count > most
        var seen = redirects.all
        for u in [at, url.absoluteString] where !u.isEmpty && !seen.contains(u) { seen.append(u) }
        func tagged(_ p: Page) -> Page {
            var q = p
            for u in seen + [p.url] where !u.isEmpty && !q.via.contains(u) { q.via.append(u) }
            return q
        }
        guard type.contains("html") else { return tagged(Page(url: at, text: raw.trimmingCharacters(in: .whitespacesAndNewlines), cut: cut)) }
        let page = await Web.read(html: raw, at: resp.url ?? url, cut: cut)
        guard !Web.hasWords(page.text), !cut else { return tagged(page) }
        let drawn = try await DrawnPage.shared.read(resp.url ?? url, most: most)
        return tagged(drawn.page ?? Page(url: page.url, title: page.title, text: page.text, links: page.links, cut: page.cut, why: drawn.why, signIn: page.signIn, form: page.form))
    }
    /// `facts`: the page is read for its hours or prices, so its article alone is not enough.
    @concurrent static func read(html: String, at: URL, cut: Bool, facts: Bool = false) async -> Page {
        let t = text(html: html, at: at, facts: facts)
        return Page(url: at.absoluteString, title: t.title, text: t.text, links: t.links, cut: cut, pictures: t.pictures, signIn: hasSignIn(html, t.text), form: hasForm(html), beside: t.beside, contact: t.contact, paid: isPaid(html))
    }
    /// What publishers write into a page behind a paywall, for search engines.
    private static let notFree = Pattern(#"(?i)"isAccessibleForFree"\s*:\s*"?false"#)
    nonisolated static func isPaid(_ html: String) -> Bool { notFree.matches(html) }

    private static let passwordField = Pattern(#"(?i)<input\b[^>]*\btype\s*=\s*["']?password\b"#)
    private static let formField = Pattern(#"(?i)<(?:form|input)\b"#)
    /// A page that wants a password and has little else is for the browser, where the person signs in.
    nonisolated static func hasSignIn(_ html: String, _ text: String) -> Bool {
        text.count < 1_500 && passwordField.matches(html)
    }
    nonisolated static func hasForm(_ html: String) -> Bool { formField.matches(html) }

    /// Letters or digits outside markdown picture lines, so a page with only unlabelled pictures still counts as no words.
    nonisolated static func hasWords(_ text: String) -> Bool {
        text.components(separatedBy: "\n").contains { line in
            line.range(of: #"^\s*!\[[^\]]*\]\([^\s)]+\)\s*$"#, options: .regularExpression) == nil && line.contains { $0.isLetter || $0.isNumber }
        }
    }

    /// The whole page.
    static func render(_ p: Page) -> String { ((p.title.isEmpty ? "" : "Title: \(p.title)\n") + "URL: \(p.url)\n\n" + p.text + links(p)).trimmingCharacters(in: .whitespacesAndNewlines) }
    static func links(_ p: Page) -> String { p.links.isEmpty ? "" : "\n\nLinks:" + p.links.map { "\n- \($0.label): \($0.url)" }.joined() }

    /// The markup of a long article is many times its text. What comes after this is not read.
    static let most = 3_000_000
    /// The redirect chain followed during one page request.
    nonisolated final class RedirectLog: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
        private let lock = NSLock()
        private var urls: [String] = []
        func add(_ u: String) { lock.withLock { if !u.isEmpty && !urls.contains(u) { urls.append(u) } } }
        var all: [String] { lock.withLock { urls } }
        func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
            if let u = request.url?.absoluteString { add(u) }
            completionHandler(request)
        }
    }

    /// Why no answer came from a site that is there, for the person. Nil when the site was not reached at all.
    static func late(_ e: Error) -> String? {
        switch (e as? URLError)?.code {
        case .timedOut: "The site did not answer in time."
        case .secureConnectionFailed, .serverCertificateUntrusted, .serverCertificateHasBadDate, .serverCertificateHasUnknownRoot, .serverCertificateNotYetValid, .appTransportSecurityRequiresSecureConnection: "The site has no safe connection."
        default: nil
        }
    }
    private static func fetch(_ r: URLRequest, delegate: (any URLSessionTaskDelegate)? = nil) async throws -> (Data, HTTPURLResponse) {
        let data: Data, resp: URLResponse
        do { (data, resp) = if let delegate { try await session.data(for: r, delegate: delegate) } else { try await session.data(for: r, hops: SameHost.loose) } } catch {
            try Task.checkCancellation()
            throw ToolFault(late(error) ?? "The site could not be reached.")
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

    private struct HTag { let name: String; let attrs: [String: String]; let selfClose: Bool; let end: Int }
    private static let voidTags: Set<String> = ["area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr"]
    /// Their content is no markup: only their own end tag ends them.
    private static let rawTags: Set<String> = ["script", "style", "noscript", "template", "iframe"]
    private static let dropTags: Set<String> = rawTags.union(["head", "svg", "canvas", "object", "embed", "button"])
    /// What a person fills in. Of a page none of it is an article, and `MainPart` learns where the fields are.
    private static let fieldTags: Set<String> = ["select", "textarea", "datalist"]
    private static let inputTypes: Set<String> = ["", "text", "email", "password", "tel", "url"]
    private static let personalTypes: Set<String> = ["email", "password", "tel"]
    private static let headTags: Set<String> = ["title", "meta", "link", "base", "style", "script", "noscript", "template"]
    private static let keepTags: Set<String> = ["body", "h1", "h2", "h3", "h4", "h5", "h6", "p", "div", "section", "article", "main", "ul", "ol", "li", "table", "tr", "td", "th",
        "blockquote", "pre", "code", "figure", "figcaption", "dl", "dt", "dd", "details", "summary", "br", "hr", "a", "nav", "header", "footer", "aside", "form"]
    /// Elements that a browser never puts inside a drawing: one that begins there ends the drawing.
    private static let notDrawn: Set<String> = keepTags.subtracting(["a"]).union(["span", "img", "b", "i", "em", "strong", "small"])
    /// Elements that end where the next of their kind begins, with those that hold them.
    private static let ends: [String: Set<String>] = ["li": ["ul", "ol"], "tr": ["table"], "td": ["tr", "table"], "th": ["tr", "table"], "dt": ["dl"], "dd": ["dl"]]
    private static let afterP: Set<String> = keepTags.subtracting(["a", "code", "br", "body", "li", "td", "th", "tr", "dt", "dd", "figcaption", "summary"])
    private static let cells: Set<String> = ["td", "th"], terms: Set<String> = ["dt", "dd"]
    /// Whether the start of `next` ends an open `name` whose end tag was left out.
    private static func endsBefore(_ name: String, _ next: String, _ inside: [String: Int]) -> Bool {
        if name == "p" { return afterP.contains(next) }
        guard let holders = ends[name] else { return false }
        return (next == name || cells.contains(name) && cells.contains(next) || terms.contains(name) && terms.contains(next)) && !holders.contains { (inside[$0] ?? 0) > 0 }
    }
    /// An end tag of these does not end a block that stands inside them.
    private static let inlineTags: Set<String> = ["a", "span", "b", "i", "em", "strong", "small", "code", "label", "p"]
    private static let dropRoles: Set<String> = ["navigation", "banner", "contentinfo", "complementary", "menu", "menubar", "tooltip", "dialog", "alertdialog", "button"]
    /// A dialog that asks something is no part of the article. Only `<dialog>`, the dialog roles and `aria-modal` mark it:
    /// class and id names are left to the decision model, and own files keep all of it.
    private static let dialogRoles: Set<String> = ["dialog", "alertdialog"]
    private static func overlay(_ name: String, _ attrs: [String: String]) -> Bool {
        if name == "dialog" { return true }
        if let role = attrs["role"]?.trimmingCharacters(in: .whitespaces).lowercased(), dialogRoles.contains(role) { return true }
        if attrs["aria-modal"]?.trimmingCharacters(in: .whitespaces).lowercased() == "true" { return true }
        return false
    }
    private static let styleHidden = Pattern(#"(?:display\s*:\s*none|visibility\s*:\s*hidden)"#, .caseInsensitive)
    private static let words = Pattern(#"\s+"#)

    private static func utf16(_ s: String) -> [UInt16] { Array(s.utf16) }
    private static func text(_ u: [UInt16], _ a: Int, _ b: Int) -> String { String(decoding: u[a..<b], as: UTF16.self) }
    private static func asciiLetter(_ c: UInt16) -> Bool { (c >= 65 && c <= 90) || (c >= 97 && c <= 122) }
    private static func nameChar(_ c: UInt16) -> Bool { asciiLetter(c) || (c >= 48 && c <= 57) || c == 58 || c == 45 }
    private static func space(_ c: UInt16) -> Bool { c == 32 || c == 9 || c == 10 || c == 13 || c == 12 || c == 11 }

    private static func starts(_ s: [UInt16], _ at: Int, _ token: String) -> Bool {
        let t = utf16(token)
        guard at >= 0, at + t.count <= s.count else { return false }
        for k in 0..<t.count where s[at + k] != t[k] { return false }
        return true
    }
    private static func find(_ s: [UInt16], _ from: Int, _ token: String) -> Int? {
        let t = utf16(token), n = s.count
        if t.isEmpty || from < 0 || from + t.count > n { return nil }
        var i = from
        while i <= n - t.count { if s[i] == t[0], starts(s, i, token) { return i }; i += 1 }
        return nil
    }
    private static func append(_ out: inout [UInt16], _ s: String) { out.append(contentsOf: s.utf16) }

    private static func closeTag(_ s: [UInt16], _ at: Int) -> (name: String, end: Int)? {
        var i = at + 2, n = s.count
        while i < n && space(s[i]) { i += 1 }
        let from = i
        while i < n && nameChar(s[i]) { i += 1 }
        if i == from { return nil }
        let name = text(s, from, i).lowercased()
        while i < n && s[i] != 62 { i += 1 }
        return (name, i < n ? i + 1 : n)
    }

    private static func startTag(_ s: [UInt16], _ at: Int) -> HTag? {
        var i = at + 1, n = s.count
        let from = i
        while i < n && nameChar(s[i]) { i += 1 }
        if i == from { return nil }
        let name = text(s, from, i).lowercased()
        var attrs: [String: String] = [:], selfClose = false
        while i < n {
            while i < n && space(s[i]) { i += 1 }
            if i >= n { break }
            if s[i] == 62 { return HTag(name: name, attrs: attrs, selfClose: selfClose, end: i + 1) }
            if s[i] == 47 && i + 1 < n && s[i + 1] == 62 { return HTag(name: name, attrs: attrs, selfClose: true, end: i + 2) }
            if s[i] == 47 { i += 1; continue }
            let an = i
            while i < n && !space(s[i]) && s[i] != 61 && s[i] != 62 && s[i] != 47 { i += 1 }
            if i == an { i += 1; continue }
            let attr = text(s, an, i).lowercased()
            while i < n && space(s[i]) { i += 1 }
            var value = ""
            if i < n && s[i] == 61 {
                i += 1
                while i < n && space(s[i]) { i += 1 }
                if i < n && (s[i] == 34 || s[i] == 39) {
                    let q = s[i]; i += 1; let vs = i
                    while i < n && s[i] != q { i += 1 }
                    value = text(s, vs, i)
                    if i < n { i += 1 }
                } else {
                    let vs = i
                    while i < n && !space(s[i]) && s[i] != 62 { i += 1 }
                    value = text(s, vs, i)
                }
            }
            attrs[attr] = value
        }
        return HTag(name: name, attrs: attrs, selfClose: selfClose, end: n)
    }

    private static func isVoid(_ t: HTag) -> Bool { t.selfClose || voidTags.contains(t.name) }

    /// Where an element that is left out ends. One that is never closed ends with the element around it, as in a browser: `open` counts what
    /// is open there. A single icon without its end tag would otherwise take the rest of the page with it.
    private static func skipElement(_ s: [UInt16], _ afterStart: Int, _ name: String, _ closed: Bool, _ open: [String: Int]) -> Int {
        if closed { return afterStart }
        let n = s.count
        if rawTags.contains(name) {
            let length = name.utf16.count
            var i = afterStart
            while let j = find(s, i, "</") {
                i = j + 2
                guard i + length <= n, text(s, i, i + length).lowercased() == name else { continue }
                i += length
                if i >= n || space(s[i]) || s[i] == 62 || s[i] == 47 { return closeTag(s, j)?.end ?? n }
            }
            return n
        }
        var inside = [name: 1], i = afterStart
        while i < n {
            var j = i
            while j < n && s[j] != 60 { j += 1 }
            if j >= n { return n }
            if starts(s, j, "<!--") {
                let e = find(s, j + 2, "-->")
                i = e.map { $0 + 3 } ?? n
                continue
            }
            if starts(s, j, "</") {
                guard let c = closeTag(s, j) else { i = j + 1; continue }
                let had = inside[c.name] ?? 0
                if had > 0 {
                    inside[c.name] = had - 1
                    if had == 1 && c.name == name { return c.end }
                } else if (open[c.name] ?? 0) > 0 && (!inlineTags.contains(c.name) || inlineTags.contains(name) || name == "svg") { return j }
                i = c.end
            } else {
                guard let t = startTag(s, j) else { i = j + 1; continue }
                if name == "head" && !headTags.contains(t.name) || endsBefore(name, t.name, inside) { return j }
                if name == "svg" && notDrawn.contains(t.name) && (inside["foreignobject"] ?? 0) == 0 { return j }
                if rawTags.contains(t.name) { i = skipElement(s, t.end, t.name, t.selfClose && name == "svg", open); continue }
                if !isVoid(t) { inside[t.name, default: 0] += 1 }
                i = t.end
            }
        }
        return n
    }

    private static func drop(_ name: String, _ attrs: [String: String], dialogs: Bool = true) -> Bool {
        // Many sites hide the whole page until their scripts have run.
        if name == "body" || name == "html" { return false }
        if dialogs && fieldTags.contains(name) { return true }
        if dropTags.contains(name) || (dialogs && overlay(name, attrs)) { return true }
        if hidden(attrs) { return true }
        if let role = attrs["role"]?.trimmingCharacters(in: .whitespaces).lowercased(), dropRoles.contains(role), dialogs || !dialogRoles.contains(role) { return true }
        return false
    }

    private static func hidden(_ attrs: [String: String]) -> Bool {
        if attrs["hidden"] != nil || attrs["inert"] != nil { return true }
        if attrs["aria-hidden"]?.trimmingCharacters(in: .whitespaces).lowercased() == "true" { return true }
        if styleHidden.matches(attrs["style"] ?? "") { return true }
        if let classes = attrs["class"] {
            let tokens = classes.lowercased().split(whereSeparator: \.isWhitespace).map(String.init)
            if tokens.contains("hidden") || tokens.contains("sr-only") || tokens.contains("invisible") { return true }
        }
        return false
    }

    /// More choices than this are a list of countries or years, not the sizes of a shoe.
    private static let mostChoices = 20
    private static func choices(_ s: [UInt16], _ from: Int, _ to: Int) -> String {
        guard from < to else { return "" }
        let all = matches(#"<option\b[^>]*>([^<]*)"#, text(s, from, to)).map { $0[1].trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
        return all.isEmpty || all.count > mostChoices ? "" : "<ul>" + all.map { "<li>" + $0.replacingOccurrences(of: ">", with: "&gt;") + "</li>" }.joined() + "</ul>"
    }

    private static func encodeAttr(_ s: String) -> String {
        s.replacingOccurrences(of: "\"", with: "&quot;").replacingOccurrences(of: "<", with: "&lt;").replacingOccurrences(of: ">", with: "&gt;")
    }

    private static func imgMarkup(_ attrs: [String: String]) -> String {
        "<img src=\"\(encodeAttr(attrs["src"] ?? ""))\" alt=\"\(encodeAttr(attrs["alt"] ?? ""))\">"
    }

    private static func imageSrc(_ attrs: [String: String]) -> String {
        let set = attrs["srcset"] ?? ""
        if !set.trimmingCharacters(in: .whitespaces).isEmpty {
            var best: String? = nil, bestGap = Int.max
            for part in set.split(separator: ",") {
                let bits = part.trimmingCharacters(in: .whitespaces).split(whereSeparator: \.isWhitespace).map(String.init)
                guard let url = bits.first, !url.isEmpty else { continue }
                if let w = bits.dropFirst().first(where: { $0.lowercased().hasSuffix("w") }).flatMap({ Int($0.dropLast()) }) {
                    let gap = abs(w - 1024)
                    if gap < bestGap { bestGap = gap; best = url }
                } else if best == nil { best = url }
            }
            if let best { return best }
        }
        if let lazy = attrs["data-src"], !lazy.trimmingCharacters(in: .whitespaces).isEmpty { return lazy }
        return attrs["src"] ?? ""
    }

    private static func sizePx(_ v: String?) -> Int? {
        guard let v else { return nil }
        let t = v.trimmingCharacters(in: .whitespaces).lowercased().replacingOccurrences(of: "px", with: "").trimmingCharacters(in: .whitespaces)
        return Int(t)
    }

    private static func imageTag(_ attrs: [String: String]) -> String? {
        let role = attrs["role"]?.trimmingCharacters(in: .whitespaces).lowercased()
        if role == "presentation" || role == "none" { return nil }
        let altPresent = attrs["alt"] != nil
        let alt = decode(attrs["alt"] ?? "").trimmingCharacters(in: .whitespaces)
        if altPresent && alt.isEmpty { return nil }
        if let w = sizePx(attrs["width"]), w < 120 { return nil }
        if let h = sizePx(attrs["height"]), h < 120 { return nil }
        let src = decode(imageSrc(attrs)).trimmingCharacters(in: .whitespaces)
        if src.isEmpty || src.lowercased().hasPrefix("data:") { return nil }
        let path = src.split(whereSeparator: { $0 == "?" || $0 == "#" }).first.map(String.init)?.lowercased() ?? ""
        if path.hasSuffix(".svg") || path.hasSuffix(".ico") { return nil }
        return imgMarkup(["src": src, "alt": alt])
    }

    private static func tinySvg(_ attrs: [String: String]) -> Bool {
        if let w = sizePx(attrs["width"]), w < 120 { return true }
        if let h = sizePx(attrs["height"]), h < 120 { return true }
        let vb = (attrs["viewbox"] ?? "").trimmingCharacters(in: .whitespaces).split(whereSeparator: { $0 == " " || $0 == "," || $0 == "\t" }).compactMap { Double($0) }
        return vb.count == 4 && (vb[2] < 120 || vb[3] < 120)
    }

    private static func svgCaption(_ inner: String, _ attrs: [String: String]) -> String? {
        let label = decode(attrs["aria-label"] ?? "").trimmingCharacters(in: .whitespaces)
        if !label.isEmpty { return label }
        if tinySvg(attrs) { return nil }
        guard let t = matches(#"(?is)<title\b[^>]*>(.*?)</title\s*>"#, inner).first.map({ $0[1] }) else { return nil }
        let cap = decode(replace(#"<[^<>]*>"#, "", t)).replacingOccurrences(of: #"\s+"#, with: " ", options: .regularExpression).trimmingCharacters(in: .whitespaces)
        return cap.isEmpty ? nil : cap
    }

    private static func clean(_ html: String, dialogs: Bool = true) -> String {
        let s = utf16(html), n = s.count
        var out: [UInt16] = []; out.reserveCapacity(n)
        var i = 0, pre = 0, open: [String: Int] = [:]
        while i < n {
            var lt = i
            while lt < n && s[lt] != 60 { lt += 1 }
            if lt >= n { out.append(contentsOf: s[i..<n]); break }
            if lt > i { out.append(contentsOf: s[i..<lt]) }
            if starts(s, lt, "<!--") {
                let e = find(s, lt + 2, "-->")
                i = e.map { $0 + 3 } ?? n
                continue
            }
            if starts(s, lt, "<!") || starts(s, lt, "<?") {
                let e = find(s, lt + 2, ">")
                i = e.map { $0 + 1 } ?? n
                continue
            }
            if starts(s, lt, "</") {
                guard let c = closeTag(s, lt) else { append(&out, "<"); i = lt + 1; continue }
                if let had = open[c.name], had > 0 { open[c.name] = had - 1 }
                if keepTags.contains(c.name) && !(c.name == "code" && pre > 0) {
                    if c.name == "pre" { pre = max(0, pre - 1) }
                    append(&out, "</\(c.name)>")
                }
                i = c.end
                continue
            }
            guard let t = startTag(s, lt) else { append(&out, "<"); i = lt + 1; continue }
            if t.name == "img" {
                if !drop(t.name, t.attrs, dialogs: dialogs), let tag = imageTag(t.attrs) { append(&out, tag) }
                i = t.end; continue
            }
            if t.name == "svg" {
                let end = isVoid(t) ? t.end : skipElement(s, t.end, t.name, false, open)
                let inner = text(s, t.end, min(end, n))
                if let cap = svgCaption(inner, t.attrs) { append(&out, "<figcaption>\(encodeAttr(cap))</figcaption>") }
                i = end; continue
            }
            if drop(t.name, t.attrs, dialogs: dialogs) {
                let end = skipElement(s, t.end, t.name, isVoid(t), open)
                if fieldTags.contains(t.name) { append(&out, "<input>") }
                if t.name == "select", !hidden(t.attrs) { append(&out, choices(s, t.end, end)) }
                i = end; continue
            }
            if dialogs && t.name == "input" {
                let type = (t.attrs["type"] ?? "").trimmingCharacters(in: .whitespaces).lowercased()
                if inputTypes.contains(type) { append(&out, personalTypes.contains(type) ? "<input type=\"\(type)\">" : "<input>") }
            }
            if !isVoid(t) { open[t.name, default: 0] += 1 }
            if keepTags.contains(t.name) {
                if t.name == "a" {
                    if let href = t.attrs["href"] { append(&out, "<a href=\"\(encodeAttr(href))\">") }
                } else if t.name == "br" || t.name == "hr" {
                    append(&out, "<\(t.name)>")
                } else if !(t.name == "code" && pre > 0) {
                    append(&out, "<\(t.name)>")
                    if t.name == "pre" { pre += 1 }
                    if t.selfClose && !voidTags.contains(t.name) { append(&out, "</\(t.name)>") }
                }
            }
            i = t.end
        }
        return String(decoding: out, as: UTF16.self)
    }

    /// What stands after `<body>`, also after an end tag that comes too early: a browser shows it too.
    private static func bodyOf(_ cleaned: String) -> String { cleaned.range(of: "<body>").map { String(cleaned[$0.upperBound...]) } ?? cleaned }

    private static func replacing(_ pattern: String, _ s: String, _ f: ([String]) -> String) -> String {
        let r = regex(pattern), ns = s as NSString
        let ms = r.matches(in: s, range: NSRange(location: 0, length: ns.length))
        if ms.isEmpty { return s }
        var out = "", at = 0
        for m in ms {
            out += ns.substring(with: NSRange(location: at, length: m.range.location - at))
            let g = (0..<m.numberOfRanges).map { Range(m.range(at: $0), in: s).map { String(s[$0]) } ?? "" }
            out += f(g); at = m.range.upperBound
        }
        return out + ns.substring(from: at)
    }

    private static func inlineText(_ html: String) -> String {
        decode(replace(#"<[^<>]*>"#, "", html)).replacingOccurrences(of: #"\s+"#, with: " ", options: .regularExpression).trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private static func markdownTable(_ inner: String) -> String {
        let rows: [[String]] = matches(#"<tr>(.*?)</tr\s*>"#, inner).compactMap { r in
            let cells = matches(#"<t[dh]>(.*?)</t[dh]\s*>"#, r[1]).map { c in
                inlineText(c[1]).replacingOccurrences(of: "|", with: "\\|")
            }
            return cells.isEmpty ? nil : cells
        }
        guard let first = rows.first, !first.isEmpty else { return "" }
        let cols = first.count
        let sep = Array(repeating: "---", count: cols)
        let all = [first, sep] + rows.dropFirst()
        return all.map { r in "| " + (0..<cols).map { $0 < r.count ? r[$0] : "" }.joined(separator: " | ") + " |" }.joined(separator: "\n")
    }

    private static func pageText(_ source: String) -> String { var pics: [Picture] = []; return pageText(source, base: nil, pics: &pics) }

    private static func pageText(_ source: String, base: URL?, pics: inout [Picture]) -> String {
        var blocks: [String] = []
        let imgRx = #"(?is)<img\s+src="([^"]*)"\s+alt="([^"]*)">"#
        func picture(_ src: String, _ alt: String, _ caption: String, _ figure: Bool) -> String {
            let abs = base.flatMap { URL(string: src, relativeTo: $0)?.absoluteURL.absoluteString } ?? src
            if pics.contains(where: { $0.address == abs }) { return " " }
            pics.append(Picture(address: abs, alt: alt, caption: caption, figure: figure))
            return "\n\n\u{E000}P\(pics.count - 1)\u{E001}\n\n"
        }
        var h = source
        if !pics.isEmpty || true {
            h = replacing(#"(?is)<figure\b[^>]*>(.*?)</figure\s*>"#, source) { m in
                let inner = m[1]
                let cap = matches(#"(?is)<figcaption[^>]*>(.*?)</figcaption\s*>"#, inner).first.map { decode(replace(#"<[^<>]*>"#, "", $0[1])).replacingOccurrences(of: #"\s+"#, with: " ", options: .regularExpression).trimmingCharacters(in: .whitespaces) } ?? ""
                guard let im = matches(imgRx, inner).first else { return "\n\n" + (cap.isEmpty ? inner : cap) + "\n\n" }
                let alt = decode(im[2]).trimmingCharacters(in: .whitespaces)
                let to = picture(decode(im[1]).trimmingCharacters(in: .whitespaces), alt, cap, true)
                if to == " " { return cap.isEmpty ? " " : "\n\n\(cap)\n\n" }
                return to
            }
            h = replacing(imgRx, h) { m in picture(decode(m[1]).trimmingCharacters(in: .whitespaces), decode(m[2]).trimmingCharacters(in: .whitespaces), "", false) }
        }
        h = replacing(#"<table>(.*?)</table\s*>"#, h) { m in
            let t = markdownTable(m[1])
            if t.isEmpty { return " " }
            blocks.append(t); return "\n\n\u{E000}T\(blocks.count - 1)\u{E001}\n\n"
        }
        h = replacing(#"<pre>(.*?)</pre\s*>"#, h) { m in
            let code = decode(replace(#"<[^<>]*>"#, "", m[1])).replacingOccurrences(of: "\r", with: "").trimmingCharacters(in: CharacterSet.newlines)
            blocks.append("```\n\(code)\n```"); return "\n\n\u{E000}T\(blocks.count - 1)\u{E001}\n\n"
        }
        h = replacing(#"<code>(.*?)</code\s*>"#, h) { m in
            let code = decode(replace(#"<[^<>]*>"#, "", m[1])).replacingOccurrences(of: #"\s+"#, with: " ", options: .regularExpression).trimmingCharacters(in: .whitespacesAndNewlines)
            blocks.append("`\(code)`"); return "\u{E000}I\(blocks.count - 1)\u{E001}"
        }
        h = replace(#"<h1\b[^>]*>"#, "\n\n# ", h)
        h = replace(#"<h2\b[^>]*>"#, "\n\n## ", h)
        h = replace(#"<h[3-6]\b[^>]*>"#, "\n\n### ", h)
        h = replace(#"<li\b[^>]*>"#, "\n- ", h)
        h = replace(#"</t[dh]\s*>"#, " | ", h)
        h = replace(#"</?(p|div|section|article|main|ul|ol|table|tr|blockquote|pre|figure|figcaption|h[1-6]|dl|dt|dd|details|summary)\b[^>]*>|<br\s*/?>|<hr\s*/?>"#, "\n", h)
        h = decode(replace(#"<[^<>]*>"#, "", h))
        var out = "", blank = false
        for l in h.split(separator: "\n", omittingEmptySubsequences: false) {
            let t = l.split { $0 == " " || $0 == "\t" || $0 == "\u{a0}" || $0 == "\r" }.joined(separator: " ")
            if t.isEmpty || t == "-" || t == "|" { blank = true; continue }
            if !out.isEmpty { out += blank ? "\n\n" : "\n" }
            out += t.hasSuffix("|") ? t.replacing(/[ |]+$/, with: "") : t; blank = false
        }
        out = replacing("\u{E000}([TIP])(\\d+)\u{E001}", out) { m in
            let n = Int(m[2]) ?? 0
            if m[1] == "P" {
                guard n < pics.count else { return "" }
                let p = pics[n]
                return "![" + p.words.replacingOccurrences(of: "]", with: ")") + "](" + p.address + ")"
            }
            return n < blocks.count ? blocks[n] : ""
        }
        return out.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private static func beside(_ body: String, _ text: String) -> String {
        let had = Set(text.components(separatedBy: "\n"))
        return pageText(body).components(separatedBy: "\n\n").map { $0.components(separatedBy: "\n").filter { !had.contains($0) }.joined(separator: "\n") }.filter { !$0.isEmpty }.joined(separator: "\n\n")
    }

    /// A mail address, a phone number, or hours like 9:00 - 17:00 and 9 am - 5 pm.
    private static let reach = Pattern(#"(?i)[\w.+-]+@[\w-]+(?:\.[\w-]+)+|(?<![\w.,-])(?:\+\d|\(?0\d)[\d ()/.-]{5,}\d|(?<![\w.,-])\(?\d{3}\)?[ .-]{1,2}\d{3}[ .-]\d{4}(?!\d)|(?<!\d)\d{1,2}(?:[:.]\d{2})?\s*(?:[ap]\.?m\.?)?\s*[-\u2013\u2014]\s*\d{1,2}(?:[:.]\d{2}(?!\d)|\s*[ap]\.?m)"#)
    private static let contactMost = 800
    /// The street stands above the phone number, and the days above the hours.
    private static let around = 2
    private static let shortLine = 160

    private static func contact(_ body: String, _ text: String, _ beside: String) -> String {
        let lines = beside.components(separatedBy: "\n").filter { !$0.isEmpty }
        var want = Set<Int>()
        for (i, l) in lines.enumerated() where l.utf16.count <= shortLine && reach.matches(l) {
            for k in max(0, i - around)...min(lines.count - 1, i + around) where lines[k].utf16.count <= shortLine { want.insert(k) }
        }
        var out: [String] = []
        for k in want.sorted() where !out.contains(lines[k]) { out.append(lines[k]) }
        // An address that only the link itself holds, under a word like "Call".
        for m in matches(#"<a href="(?:mailto|tel):([^"?]+)"#, body) {
            let a = decode(m[1]).replacingOccurrences(of: "%20", with: " ").trimmingCharacters(in: .whitespacesAndNewlines), number = digits(a)
            guard a.contains(where: { $0.isNumber || $0 == "@" }), !text.contains(a), !out.contains(where: { $0.contains(a) || number.count > 5 && digits($0).contains(number) }) else { continue }
            out.append(a)
        }
        var used = 0
        return out.prefix { used += $0.utf16.count + 1; return used <= contactMost }.joined(separator: "\n")
    }
    private static func digits(_ s: String) -> String { s.filter(\.isNumber) }
    static func withContact(_ text: String, _ contact: String) -> String {
        contact.isEmpty ? text : "\(text)\n\nAlso on this page:\n\(contact)".trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// A page read for its hours or prices: nothing but menus and forms is left out, and the contact lines are in its text.
    static func facts(html: String, at: URL?) -> (title: String, text: String, links: [Link]) {
        let t = text(html: html, at: at, facts: true)
        return (t.title, withContact(t.text, t.contact), t.links)
    }

    static func text(html: String, at: URL? = nil, page: Bool = true, facts: Bool = false) -> (title: String, text: String, links: [Link], pictures: [Picture], beside: String, contact: String) {
        let title = matches(#"<title\b[^>]*>(.*?)</title\s*>"#, html).first.map { inlineText($0[1]) } ?? ""
        let cleaned = clean(html, dialogs: page)
        let body = bodyOf(cleaned)
        // An own file is given whole: nothing in it is the decoration of a web page.
        let part = page ? MainPart.of(body, facts: facts) { pageText($0) } : MainPart.Part(region: body, text: body)
        var found: [Link] = []
        var seen = Set<String>()
        for html in [part.region, body] {
            for m in matches(#"<a\b[^>]*?\bhref\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))[^>]*>(.*?)</a\s*>"#, html) where found.count < 8 {
                let to = decode(m[1] + m[2] + m[3]).trimmingCharacters(in: .whitespacesAndNewlines), label = inlineText(m[4])
                guard !to.isEmpty, !to.hasPrefix("#"), label.count > 1, let u = URL(string: to, relativeTo: at)?.absoluteURL, ["http", "https"].contains(u.scheme?.lowercased()) else { continue }
                var clean = u
                if var parts = URLComponents(url: u, resolvingAgainstBaseURL: false), parts.path.isEmpty { parts.path = "/"; clean = parts.url ?? u }
                let link = Link(label: String(label.prefix(80)), url: String(clean.absoluteString.prefix { $0 != "#" }))
                if seen.insert(link.url).inserted { found.append(link) }
            }
        }
        var pics: [Picture] = []
        let bodyText = pageText(part.text, base: at, pics: &pics)
        let rest = page ? beside(body, bodyText) : ""
        return (title, bodyText, found, pics, rest, page ? contact(body, bodyText, rest) : "")
    }

    /// One line without tags.
    static func plain(_ html: String) -> String {
        decode(replace(#"<[^>]+>"#, "", html)).split(whereSeparator: \.isWhitespace).joined(separator: " ")
    }

    private static let named = ["amp": "&", "lt": "<", "gt": ">", "quot": "\"", "apos": "'", "nbsp": " ", "ndash": "-", "mdash": "-", "hellip": "...", "rsquo": "'", "lsquo": "'", "ldquo": "\"", "rdquo": "\"", "middot": "-", "bull": "-", "copy": "(c)"]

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
