import Foundation

nonisolated struct WebHit: Equatable, Sendable { var title: String, url: String, snippet: String }

nonisolated struct ToolFault: LocalizedError { let errorDescription: String?; init(_ m: String) { errorDescription = m } }

/// Web search without an account, and reading of a page. Both go from the phone straight to the site and not through the server.
nonisolated enum Web {
    static let agent = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_7 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Mobile/15E148 Safari/604.1"
    static let refusedNote = "The search engine turned this phone away for now"
    /// For the model: without it, it sends the user to a site that it could have read itself.
    static let stillReads = "Pages can still be read. Do not answer yet and do not ask which site: call web_fetch now on a fitting site you know, such as the front page of a news site, then answer from it and say where it is from."

    private static let session: URLSession = {
        let c = URLSessionConfiguration.ephemeral
        c.timeoutIntervalForRequest = 20
        return URLSession(configuration: c)
    }()

    // MARK: Search

    @concurrent static func search(_ query: String) async throws -> String {
        let q = String(query.prefix(400))
        guard !q.isEmpty else { throw ToolFault("There was nothing to search for.") }
        var r = URLRequest(url: URL(string: "https://html.duckduckgo.com/html/")!)
        r.httpMethod = "POST"
        r.setValue(agent, forHTTPHeaderField: "User-Agent")
        r.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        r.httpBody = Data("q=\(escape(q))".utf8)
        let (data, resp) = try await fetch(r)
        let html = String(decoding: data, as: UTF8.self)
        if resp.statusCode >= 500 { throw ToolFault("Search is unavailable (\(resp.statusCode)).") }
        if !refused(resp.statusCode, html) { return list(results(html)) }
        guard let wiki = try? await wikipedia(q), !wiki.isEmpty else { return "\(refusedNote). Try again later. \(stillReads)" }
        return "\(refusedNote), so only Wikipedia was searched. If these results answer the question, answer from them. If not: \(stillReads)\n" + list(wiki)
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

    private static func wikipedia(_ q: String) async throws -> [WebHit] {
        var r = URLRequest(url: URL(string: "https://en.wikipedia.org/w/api.php?action=query&list=search&format=json&formatversion=2&srlimit=6&srsearch=\(escape(String(q.prefix(300))))")!)
        // The address rules of Wikipedia ask an app to name itself.
        r.setValue("Caboose (iPhone app)", forHTTPHeaderField: "User-Agent")
        return encyclopedia(try await fetch(r).0)
    }

    static func encyclopedia(_ body: Data) -> [WebHit] {
        let o = try? JSONSerialization.jsonObject(with: body) as? [String: Any]
        return ((o?["query"] as? [String: Any])?["search"] as? [[String: Any]] ?? []).compactMap { row in
            guard let title = row["title"] as? String else { return nil }
            let page = title.replacingOccurrences(of: " ", with: "_").addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? ""
            return WebHit(title: title, url: "https://en.wikipedia.org/wiki/\(page)", snippet: plain(row["snippet"] as? String ?? ""))
        }
    }

    static func list(_ hits: [WebHit]) -> String {
        hits.isEmpty ? "No results." : hits.enumerated().map { "\($0 + 1). \($1.title)\n   \($1.url)\n   \($1.snippet)" }.joined(separator: "\n")
    }

    // MARK: Pages

    /// Takes any http or https address, also one in the home network: the phone is the user's own.
    @concurrent static func read(_ address: String) async throws -> String {
        guard let url = URL(string: address), ["http", "https"].contains(url.scheme?.lowercased()), url.host != nil else {
            throw ToolFault("Only http and https web addresses can be fetched.")
        }
        var r = URLRequest(url: url)
        r.setValue(agent, forHTTPHeaderField: "User-Agent")
        r.setValue("text/html,text/plain;q=0.9,*/*;q=0.5", forHTTPHeaderField: "Accept")
        let (data, resp) = try await fetch(r)
        guard (200..<300).contains(resp.statusCode) else { throw ToolFault("The page answered \(resp.statusCode).") }
        let type = resp.mimeType?.lowercased() ?? "text/plain"
        guard type.hasPrefix("text/") || type.contains("html") || type.contains("json") || type.contains("xml") else { throw ToolFault("That is not a text page (\(type)).") }
        let latin = resp.textEncodingName?.lowercased().hasPrefix("iso-8859") == true
        let raw = latin ? String(data: data, encoding: .isoLatin1) ?? "" : String(decoding: data, as: UTF8.self)
        let at = resp.url?.absoluteString ?? address
        guard type.contains("html") else { return render(title: "", url: at, text: raw.trimmingCharacters(in: .whitespacesAndNewlines)) }
        let page = text(html: raw)
        return render(title: page.title, url: at, text: page.text)
    }

    private static func render(title: String, url: String, text: String) -> String {
        (title.isEmpty ? "" : "Title: \(title)\n") + "URL: \(url)\n\n" + text.prefix(12_000) + (text.count > 12_000 ? "\n[page cut short]" : "")
    }

    /// The first megabyte of an answer. The rest of a page that long is not read.
    private static func fetch(_ r: URLRequest) async throws -> (Data, HTTPURLResponse) {
        let data: Data, resp: URLResponse
        do { (data, resp) = try await session.data(for: r) } catch {
            try Task.checkCancellation()
            throw ToolFault("\(r.url?.host ?? "The site") could not be reached.")
        }
        guard let http = resp as? HTTPURLResponse else { throw ToolFault("The site gave no answer.") }
        return (data.prefix(1_000_000), http)
    }

    static func text(html: String) -> (title: String, text: String) {
        let title = matches(#"<title\b[^>]*>(.*?)</title\s*>"#, html).first.map { plain($0[1]) } ?? ""
        var h = html
        for p in [#"<(script|style|noscript|svg|template|iframe|canvas)\b[^>]*>.*?</\1\s*>"#, #"<!--.*?-->"#] { h = replace(p, " ", h) }
        let body = matches(#"<body\b[^>]*>(.*)</body\s*>"#, h).first?[1] ?? h
        // The page's own main part, else the body without its frame, unless that leaves almost nothing.
        let main = [#"<main\b[^>]*>(.*?)</main\s*>"#, #"<article\b[^>]*>(.*?)</article\s*>"#].lazy.compactMap { matches($0, body).first?[1] }.map(lines).first { $0.count >= 200 }
        if let main { return (title, main) }
        let bare = lines(replace(#"<(nav|header|footer|aside|form)\b[^>]*>.*?</\1\s*>"#, " ", body))
        return (title, bare.count >= 200 ? bare : lines(body))
    }

    private static func lines(_ html: String) -> String {
        var h = replace(#"<h([1-6])\b[^>]*>"#, "\n\n# ", html)
        h = replace(#"<li\b[^>]*>"#, "\n- ", h)
        h = replace(#"</t[dh]\s*>"#, " | ", h)
        h = replace(#"</?(p|div|section|article|main|ul|ol|table|tr|blockquote|pre|figure|figcaption|h[1-6]|dl|dt|dd|details|summary)\b[^>]*>|<br\s*/?>|<hr\s*/?>"#, "\n", h)
        h = decode(replace(#"<[^>]*>"#, "", h))
        var out = "", blank = false
        for l in h.split(separator: "\n", omittingEmptySubsequences: false) {
            let t = l.split { $0 == " " || $0 == "\t" || $0 == "\u{a0}" || $0 == "\r" }.joined(separator: " ")
            if t.isEmpty || t == "-" || t == "|" || t == "#" { blank = true; continue }
            if !out.isEmpty { out += blank ? "\n\n" : "\n" }
            out += t; blank = false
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
