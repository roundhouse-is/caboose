import Foundation

/// A picture the app already has. A page names it `picture:NAME`.
nonisolated struct PagePicture {
    var mime: String, bytes: Data
    /// As an address that holds the picture itself.
    var inside: String { "data:\(mime);base64,\(bytes.base64EncodedString())" }
}

/// HTML that a model wrote, as one file. The rules are those of the Android app, see docs/architecture/locked-page.md.
nonisolated struct PageSource {
    let html: String, title: String
    var pictures: [String: PagePicture] = [:]

    /// About 80 pages of text with its tags. Far more than a model writes in one answer, and it still opens at once.
    static let most = 500_000
    static let scheme = "caboose-page", origin = "caboose-page://page/"
    private static let place = "p/"

    /// Why it cannot be shown, in words for the model. Nil when it can.
    var refusal: String? {
        if html.utf16.count > Self.most { return "The page is too long: \(html.utf16.count) characters, at most \(Self.most)." }
        if !Self.shows.matches(html), Self.tag.replacing(Self.hidden.replacing(html, with: " "), with: " ").isBlank { return "The page shows nothing." }
        return Self.named.each(html).map { $0.groups[2] }.first { pictures[$0] == nil }.map { "There is no picture named \($0.prefix(40))." }
    }

    /// How many things the page wanted from the web. They stay out, so the model is told to put them into the file. Links do not count.
    var leftOut: Int { Self.wanted.each(Self.comment.replacing(html, with: "")).count }

    /// The picture behind an address inside the page.
    func picture(at address: String) -> PagePicture? {
        address.hasPrefix(Self.origin + Self.place) ? pictures[String(address.dropFirst((Self.origin + Self.place).count))] : nil
    }

    /// What the view gets. What comes first is a plain style for a page without one, so the page's own rules win. `zoom` is the size of the
    /// text in percent.
    func file(_ look: PageLook, zoom: Int = 100) -> String {
        let body = Self.named.replacing(html, with: "$1\(Self.origin)\(Self.place)$2")
        return Self.head + Self.style(ownColours ? .paper : look) + Self.held(zoom) + Self.ahead.replacing(Self.connects.replacing(body, with: ""), with: "<no-")
    }

    /// The page as a file of its own, for a browser that has none of the locks: without script and without anything that could load or move on
    /// by itself, with a rule that nothing is loaded, and its pictures inside as `picture` gives them.
    func alone(_ picture: (String) -> String? = { _ in nil }) -> String {
        var body = Self.loose.replacing(Self.single.replacing(Self.script.replacing(html, with: ""), with: ""), with: "<no-")
        while case let next = Self.handler.replacing(body, with: "$1"), next != body { body = next }
        for m in Self.named.each(body).reversed() { body = (body as NSString).replacingCharacters(in: m.range, with: m.groups[1] + (picture(m.groups[2]) ?? Self.nothing)) }
        let name = title.replacingOccurrences(of: "&", with: "&amp;").replacingOccurrences(of: "<", with: "&lt;")
        return Self.head + "<meta name=referrer content=no-referrer>"
            + "<meta http-equiv=Content-Security-Policy content=\"default-src 'none'; img-src data:; font-src data:; style-src 'unsafe-inline'; form-action 'none'; base-uri 'none'\">"
            + (Self.titled.matches(body) ? "" : "<title>\(name)</title>") + Self.style(.paper) + body
    }

    /// A page that sets one colour of its own was written for white paper, unless it says that it can do both. Those of the app are none of its own.
    private var ownColours: Bool { !html.contains("prefers-color-scheme") && Self.styled.each(html).contains { Self.colours.matches($0.groups[0]) } }

    // MARK: What is looked for

    private static let rest = #"(?:[^>"']++|"[^"]*+"|'[^']*+')*+>"#
    private static let across: NSRegularExpression.Options = [.dotMatchesLineSeparators, .caseInsensitive]
    /// A `link` can look up a name or connect before anything is loaded, which passes by every other lock, and a name can carry words out. An
    /// `iframe` can hold one, written as entities. A tag begins with exactly these letters or is another tag, so nothing is missed. They become
    /// tags that mean nothing.
    private static let ahead = Pattern("<(?=link|iframe)", .caseInsensitive)
    /// Taken out whole first: one that only has another name is never closed, and the rest of the page would lie in it. What this does not see,
    /// or puts together, is left to `ahead` and `loose`.
    private static let connects = Pattern(#"<link\b"# + rest, .caseInsensitive)
    private static let single = Pattern(#"<(?:link|meta|base|embed)\b"# + rest, .caseInsensitive)
    private static let script = Pattern(#"<script\b.*?(?:</script\s*>|\z)"#, across)
    private static let loose = Pattern(#"<(?=link|iframe|frame|script|object|embed|applet|base\b|meta|portal)"#, .caseInsensitive)
    /// The policy stops these too. Word and some mail apps do not know it.
    private static let handler = Pattern(#"(<[a-z][^>]*?)\son[a-z]+\s*=\s*(?:"[^"]*"|'[^']*'|[^\s>]+)"#, .caseInsensitive)
    private static let titled = Pattern(#"<title\b"#, .caseInsensitive)
    /// A picture that is gone leaves no broken frame. It is wide and flat, so that one as wide as the page is no large hole.
    static let nothing = "data:image/svg+xml;base64,PHN2ZyB4bWxucz0iaHR0cDovL3d3dy53My5vcmcvMjAwMC9zdmciIHdpZHRoPSI5MDAiIGhlaWdodD0iMSIvPg=="
    private static let comment = Pattern("<!--.*?-->", .dotMatchesLineSeparators)
    private static let hidden = Pattern(#"<!--.*?-->|<(style|script|title|template)\b.*?</\1\s*>"#, across)
    private static let tag = Pattern(#"<[^>]*>|&nbsp;|\s"#)
    private static let shows = Pattern(#"<(img|svg|hr|input|progress|meter)\b"#, .caseInsensitive)
    private static let named = Pattern(#"((?:src|href)\s*=\s*["']?|url\(\s*["']?)picture:([\w.-]+)"#, .caseInsensitive)
    private static let wanted = Pattern(#"(?:\b(?:src|srcset|poster|data|background)\s*=\s*["']?|url\(\s*["']?|@import\s+["']|<link\b[^>]*?\bhref\s*=\s*["']?)\s*(?:https?:)?//"#, .caseInsensitive)
    private static let styled = Pattern(#"<style\b.*?</style|<[a-z][^>]*>"#, across)
    private static let colours = Pattern(#"(?:^|[\s;{"'])(?:color|background(?:-color)?|bgcolor|fill|stroke|--[\w-]+)\s*[:=]\s*["']?(?!\s|["']|var\(|url\(|none|transparent|inherit|currentcolor|unset|initial)"#, .caseInsensitive)

    // MARK: How it looks

    private static let head = "<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>"

    /// The words follow the text size of the phone. Large text makes the headings of a page larger too, and a word that is wider than the page
    /// breaks without a hyphen. So on a narrow page a heading gets a share of the width in which a word of about ten letters fits. The zoom is
    /// taken off, as it is added again.
    private static func held(_ zoom: Int) -> String {
        func rule(_ tag: String, _ share: Double, _ rem: String) -> String { "\(tag){font-size:min(\(share * 100 / Double(zoom))vw,\(rem))!important;line-height:1.2!important}" }
        let size = zoom == 100 ? "" : "@media screen{html{-webkit-text-size-adjust:\(zoom)%}}"
        return size.isEmpty ? "" : "<style>\(size)\(zoom <= 130 ? "" : "@media screen and (max-width:600px){\(rule("h1", 12, "2rem"))\(rule("h2", 10, "1.5rem"))}")</style>\n"
    }

    private static func style(_ l: PageLook) -> String {
        func vars(_ p: PageLook) -> String { "--bg:\(p.ground);--surface:\(p.surface);--text:\(p.text);--text-2:\(p.soft);--line:\(p.line);--accent:\(p.accent)" }
        return "<style>:root{\(vars(l));color-scheme:\(l.dark ? "dark" : "light")}"
            + "html{-webkit-print-color-adjust:exact}body{margin:16px;background:var(--bg);color:var(--text);font:16px/1.5 sans-serif;overflow-wrap:break-word}"
            + "h1{font-size:26px;line-height:1.2}h2{font-size:20px}h3{font-size:17px}a{color:var(--accent)}"
            + "table{border-collapse:collapse;max-width:100%;margin:1em 0}th,td{padding:8px;border-bottom:1px solid var(--line);text-align:left;vertical-align:top}"
            + "svg:not([fill]){fill:currentColor}img,svg{max-width:100%}img{height:auto}pre{overflow-x:auto}blockquote{margin:1em 0;padding-left:12px;border-left:3px solid var(--line);color:var(--text-2)}"
            + "@page{margin:15mm}@media print{:root{\(vars(.paper));color-scheme:light}body{margin:0;font-size:11pt}h1,h2,h3{break-after:avoid}tr,img,svg{break-inside:avoid}}</style>\n"
    }
}

/// The colours of the app for a page that brings none.
nonisolated struct PageLook: Hashable {
    var ground: String, surface: String, text: String, soft: String, line: String, accent: String, dark: Bool
    static let paper = PageLook(ground: "#ffffff", surface: "#f6f3ea", text: "#141412", soft: "#55554c", line: "#d9d6c8", accent: "#c02a14", dark: false)
}
