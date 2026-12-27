import Foundation

/// Who travels, as a pass or a mail prints it: "MUELLER/ANNA MRS", "Anna/Mueller" and "Anna Müller" are one person, shown once and as people
/// write a name. Two people with one surname stay two. The Android app has the same rules, and both read flight-card.json.
nonisolated enum Riders {
    private static let titles: Set = ["mr", "mrs", "ms", "miss", "mstr", "dr", "herr", "frau", "inf", "infant", "chd", "child"]
    /// A title that a pass prints right behind the given name. MS is not one of them: Adams ends with it too.
    private static let glued = Finder(#"(?<=\p{L}{3})(MRS|MSTR|MISS|MR|INF|CHD)$"#)
    private static let letters = Finder(#"\p{L}+"#)
    private static let folds = [("ß", "ss"), ("ø", "o"), ("æ", "a"), ("œ", "o"), ("đ", "d"), ("ł", "l")]

    private static func shouted(_ s: String) -> Bool { !s.contains(where: \.isLowercase) && s.contains(where: \.isUppercase) }
    private static func cased(_ s: String) -> String { letters.replacing(s) { m in m[0].prefix(1) + m[0].dropFirst().lowercased() } }

    /// `s` as people write it: with a slash in capitals the surname stands first.
    static func shown(_ s: String) -> String {
        let t = s.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let cut = t.firstIndex(of: "/") else { return shouted(t) && t.contains(" ") ? cased(t) : t }
        if !shouted(t) { return t.split(separator: "/").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }.joined(separator: " ") }
        var given = t[t.index(after: cut)...].split { $0 == " " || $0 == "/" }.map(String.init)
        while given.count > 1, let last = given.last, titles.contains(last.trimmingCharacters(in: .init(charactersIn: ".")).lowercased()) { given.removeLast() }
        if let last = given.popLast() { given.append(glued.replacing(last) { _ in "" }) }
        return cased((given + [t[..<cut].trimmingCharacters(in: .whitespaces)]).filter { !$0.isEmpty }.joined(separator: " "))
    }

    /// The words of a name without its title, its accents and the ways to write an umlaut.
    private static func words(_ s: String) -> Set<String> {
        var t = shown(s).lowercased()
        for (a, b) in folds { t = t.replacingOccurrences(of: a, with: b) }
        t = t.folding(options: .diacriticInsensitive, locale: Locale(identifier: "en_US_POSIX"))
        for (a, b) in [("ae", "a"), ("oe", "o"), ("ue", "u")] { t = t.replacingOccurrences(of: a, with: b) }
        return Set(letters.all(in: t).compactMap { $0.groups[0] }.filter { $0.count > 1 && !titles.contains($0) })
    }

    /// True when `a` and `b` name one person: the same words in any order, or one of them leaves out a further given name.
    static func same(_ a: String, _ b: String) -> Bool {
        let x = words(a), y = words(b)
        if x.isEmpty || y.isEmpty { return !a.isBlank && Leg.plain(a) == Leg.plain(b) }
        return x == y || min(x.count, y.count) > 1 && (x.isSuperset(of: y) || y.isSuperset(of: x))
    }

    /// True when `printed` is the name that the code of a pass has as `coded`, which is cut off after 20 signs when it is `cut`.
    static func coded(_ printed: String, _ coded: String, cut: Bool) -> Bool {
        if same(printed, coded) { return true }
        let y = words(coded), x = words(printed)
        return cut && !y.isEmpty && x.count > 1 && y.allSatisfy { w in x.contains { $0.hasPrefix(w) } }
    }

    /// How surely the parts of a name are in their order.
    private static func rank(_ s: String) -> Int { !s.contains("/") ? 0 : shouted(s) ? 1 : 2 }

    /// `l` with each person once. Two seats on one way are two places, so they stay.
    static func once(_ l: [Rider]) -> [Rider] {
        l.reduce(into: [Rider]()) { out, r in
            guard !r.name.isBlank, let i = out.firstIndex(where: { same($0.name, r.name) && ($0.seat.isEmpty || r.seat.isEmpty || $0.seat == r.seat) }) else { out.append(r); return }
            out[i] = Rider(name: rank(r.name) < rank(out[i].name) ? r.name : out[i].name, seat: out[i].seat.isEmpty ? r.seat : out[i].seat)
        }.map { Rider(name: shown($0.name), seat: $0.seat) }
    }

    /// The names in `l`, each person once.
    static func names(_ l: [String]) -> [String] { once(l.filter { !$0.isBlank }.map { Rider(name: $0.trimmingCharacters(in: .whitespacesAndNewlines)) }).map(\.name) }

    private static let small: Set = ["am", "an", "der", "die", "den", "im", "in", "ob", "und", "and", "of", "on", "upon", "de", "del", "di", "da", "do", "du", "la", "le", "les", "sur", "aan"]
    /// The name of a town or station, which a pass prints in capitals, as a map writes it.
    static func town(_ s: String) -> String {
        guard shouted(s), s.filter(\.isLetter).count >= 4 else { return s }
        var first = true
        return letters.replacing(s) { all in
            defer { first = false }
            let m = String(all[0]), w = m.lowercased()
            if m.count == 3, !Zones.airport(m).isEmpty { return m }
            return !first && small.contains(w) ? w : String(m.prefix(1)) + String(w.dropFirst())
        }
    }
}
