import Foundation

/// What kind of page an address names, as far as the address tells it. Tested on both phones against `found-links.json` and `answer-links.json`.
nonisolated enum PageKinds {
    private static func parts(_ u: URLComponents) -> [String] { u.path.lowercased().split(separator: "/").map(String.init) }
    private static func stem(_ s: String) -> String { s.split(separator: ".", omittingEmptySubsequences: false).first.map(String.init) ?? s }
    static func host(_ u: URLComponents) -> String { let h = (u.host ?? "").lowercased(); return h.hasPrefix("www.") ? String(h.dropFirst(4)) : h }
    private static let language = Pattern("^[a-z]{2}([-_][a-z]{2})?$"), first: Set<String> = ["index", "home", "default", "start", "startseite"]

    /// The first page of a site, also that of one language.
    static func isHome(_ u: URLComponents) -> Bool {
        let p = parts(u), l = p.drop { language.matches($0) }
        return (u.percentEncodedQuery ?? "").isEmpty && p.count <= 2 && (l.isEmpty || l.count == 1 && first.contains(stem(l.first!)))
    }

    private static let door: Set<String> = ["login", "log-in", "signin", "sign-in", "sign_in", "auth", "oauth", "oauth2", "sso", "anmelden", "anmeldung", "einloggen", "connexion", "accedi"]
    /// A page that asks who is there.
    static func isSignIn(_ u: URLComponents) -> Bool {
        let h = stem((u.host ?? "").lowercased())
        return door.contains(h) || h == "accounts" || parts(u).contains { door.contains(stem($0)) }
    }

    /// Both belong to one site: the same host, or one is a part of the other.
    static func sameSite(_ a: URLComponents, _ b: URLComponents) -> Bool { let x = host(a), y = host(b); return x == y || x.hasSuffix("." + y) || y.hasSuffix("." + x) }

    private static let engine = Pattern(#"^(?:(www\.)?(google|yandex)\.[a-z.]+|(www\.|html\.|lite\.)?duckduckgo\.com|(www\.|cn\.)?bing\.com|([a-z]+\.)?search\.yahoo\.com|(www\.)?(ecosia\.org|startpage\.com|qwant\.com|kagi\.com|baidu\.com)|search\.brave\.com)$"#)
    private static let asks: Set<String> = ["q", "p", "query", "text", "wd"], lists: Set<String> = ["search", "html", "lite", "s", "sp", "do", "web", "images", "news", "videos"]
    /// What a search site lists for some words. It is the answer to a question and no page of its own.
    static func isResults(_ url: String) -> Bool {
        guard let u = URLComponents(string: url), engine.matches((u.host ?? "").lowercased()), (u.queryItems ?? []).contains(where: { asks.contains($0.name) && !($0.value ?? "").isEmpty }) else { return false }
        return parts(u).first.map(lists.contains) ?? true
    }

    private static let ads = Pattern(#"^(?:(www\.)?(googleadservices\.com|doubleclick\.net)|.+\.(googleadservices\.com|doubleclick\.net|googlesyndication\.com))$"#)
    /// The way through an advertisement: it counts the tap and leads wherever somebody paid for.
    static func isAd(_ url: String) -> Bool {
        guard let u = URLComponents(string: url), let host = u.host?.lowercased() else { return false }
        return ads.matches(host) || engine.matches(host) && (["aclick", "aclk", "y.js", "cbclk", "pagead"].contains(parts(u).first ?? "") || (u.queryItems ?? []).contains { $0.name == "ad_domain" })
    }
}
