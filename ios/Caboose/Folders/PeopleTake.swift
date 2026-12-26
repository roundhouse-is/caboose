import Foundation

/// Who comes into Your people from the contacts and from the birthdays of the calendar, see docs/design/your-people.md. Nobody comes in without
/// a tap of the person, and nobody twice. The cases are in people.json, which both apps are held to. Pure. The same as `PeopleTake` of the
/// Android app.
nonisolated enum PeopleTake {
    /// Somebody with the `birth` that is known of them, as `People.Birth.value` has it, or blank.
    struct Found: Equatable, Sendable, Identifiable {
        let name: String
        var birth = ""
        /// What is remembered of an offer that was turned down.
        var id: String { "\(People.words(name).joined(separator: " "))|\(birth.suffix(5))" }
    }

    /// The birthday as a contact has it: 1987-12-29, --12-29, or with a year of long ago where the year is not known. Blank when it is no day.
    static func birth(_ date: String, today: Day) -> String {
        guard let m = date.trimmingCharacters(in: .whitespaces).wholeMatch(of: /([0-9]{4}|-)-?([0-9]{2})-?([0-9]{2})(?:T.*)?/) else { return "" }
        let y = String(m.1), day = "\(m.2)-\(m.3)"
        if y != "-", let b = People.birth("\(y)-\(day)", today: today, monthFirst: false) { return b.value }
        return Day("2020-\(day)") != nil && (y == "-" || (Int(y) ?? 0) < today.year - 100) ? "--\(day)" : ""
    }

    private static let day = #"(?:birthday|b-?day|geburtstag|geb\.?)"#
    private static let of = [#"^(.+?)\s*['\u2019]s?\s+(?:\d+\S*\s+)?"# + day + "$", #"^(?:\d+\S*\s+)?"# + day + #"(?:\s+(?:of|von))?\s*[:\u2013-]?\s+(.+)$"#, #"^(.+?)\s+(?:hat\s+)?(?:\d+\S*\s+)?"# + day + "$"]
        .map { try! NSRegularExpression(pattern: $0, options: .caseInsensitive) }
    private static let nobody: Set<String> = ["my", "mein", "meine", "dein", "alles", "our", "unser", "happy", "the", "der", "kids", "family", "familie"]
    private static let small: Set<String> = ["de", "da", "di", "la", "van", "von", "der", "den", "bin", "al", "el"]
    /// Names that end in s by themselves, so that "Sams Geburtstag" is of Sam and "Jonas Geburtstag" of Jonas.
    private static func ownS(_ name: String) -> Bool {
        let n = name.lowercased()
        return ["es", "is", "us", "ss"].contains { n.hasSuffix($0) }
            || ["jon", "luk", "luc", "andre", "thom", "matthi", "mathi", "mati", "tobi", "nikl", "nicol", "nichol", "eli", "ili", "sil", "kost"].contains { n == $0 + "as" } || ["hans", "jens", "lars", "nils", "mats"].contains(n)
    }
    private static func bare(_ s: String, keep: String = "") -> String {
        var t = Substring(s)
        func sign(_ c: Character) -> Bool { !c.isLetter && !c.isNumber && !keep.contains(c) }
        while let c = t.first, sign(c) { t.removeFirst() }
        while let c = t.last, sign(c) { t.removeLast() }
        return String(t)
    }
    /// "Sommer, Lea" as an address book may have it is Lea Sommer. "Lea Sommer, MD" stays.
    static func name(_ raw: String) -> String {
        let t = raw.split(whereSeparator: \.isWhitespace).joined(separator: " "), two = t.split(separator: ",", omittingEmptySubsequences: false).map { $0.trimmingCharacters(in: .whitespaces) }
        guard two.count == 2, !two[0].isEmpty, !two[1].isEmpty else { return t }
        let l = two[0].split(separator: " "), f = two[1].split(separator: " ")
        let swaps = l.dropLast().allSatisfy { small.contains($0.lowercased()) } && f.count <= 3 && !f.contains { w in let x = People.words(String(w)); return x.count == 1 && titles.contains(x[0]) }
        return swaps ? "\(two[1]) \(two[0])" : t
    }
    private static let titles: Set<String> = ["dr", "prof", "md", "phd", "msc", "mba", "ma", "jr", "sr", "ii", "iii"]
    /// Whose birthday a yearly event is by its `title`, or nil when it is none or names nobody.
    static func whose(_ title: String) -> String? {
        let t = bare(title).split(whereSeparator: \.isWhitespace).joined(separator: " ")
        for (i, r) in of.enumerated() {
            guard let m = r.firstMatch(in: t, range: NSRange(t.startIndex..., in: t)), let at = Range(m.range(at: 1), in: t) else { continue }
            var name = bare(String(t[at]), keep: ".")
            if i == 2, t.lowercased().hasSuffix("geburtstag"), !t.lowercased().contains(" hat "), name.hasSuffix("s"), !ownS(name.split(separator: " ").last.map(String.init) ?? "") { name.removeLast() }
            name = self.name(name)
            let l = name.split(separator: " ").map(String.init)
            guard let first = l.first, l.count <= 4, !nobody.contains(People.words(first).first ?? ""), l.allSatisfy({ $0.first?.isUppercase == true || small.contains($0) }) else { return nil }
            return name
        }
        return nil
    }

    /// Those of `l` that tell something new: somebody who is not in `book`, or their birthday where the page has none. Each once, in their order.
    static func fresh(_ l: [Found], _ book: People.Book) -> [Found] {
        var seen = Set<String>()
        return l.filter { !$0.name.isBlank && seen.insert($0.id).inserted }.filter { f in book.has(f.name, f.birth).map { $0.birthday == nil && !f.birth.isEmpty } ?? true }
    }
    /// What to write for each of `l`, in groups as `FolderWork.savePeople(_:groups:)` takes them.
    static func entries(_ l: [Found], _ book: People.Book) -> [[FolderEntry]] {
        fresh(l, book).map { f in
            func day(_ about: Int) -> FolderEntry { var e = FolderEntry(kind: .date, label: People.birthday, value: f.birth, quote: "", mail: 0, at: .distantPast); e.about = about; return e }
            if let p = book.has(f.name, f.birth) { return [day(p.id)] }
            return [FolderEntry(kind: .person, value: f.name.trimmingCharacters(in: .whitespaces), quote: "", mail: 0, at: .distantPast)] + (f.birth.isEmpty ? [] : [day(FolderWork.first)])
        }
    }
    /// "Added Ada Lindner", or "Added Ada Lindner and 2 more".
    static func said(_ l: [Found]) -> String { "Added \(l[0].name)" + (l.count > 1 ? " and \(l.count - 1) more" : "") }
}
