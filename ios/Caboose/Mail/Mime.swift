import Foundation

/// A message as it is read. `text` is the plain part, or what can be seen of the HTML part.
nonisolated struct Parsed: Sendable {
    struct Attachment: Equatable, Sendable {
        let name: String, size: Int
        /// What the mail says it is, its number among the parts and how it is packed. Known when the server listed the parts.
        var type = "", part = "", packed = ""
        /// It stands in the mail itself, with a Content-ID and not as an attachment, as a logo does.
        var inline = false
    }
    var headers: [String: String] = [:], text = "", links: [String] = [], attachments: [Attachment] = []
    /// Where the links of its HTML go, each with its words, payment codes written as a link too.
    var named: [Link] = []
    struct Link: Equatable, Sendable { let words: String, url: String }
    /// The reservations in its HTML, see `MailData`.
    var data = ""
    /// The shape of its HTML as JSON of `MailLook`. Empty for plain text mails.
    var look = ""
    /// Every Received and Authentication-Results header as it came, the newest first. See `Relay`.
    var trace: [Trace] = []
    struct Trace: Equatable, Sendable { let name: String; var value: String }
    /// The pictures inside the mail, the first `Mime.pictures` of them, whatever name or kind they have.
    var pictures: [Data] = []
    /// The pictures that its HTML only links to, with the words around them. None is loaded.
    var linked: [Picture] = []
    struct Picture: Equatable, Sendable { let url: String, near: String }
    func header(_ n: String) -> String { headers[n] ?? "" }
}

/// A small reader for mail: headers, parts, base64, quoted-printable and the usual charsets. It takes what it can of a message that is cut short or damaged.
nonisolated enum Mime {
    private struct Entity { var headers: [String: String] = [:], body = Data(), trace: [Parsed.Trace] = [] }

    /// Only these. A byte of a sign that is more than one byte long can look like another kind of blank.
    private static let blanks = CharacterSet(charactersIn: " \t\r\n")
    private static func split(_ raw: Data) -> Entity {
        let ends = [Data("\r\n\r\n".utf8), Data("\n\n".utf8)].compactMap { raw.range(of: $0) }.min { $0.lowerBound < $1.lowerBound }
        var e = Entity(body: ends.map { Data(raw[$0.upperBound...]) } ?? Data()), last: String?, tracing = false
        for l in raw[..<(ends?.lowerBound ?? raw.endIndex)].split(separator: 10, omittingEmptySubsequences: false).map({ String(latin: Data($0)) }) {
            let words = l.trimmingCharacters(in: blanks)
            if l.hasPrefix(" ") || l.hasPrefix("\t") {
                if let last { e.headers[last]? += " " + words }
                if tracing { e.trace[e.trace.count - 1].value += " " + words }
                continue
            }
            guard let c = words.firstIndex(of: ":"), c > words.startIndex else { continue }
            let name = words[..<c].trimmingCharacters(in: blanks).lowercased()
            tracing = name == "received" || name == "authentication-results"
            if tracing { e.trace.append(.init(name: name, value: words[words.index(after: c)...].trimmingCharacters(in: blanks))) }
            // The first of several is the one that counts. The lines that go on with another one are not its.
            last = e.headers[name] == nil ? name : nil
            if last != nil { e.headers[name] = words[words.index(after: c)...].trimmingCharacters(in: blanks) }
        }
        return e
    }

    private static func parameter(_ value: String, _ key: String) -> String {
        guard let m = Finder(#"(?i)(?:^|;)\s*\#(key)\*?\s*=\s*(?:"([^"]*)"|([^;\s]*))"#).groups(value).first else { return "" }
        return m[1] ?? m[2] ?? ""
    }

    private static let field = Finder(#";\s*([^\s=;"]+)\s*=\s*(?:"([^"]*)"|([^;\s]*))"#), piece = Finder(#"%([0-9a-fA-F]{2})"#)
    private static func fields(_ value: String) -> [(String, String)] { field.groups(value).map { (($0[1] ?? "").lowercased(), $0[2] ?? $0[3] ?? "") } }
    /// The name of a file among the parameters of a header, whole, with a charset of its own or in numbered pieces (RFC 2231). Nil without one.
    static func name(_ all: [(String, String)], _ key: String) -> String? {
        func value(_ k: String) -> String? { all.first { $0.0 == k }?.1 }
        var charset = ""
        func plain(_ v: String, first: Bool) -> Data {
            var v = v
            if first, case let bits = v.split(separator: "'", maxSplits: 2, omittingEmptySubsequences: false), bits.count == 3 { charset = String(bits[0]); v = String(bits[2]) }
            return quoted(Data(piece.replacing(v.replacing("=", with: "=3D")) { "=\($0[1])" }.utf8))
        }
        if let v = value("\(key)*") { let d = plain(v, first: true); return text(d, charset) }
        var pieces = Data(), n = 0
        while n < 100 {
            if let v = value("\(key)*\(n)*") { pieces += plain(v, first: n == 0) } else if let v = value("\(key)*\(n)") { pieces += Data(v.utf8) } else { break }
            n += 1
        }
        return n > 0 ? text(pieces, charset) : value(key).map(words)
    }
    /// Whether a part is a file beside the text. `place` is its disposition.
    static func attached(_ place: String, _ name: String, _ type: String) -> Bool { place.lowercased().hasPrefix("attachment") || !name.isBlank && !type.hasPrefix("text/") }

    static func text(_ d: Data, _ charset: String) -> String {
        let name = charset.isBlank ? "utf-8" : charset.trimmingCharacters(in: .whitespaces)
        let c = CFStringConvertIANACharSetNameToEncoding(name as CFString)
        if c != kCFStringEncodingInvalidId, c != CFStringBuiltInEncodings.UTF8.rawValue, c != CFStringBuiltInEncodings.ASCII.rawValue {
            // What was cut off in the middle of a sign is read without its last bytes.
            for cut in 0...3 { if let s = String(data: d.dropLast(cut), encoding: .init(rawValue: CFStringConvertEncodingToNSStringEncoding(c))) { return s } }
        }
        return String(decoding: d, as: UTF8.self)
    }

    private static func base64(_ d: Data) -> Data {
        var s = d.prefix { $0 != 61 }.filter { (48...57).contains($0) || (65...90).contains($0) || (97...122).contains($0) || $0 == 43 || $0 == 47 }
        if s.count % 4 == 1 { s.removeLast() }
        s.append(contentsOf: [UInt8](repeating: 61, count: (4 - s.count % 4) % 4))
        return Data(base64Encoded: s) ?? Data()
    }
    private static func quoted(_ d: Data) -> Data {
        let b = [UInt8](d)
        var out = Data(), i = 0
        func digit(_ i: Int) -> UInt8? { i < b.count ? Character(UnicodeScalar(b[i])).hexDigitValue.map(UInt8.init) : nil }
        while i < b.count {
            if b[i] == 61, i + 1 < b.count, b[i + 1] == 10 { i += 2 }
            else if b[i] == 61, i + 2 < b.count, b[i + 1] == 13 { i += b[i + 2] == 10 ? 3 : 2 }
            else if b[i] == 61, let high = digit(i + 1), let low = digit(i + 2) { out.append(high * 16 + low); i += 3 }
            else { out.append(b[i]); i += 1 }
        }
        return out
    }
    static func decoded(_ d: Data, _ encoding: String) -> Data {
        switch encoding.trimmingCharacters(in: .whitespaces).lowercased() { case "base64": base64(d); case "quoted-printable": quoted(d); default: d }
    }

    private static let word = Finder(#"=\?([^?]+)\?([bBqQ])\?([^?]*)\?="#), between = Finder(#"(=\?[^?]+\?[bBqQ]\?[^?]*\?=)\s+(?==\?[^?]+\?[bBqQ]\?[^?]*\?=)"#)
    /// The encoded words of a header. The blanks between two of them belong to the encoding.
    static func words(_ v: String) -> String {
        // A server may also send the bytes as they are.
        let raw = v.utf8.allSatisfy { $0 < 128 } ? v : v.data(using: .isoLatin1).flatMap { String(data: $0, encoding: .utf8) } ?? v
        return word.replacing(between.replacing(raw) { $0[1] }) { m in
            text(m[2].lowercased() == "b" ? base64(Data(m[3].utf8)) : quoted(Data(m[3].replacing("_", with: " ").utf8)), String(m[1].prefix { $0 != "*" }))
        }
    }

    private static let people: Set = ["from", "to", "cc", "bcc", "reply-to", "sender", "resent-from", "x-simplelogin-original-from", "x-anonaddy-original-from-header"]
    /// A header in words. One of addresses is split first: a name that was encoded can hold a comma, so it goes into quotes and stays one with its address.
    private static func words(_ name: String, _ v: String) -> String {
        guard people.contains(name), v.contains("=?") else { return words(v) }
        return list(v).map { one in
            guard one.contains("=?"), let at = one.lastIndex(of: "<") else { return words(one) }
            let who = words(one[..<at].trimmingCharacters(in: CharacterSet(charactersIn: " \""))), odd = who.unicodeScalars.contains { ",;<>\"".unicodeScalars.contains($0) }
            return (odd ? "\"\(String(String.UnicodeScalarView(who.unicodeScalars.filter { !"<>\"".unicodeScalars.contains($0) })))\"" : who) + " " + one[at...]
        }.joined(separator: ", ")
    }

    private static let anchor = Finder(#"(?is)<a\b[^>]*?href\s*=\s*["']([^"']+)["'][^>]*>(.*?)(?=</a\s*>|<a\b|$)"#), tags = Finder("<[^>]*>"), link = Finder(#"https?://[^\s<>"')\]]+"#)
    static let pictures = 10
    private static let pictureBytes = 1_000_000
    private static let image = Finder(#"(?is)<img\b[^>]*>"#), hidden = Finder(#"(?is)<(style|script)\b.*?</\1>"#), gaps = Finder(#"\s+"#)
    private static func attribute(_ tag: String, _ name: String) -> String {
        Finder(#"(?is)\s\#(name)\s*=\s*(?:"([^"]*)"|'([^']*)')"#).groups(tag).first.map { MailText.entities($0[1] ?? $0[2] ?? "").trimmingCharacters(in: .whitespacesAndNewlines) } ?? ""
    }
    /// The pictures of `html`: those written into it go to `inside`, and the others come back with the words around them.
    private static func linked(_ html: String, _ inside: inout [Data]) -> [Parsed.Picture] {
        let whole = html as NSString
        func words(_ s: String) -> String { gaps.replacing(MailText.entities(tags.replacing(hidden.replacing(s) { _ in " " }) { _ in " " })) { _ in " " }.trimmingCharacters(in: .whitespacesAndNewlines) }
        var out: [Parsed.Picture] = []
        for at in image.places(html) {
            let tag = whole.substring(with: at), src = attribute(tag, "src"), low = src.prefix(40).lowercased()
            if low.hasPrefix("data:image/") {
                if inside.count < pictures, low.contains(";base64,"), src.count < pictureBytes * 4 / 3, let c = src.firstIndex(of: ",") { let d = base64(Data(src[src.index(after: c)...].utf8)); if !d.isEmpty { inside.append(d) } }
            } else if low.hasPrefix("https://"), out.count < 40 {
                let from = max(0, at.location - 600), to = min(whole.length, NSMaxRange(at) + 600)
                var before = whole.substring(with: NSRange(location: from, length: at.location - from)), after = whole.substring(with: NSRange(location: NSMaxRange(at), length: to - NSMaxRange(at)))
                if let i = before.firstIndex(of: ">") { before = String(before[before.index(after: i)...]) }
                if let i = after.lastIndex(of: "<") { after = String(after[..<i]) }
                let alt = attribute(tag, "alt").prefix(80)
                out.append(.init(url: src, near: [String(words(before).suffix(80)), alt.isEmpty ? "" : "\"\(alt)\"", String(words(after).prefix(80))].filter { !$0.isEmpty }.joined(separator: " | ")))
            }
        }
        return out
    }

    static func parse(_ raw: Data) -> Parsed {
        let root = split(raw)
        var plain = "", html = "", fwd = "", fwdHtml = "", htmlish = "", ics = "", out = Parsed()
        func walk(_ e: Entity, _ depth: Int) {
            guard depth <= 8 else { return }
            let given = e.headers["content-type"] ?? "", kind = given.isBlank ? "text/plain" : given, type = kind.prefix { $0 != ";" }.trimmingCharacters(in: .whitespaces).lowercased()
            let place = e.headers["content-disposition"] ?? "", name = Self.name(fields(place), "filename") ?? Self.name(fields(kind), "name") ?? ""
            if type.hasPrefix("multipart/") {
                let mark = Data("--\(parameter(kind, "boundary"))".utf8)
                guard mark.count > 2, var at = e.body.range(of: mark) else { return }
                while true {
                    let rest = e.body[at.upperBound...]
                    if rest.starts(with: Data("--".utf8)) { return }
                    let next = rest.range(of: mark), part = rest[..<(next?.lowerBound ?? rest.endIndex)]
                    walk(split(Data(part.first == 13 ? part.dropFirst(2) : part.first == 10 ? part.dropFirst() : part)), depth + 1)
                    guard let next else { return }
                    at = next
                }
            }
            let body = decoded(e.body, e.headers["content-transfer-encoding"] ?? "")
            if type == "message/rfc822" {
                // A forwarded mail is read as the mail it was and put after the text, with its header lines as a forward block, see `Forwarded`.
                let inner = split(body), (p0, h0, x0) = (plain, html, htmlish)
                plain = ""; html = ""; htmlish = ""
                walk(inner, depth + 1)
                let (p, h) = (plain, html.isBlank ? htmlish : html)
                plain = p0; html = h0; htmlish = x0
                let head = [("from", "From"), ("date", "Date"), ("subject", "Subject"), ("to", "To")].compactMap { k, l in inner.headers[k].map { "\(l): \(words(k, $0))" } }
                fwd += "\n---------- Forwarded message ---------\n" + head.joined(separator: "\n") + "\n\n" + (p.isBlank ? MailText.seen(h) : p) + "\n"
                fwdHtml += h
                return
            }
            if ics.isEmpty, type == "text/calendar" || type == "application/ics" || name.lowercased().hasSuffix(".ics") { ics = text(body, parameter(kind, "charset")) }
            if type.hasPrefix("image/"), out.pictures.count < pictures, (1...pictureBytes).contains(body.count) { out.pictures.append(body) }
            if attached(place, name, type) { out.attachments.append(.init(name: name.isBlank ? "attachment" : name, size: body.count, inline: !place.lowercased().hasPrefix("attachment") && !(e.headers["content-id"] ?? "").isBlank)); return }
            if type == "text/plain" {
                let t = text(body, parameter(kind, "charset"))
                // Programs that make the text part from the HTML often leave its entities in, hundreds of them for the padding of the preview.
                // A text part that holds a page of HTML is read as HTML, and only when there is no other.
                if MailText.isHtml(t) { htmlish += t + "\n" }
                else { plain += MailText.entities(parameter(kind, "format").lowercased() == "flowed" ? MailBody.flowed(t, delSp: parameter(kind, "delsp").lowercased() == "yes") : t) + "\n" }
            } else if type == "text/html" { html += text(body, parameter(kind, "charset")) + "\n" }
        }
        walk(root, 0)
        if html.isBlank { html = htmlish }
        // What a relay wrapped around the mail is no part of it, and neither are the links in its banner.
        let own = Forwarded.unwrap(plain.isBlank ? MailText.seen(html) : String(plain.prefix(MailText.mostHtml))), banner = own.removed.joined(separator: "\n")
        let every = anchor.groups(html).compactMap { m -> (url: String, words: String)? in
            guard let u = m[1].map(MailText.entities), u.hasPrefix("http") || u.lowercased().hasPrefix("upi://") else { return nil }
            return (u, MailText.line(MailText.entities(tags.replacing(m[2] ?? "") { _ in "" })))
        }
        let anchors = every.filter { $0.url.hasPrefix("http") }
        // The site of the relay is where the links of its banner go. Its other links, as to its dashboard at the end, are its too.
        func host(_ u: String) -> String? { URLComponents(string: u)?.host?.lowercased() }
        let relay = Set(anchors.filter { $0.words.count >= 4 && banner.contains($0.words) }.compactMap { host($0.url) })
        let theirs = Set(anchors.filter { host($0.url).map(relay.contains) ?? false }.map(\.words).filter { !$0.isEmpty })
        var lines = own.text.split(separator: "\n", omittingEmptySubsequences: false).map(String.init)
        while let l = lines.last, l.isBlank || theirs.contains(l.trimmingCharacters(in: .whitespaces)) { lines.removeLast() }
        var seen = lines.joined(separator: "\n") + fwd
        if seen.count > MailText.most { seen = String(seen.prefix(MailText.most)); if let n = seen.lastIndex(of: "\n") { seen = String(seen[..<n]) }; seen += "\n" + MailText.cut }
        let all = anchors.map(\.url).filter { !(host($0).map(relay.contains) ?? false) } + link.groups(seen).compactMap { $0[0]?.trimmingCharacters(in: CharacterSet(charactersIn: ".,;")) }
        out.links = all.reduce(into: []) { if !$0.contains($1) { $0.append($1) } }
        out.named = every.filter { !(host($0.url).map(relay.contains) ?? false) }.map { .init(words: $0.words, url: $0.url) }
        out.headers = Dictionary(uniqueKeysWithValues: root.headers.map { ($0, words($0, $1)) }); out.trace = root.trace; out.text = MailText.clean(seen); out.data = MailData.with(MailData.of(String((html + fwdHtml).prefix(MailText.mostHtml))), ics)
        out.linked = linked(html + fwdHtml, &out.pictures)
        out.look = html.isBlank ? "" : MailLook.encode(MailLook.of(html, unsubscribe: root.headers["list-unsubscribe"] ?? ""))
        return out
    }

    /// The first address of a header that may list several, in lower case.
    static func sender(_ v: String) -> (name: String, address: String) {
        let first = list(v).first ?? ""
        guard let at = bracket(first), let end = first.unicodeScalars[at...].firstIndex(of: ">") else { return ("", first.lowercased()) }
        return (first[..<at].trimmingCharacters(in: CharacterSet(charactersIn: " \"")), first[first.unicodeScalars.index(after: at)..<end].trimmingCharacters(in: .whitespaces).lowercased())
    }
    /// Where the address of `v` begins. A name in quotes and a comment can hold an address too, and that one is not the sender's.
    /// A mark over a sign makes one Character with it, so the signs are taken one by one.
    private static func bracket(_ v: String) -> String.Index? {
        var quoted = false, depth = 0, escaped = false
        let signs = v.unicodeScalars
        for i in signs.indices {
            let c = signs[i]
            if escaped { escaped = false; continue }
            if c == "\\", quoted || depth > 0 { escaped = true }
            else if c == "\"", depth == 0 { quoted.toggle() }
            else if quoted { continue }
            else if c == "(" { depth += 1 }
            else if c == ")", depth > 0 { depth -= 1 }
            else if c == "<", depth == 0 { return i }
        }
        return quoted || depth > 0 ? signs.lastIndex(of: "<") : nil
    }
    static func list(_ v: String) -> [String] {
        var out = [""], quoted = false, inside = false, escaped = false
        for c in v.unicodeScalars {
            if escaped { escaped = false; out[out.count - 1].unicodeScalars.append(c); continue }
            if c == "\\", quoted { escaped = true } else if c == "\"" { quoted.toggle() } else if c == "<", !quoted { inside = true } else if c == ">", !quoted { inside = false }
            if c == ",", !quoted, !inside { out.append("") } else { out[out.count - 1].unicodeScalars.append(c) }
        }
        return out.map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
    }

    static func date(_ v: String) -> Date? {
        let t = Finder(#"\s*\([^)]*\)\s*$"#).replacing(v) { _ in "" }.trimmingCharacters(in: .whitespaces)
        return ["EEE, d MMM yyyy HH:mm:ss Z", "d MMM yyyy HH:mm:ss Z", "EEE, d MMM yyyy HH:mm Z"].lazy.compactMap { date(t, $0) }.first
    }
    static func date(_ v: String, _ format: String) -> Date? {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = format
        return f.date(from: v)
    }
}
