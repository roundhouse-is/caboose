import Foundation

/// What changed, version by version, from `WHATS-NEW.md` at the root of the repository. The same rules on both phones, see `whats-new.json` of the tests.
nonisolated enum WhatsNew {
    /// One version, with the lines as they stand in the file or, after `shown`, as one phone shows them.
    struct Release: Equatable, Identifiable {
        let version: String, date: String
        var new: [String] = [], fixed: [String] = []
        var id: String { version }
    }
    /// Where the rule on the page goes, and its words.
    struct Had: Equatable { let above: String, words: String }

    static let title = "What's new", updated = "Caboose was updated."
    /// What a version says that has nothing to tell.
    static let small = "Small repairs. Nothing works differently."
    /// The last version that did not keep what was seen. An app that kept nothing had this one or an older one, and nothing on the iPhone says which.
    static let lastSilent = "0.18.1"
    private static let phones = ["Android", "iPhone"]

    /// Every version in the file, in its order. A heading that is no version ends the one before it, and what stands under it is left out.
    static func read(_ text: String) -> [Release] {
        var all: [Release] = [], part = "", within = false
        for raw in text.split(whereSeparator: \.isNewline) {
            let line = raw.trimmingCharacters(in: .whitespaces)
            if line.hasPrefix("## ") {
                let head = line.wholeMatch(of: /## (\d+\.\d+\.\d+) \((.+)\)/)
                within = head != nil; part = ""
                if let head { all.append(Release(version: String(head.1), date: String(head.2))) }
            } else if line.hasPrefix("### ") {
                part = String(line.dropFirst(4))
            } else if line.hasPrefix("- "), within {
                let words = String(line.dropFirst(2))
                if part == "New" { all[all.count - 1].new.append(words) } else if part == "Fixed" { all[all.count - 1].fixed.append(words) }
            }
        }
        return all
    }

    /// What `phone` shows in version `app`: only its lines, without its name, and nothing of a version that is still to come.
    static func shown(_ all: [Release], app: String, phone: String = "iPhone") -> [Release] {
        func mine(_ lines: [String]) -> [String] {
            lines.compactMap { l in
                guard let of = phones.first(where: { l.hasPrefix("\($0): ") }) else { return l }
                return of == phone ? String(l.dropFirst(of.count + 2)) : nil
            }
        }
        return all.filter { !after($0.version, app) }.map { Release(version: $0.version, date: $0.date, new: mine($0.new), fixed: mine($0.fixed)) }
    }

    /// Whether Chats says that the app was updated. `seen` is the last version whose news was seen, empty for an app that kept none.
    static func line(_ shown: [Release], seen: String) -> Bool { shown.contains { !$0.new.isEmpty && after($0.version, seen.isEmpty ? lastSilent : seen) } }

    /// What is kept as seen when the news of `app` is. An older app than the kept one changes nothing, so a closed line stays closed when the newer one is back.
    static func seen(_ kept: String, app: String) -> String { kept.isEmpty || after(app, kept) ? app : kept }

    /// What the iPhone keeps of the versions that ran: the one that did `last`, and the one `before` it, empty when nobody knows it or its rule was seen.
    struct Ran: Equatable { let last: String, before: String }

    /// At a start of `app`. A `fresh` one was never set up, so nothing ran before it.
    static func start(_ ran: Ran, app: String, fresh: Bool) -> Ran { fresh ? Ran(last: app, before: "") : ran.last == app ? ran : Ran(last: app, before: ran.last) }

    /// The rule between what is new to this person and `had`, the version that ran before. Nil when nothing is new, when they had nothing on the page, or when nobody knows what they had.
    static func had(_ shown: [Release], had: String) -> Had? {
        guard !had.isEmpty, shown.contains(where: { after($0.version, had) }), let above = shown.first(where: { !after($0.version, had) }) else { return nil }
        return Had(above: above.version, words: "You had \(had) before")
    }

    /// `a` came after `b`.
    static func after(_ a: String, _ b: String) -> Bool {
        func parts(_ v: String) -> [Int] { v.split(separator: ".").map { Int($0) ?? 0 } }
        return parts(b).lexicographicallyPrecedes(parts(a))
    }

    /// The version of this app.
    static let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "0"
    /// What this iPhone shows.
    static let here = from(Bundle.main.url(forResource: "WHATS-NEW", withExtension: "md"))
    /// Empty when the file cannot be read: then nothing offers it.
    static func from(_ file: URL?) -> [Release] { file.flatMap { try? String(contentsOf: $0, encoding: .utf8) }.map { shown(read($0), app: version) } ?? [] }
    /// What the row in Settings says beside its name. Nil leaves the row away.
    static func row(_ news: [Release]) -> String? { news.isEmpty ? nil : version }
}
