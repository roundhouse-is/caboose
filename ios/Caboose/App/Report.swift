import Foundation

/// A report of a problem or a wish. Nothing goes that the page did not show. The rules and their cases are those of the Android app, see
/// `reports.json`.
nonisolated struct Report {
    static let label = "Report this answer", row = "Report a problem or a wish", title = "Report", wrong = "Something is wrong", miss = "I miss something"
    /// Where a mail goes. The same address as in the Android app.
    static let to = "hello@caboose.roundhouse.is"
    static let words = 10_000, gone = "[taken out]", long = "Only the first 10,000 characters go into the mail."
    /// The field keeps more than the mail takes, so that a long paste is not lost without a word.
    static let field = 50_000

    /// `attached` is how many pictures go with it.
    struct Answer { var words: String, picture = false, attached = 0 }
    /// One line of what goes along. `all` is what stands behind it, for the one that is too long for a line.
    struct Row: Identifiable { let label: String, value: String; var all = ""; var id: String { label } }
    struct Clean { let text: String, taken: [String] }

    var wish = false, words = "", onlyWords = false
    /// What looked like a key and was put back by the person.
    var back: Set<String> = []
    var app = "", place: ReportPlace?, server = "", answer: Answer?
    /// A mail app takes the whole text as a part of an address.
    var most = 8_000, mostWords = Self.words

    private var said: Clean { Self.clean(words.trimmingCharacters(in: .whitespacesAndNewlines), back: back) }
    private var told: Clean? { wish || onlyWords ? nil : answer.map { Self.clean($0.words.trimmingCharacters(in: .whitespacesAndNewlines), back: back) } }
    /// The words as they go.
    var text: String { Self.cut(said.text, mostWords) }
    var long: Bool { said.text.count > mostWords }
    private static func cut(_ s: String, _ most: Int) -> String { s.count > most ? s.prefix(most).trimmingCharacters(in: .whitespacesAndNewlines) + "\n(The rest is left out.)" : s }
    var taken: [String] { said.taken + (told?.taken ?? []) }
    var ready: Bool { !text.isEmpty || told != nil }
    var subject: String { wish ? "A wish for Caboose" : "A problem in Caboose" }
    private var quote: String? { told.map { Self.cut($0.text, most) } }
    var rows: [Row] {
        if onlyWords { return [] }
        var all = [Row(label: "App, phone", value: app)]
        if wish { return all }
        if let place { all.append(Row(label: "Page", value: place.rawValue)) }
        if !server.isEmpty { all.append(Row(label: "AI server", value: server)) }
        if let quote, let answer { all.append(Row(label: "Answer", value: Self.value(answer), all: quote)) }
        return all
    }
    private static func value(_ a: Answer) -> String {
        if a.picture { return a.attached == 0 ? "The description of the picture" : a.attached == 1 ? "The picture you picked" : "The \(a.attached) pictures you picked" }
        let n = a.words.split(whereSeparator: \.isWhitespace).count
        return "The one you picked, \(n == 1 ? "1 word" : "\(n) words")"
    }
    private static func head(_ a: Answer) -> String {
        if !a.picture { return "The answer:" }
        return a.attached == 0 ? "The picture was made from this description:" : a.attached == 1 ? "The picture is attached. It was made from this description:" : "The \(a.attached) pictures are attached. They were made from this description:"
    }
    var mail: String {
        let about = rows.filter { $0.all.isEmpty }.map { "\($0.label): \($0.value)" }.joined(separator: "\n")
        return [text, about, answer.flatMap { a in quote.map { "\(Self.head(a))\n\($0)" } } ?? ""].filter { !$0.isEmpty }.joined(separator: "\n\n")
    }
    var url: URL? { Mailto.url([Self.to], subject, mail) }

    /// Forms that kept steps do not blank: more keys of servers, a name and password in an address, and bare random strings.
    private static let more = Finder(#"\b(?:rh_|hf_|gsk_|glpat-|[sr]k_(?:live|test)_)[A-Za-z0-9_-]{16,}|(?<=\b[Bb]earer )[A-Za-z0-9._~+/=-]{16,}|(?<=://)[^\s/@:]*:[^\s/@]+(?=@)"#)
    private static let bare = Finder(#"(?<![A-Za-z0-9/_@])[A-Za-z0-9_+-]{16,}(?![A-Za-z0-9/_@])"#)

    /// `s` without the keys, passwords and codes that `Kept`, `more` or `bare` knows by their form, apart from those in `back`. `taken` is in the order of the text.
    static func clean(_ s: String, back: Set<String>) -> Clean {
        let masked = bare.replacing(more.replacing(Kept.blank(s)) { _ in Kept.hidden }) { m in Kept.isRandom(m[0]) ? Kept.hidden : m[0] }
        let parts = masked.components(separatedBy: Kept.hidden)
        guard parts.count > 1 else { return Clean(text: s, taken: []) }
        var out = parts[0], taken: [String] = [], rest = s.dropFirst(parts[0].count)
        for (i, next) in parts.enumerated().dropFirst() {
            // The words between two of them stand in the text as they were, and the last ones at its end.
            let end = i == parts.count - 1 ? rest.index(rest.endIndex, offsetBy: -min(next.count, rest.count)) : rest.dropFirst().range(of: next)?.lowerBound ?? rest.startIndex
            let secret = String(rest[rest.startIndex..<end])
            if back.contains(secret) { out += secret } else { out += gone; taken.append(secret) }
            out += next
            rest = rest[end...].dropFirst(next.count)
        }
        return Clean(text: out, taken: taken)
    }

    /// A model on somebody's own computer can be called by its file, whose folders can hold a name.
    static func model(_ id: String) -> String { id.hasPrefix("/") || id.contains("\\") ? id.split(whereSeparator: { "/\\".contains($0) }).last.map(String.init) ?? id : id }
    static func server(_ kind: String, _ model: String) -> String { [kind, model].filter { !$0.isEmpty }.joined(separator: ", ") }
}

extension Report {
    /// Said for a computer of the person, whose name is theirs.
    static let own = "Own computer"
    /// The server of the chats, by the names that Caboose has for what runs it. Never the name or address that the person gave it. For an
    /// answer of another model only that model is known. `asked` is the name that was asked for, when it is known.
    @MainActor static func server(_ app: AppModel, wrote: String?, asked: String? = nil) -> String {
        let s = app.settings.of(.chat), list = app.states[s.url].list, now = app.model(.chat), id = wrote?.isEmpty == false ? wrote! : now
        if ComputerAsServer.row(asked ?? id) { return own }
        let kind = Service.at(s.url)?.name ?? list?.program?.label ?? (list?.roundhouse == true && list?.models.isEmpty == false ? "Roundhouse" : "")
        return server(id == now || list?.models.contains { $0.id == id } == true ? kind : "", model(app.title(id, on: s)))
    }
    @MainActor static var thisPhone: String {
        let v = ProcessInfo.processInfo.operatingSystemVersion
        return "Caboose \(Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""), \(PhoneName.model(PhoneName.code)), iOS \(v.majorVersion).\(v.minorVersion)"
    }
}

/// Unsent text and choices for one report target.
nonisolated struct ReportDraft: Codable, Equatable, Sendable {
    var wish = false, words = "", onlyWords = false, back: [String] = [], placeId: String?
    var isEmpty: Bool { words.isEmpty && !wish && !onlyWords && back.isEmpty }
}

/// Unsent report drafts kept per target in `file`, outside device backup, until sent or discarded.
nonisolated final class ReportDrafts: @unchecked Sendable {
    static let general = "general"
    static func key(entryId: UUID?) -> String { entryId.map { "answer:\($0.uuidString)" } ?? general }
    static let shared = ReportDrafts(file: Store.place.appending(path: "report-drafts.json"))

    private let file: URL
    private let lock = NSLock()
    private var map: [String: ReportDraft]

    init(file: URL) {
        self.file = file
        self.map = Self.read(file)
    }

    private static func read(_ file: URL) -> [String: ReportDraft] {
        guard let data = try? Data(contentsOf: file),
              let decoded = try? JSONDecoder().decode([String: ReportDraft].self, from: data) else { return [:] }
        return decoded
    }

    private func writeLocked() {
        let fm = FileManager.default
        if map.isEmpty {
            try? fm.removeItem(at: file)
            return
        }
        let dir = file.deletingLastPathComponent()
        let created = !fm.fileExists(atPath: dir.path)
        try? fm.createDirectory(at: dir, withIntermediateDirectories: true)
        var excluded = URLResourceValues()
        excluded.isExcludedFromBackup = true
        if created { var dirURL = dir; try? dirURL.setResourceValues(excluded) }
        guard let data = try? JSONEncoder().encode(map) else { return }
        try? data.write(to: file, options: .atomic)
        var fileURL = file
        try? fileURL.setResourceValues(excluded)
    }

    func load(_ key: String) -> ReportDraft? {
        lock.lock(); defer { lock.unlock() }
        guard let d = map[key], !d.isEmpty else { return nil }
        return d
    }

    func save(_ key: String, _ draft: ReportDraft) {
        lock.lock(); defer { lock.unlock() }
        if draft.isEmpty {
            if map.removeValue(forKey: key) != nil { writeLocked() }
        } else if map[key] != draft {
            map[key] = draft
            writeLocked()
        }
    }

    func clear(_ key: String) {
        lock.lock(); defer { lock.unlock() }
        if map.removeValue(forKey: key) != nil { writeLocked() }
    }

    func clearAll() {
        lock.lock(); defer { lock.unlock() }
        map.removeAll()
        writeLocked()
    }
}
