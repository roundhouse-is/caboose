import Foundation

/// The reservations that a mail holds as data for programs, in the words of schema.org: as JSON-LD or as microdata. They are kept as they came.
/// What they mean is read in `Bookings`.
nonisolated enum MailData {
    private static let most = 40, max = 60_000, deep = 12
    private static let script = Finder(#"(?is)<script\b[^>]*application/ld\+json[^>]*>(.*?)</script\s*>"#)

    /// A JSON list of reservations, or blank when `html` has none.
    static func of(_ html: String) -> String {
        guard html.range(of: "schema.org", options: .caseInsensitive) != nil else { return "" }
        var got: [JSON] = []
        for m in script.groups(html) {
            var s = (m[1] ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            for (a, b) in [("<!--", "-->"), ("//<![CDATA[", "//]]>")] {
                if s.hasPrefix(a) { s.removeFirst(a.count) }
                if s.hasSuffix(b) { s.removeLast(b.count) }
            }
            if let j = read(s) ?? read(MailText.entities(s)) { got.append(j) }
        }
        got += items(html)
        var out: [JSON] = [], size = 0
        for o in got.flatMap({ reservations($0, 0) }) {
            size += o.encoded.count
            if out.count == most || size > max { break }
            if !out.contains(o) { out.append(o) }
        }
        return out.isEmpty ? "" : JSON.array(out).encoded
    }
    /// Senders write it loosely, with commas at the end and comments.
    private static func read(_ s: String) -> JSON? {
        if let j = JSON.parse(s) { return j }
        guard let o = try? JSONSerialization.jsonObject(with: Data(s.utf8), options: [.json5Allowed, .fragmentsAllowed]), JSONSerialization.isValidJSONObject(o),
              let d = try? JSONSerialization.data(withJSONObject: o) else { return nil }
        return JSON.parse(String(decoding: d, as: UTF8.self))
    }

    private static let event = "CalendarFile"
    /// `data` with the calendar file `ics` of the mail, when that is an invitation, an answer or a cancellation, see `Ical.core`.
    static func with(_ data: String, _ ics: String) -> String {
        let core = Ical.core(ics)
        guard !core.isEmpty, core.count <= max else { return data }
        let had = JSON.parse(data.isEmpty ? "[]" : data)?.items ?? []
        return JSON.array(had + [.object([.init("@type", .string(event)), .init("ics", .string(core))])]).encoded
    }
    /// The calendar file in `data`, or nil.
    static func calendar(_ data: String) -> String? {
        guard data.contains(event) else { return nil }
        return JSON.parse(data)?.items?.first { type($0) == event }?["ics"]?.word
    }

    /// The short name of a type or a value, without the address before it.
    static func name(_ e: JSON?) -> String {
        let v = (e?.items?.first ?? e)?.word ?? ""
        return String(v.split(separator: "/", omittingEmptySubsequences: false).last ?? "").split(separator: "#", omittingEmptySubsequences: false).last.map(String.init) ?? ""
    }
    static func type(_ o: JSON) -> String { name(o["@type"] ?? o["type"]) }

    private static func reservations(_ e: JSON, _ depth: Int) -> [JSON] {
        guard depth <= deep else { return [] }
        if let l = e.items { return l.flatMap { reservations($0, depth + 1) } }
        guard let f = e.fields else { return [] }
        let t = type(e)
        return t.hasSuffix("Reservation") && t.count > 11 ? [e] : f.flatMap { reservations($0.value, depth + 1) }
    }

    // MARK: Microdata

    private static let tag = Finder(#"<(/?)([a-zA-Z][a-zA-Z0-9]*)((?:[^>"']|"[^"]*"|'[^']*')*)>|([^<]+)|<"#)
    private static let comment = Finder(#"(?s)<!--.*?-->"#)
    private static let void: Set = ["br", "img", "hr", "input", "meta", "link", "area", "base", "col", "embed", "source", "wbr"]
    private static let attr = Finder(#"([a-zA-Z-]+)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+)))?"#)

    private final class Item {
        var props: [JSON.Field] = []
        func add(_ k: String, _ v: JSON) {
            guard let i = props.firstIndex(where: { $0.key == k }) else { props.append(.init(k, v)); return }
            props[i] = .init(k, .array((props[i].value.items ?? [props[i].value]) + [v]))
        }
    }
    private struct Open { let name: String, item: Item?, prop: String; var words: String? }

    private static func items(_ html: String) -> [JSON] {
        guard html.range(of: "itemtype", options: .caseInsensitive) != nil else { return [] }
        var tops: [JSON] = [], stack: [Open] = []
        func put(_ prop: String, _ v: JSON) {
            guard let o = stack.last(where: { $0.item != nil })?.item else { tops.append(v); return }
            for p in prop.split(separator: " ") { o.add(String(p), v) }
        }
        func close(_ x: Open) {
            if let i = x.item { put(x.prop, .object(i.props)) } else if let w = x.words { put(x.prop, .string(w.split(whereSeparator: \.isWhitespace).joined(separator: " "))) }
        }
        for m in tag.groups(comment.replacing(html) { _ in "" }) {
            if let t = m[4] { let s = MailText.entities(t); for i in stack.indices where stack[i].words != nil { stack[i].words! += s }; continue }
            guard let name = m[2]?.lowercased() else { continue }
            if m[1] == "/" {
                if let i = stack.lastIndex(where: { $0.name == name }) { while stack.count > i { close(stack.removeLast()) } }
                continue
            }
            var a: [String: String] = [:]
            for x in attr.groups(m[3] ?? "") { if let k = x[1]?.lowercased(), a[k] == nil { a[k] = MailText.entities(x[2] ?? x[3] ?? x[4] ?? "") } }
            let prop = a["itemprop"] ?? ""
            var item: Item?
            if a["itemscope"] != nil { item = Item(); item!.props = [.init("@type", .string(a["itemtype"] ?? ""))] }
            let value = item == nil && !prop.isEmpty ? a["content"] ?? a["datetime"] ?? (["link", "a", "img"].contains(name) ? a["href"] ?? a["src"] : nil) : nil
            if let value { put(prop, .string(value.trimmingCharacters(in: .whitespacesAndNewlines))) }
            let open = Open(name: name, item: item, prop: prop, words: item == nil && !prop.isEmpty && value == nil ? "" : nil)
            if void.contains(name) { if item != nil { close(open) } } else if stack.count < 200 { stack.append(open) }
        }
        while let x = stack.popLast() { close(x) }
        return tops
    }
}
