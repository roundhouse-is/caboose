import Foundation

/// What the model gets to know of the files and documents of a chat: `document_read`, and a line at the end of the newest message. The words
/// are those of the Android app.
enum DocRead {
    nonisolated static let name = "document_read"

    static func rounds(_ tool: String, _ b: Budget) -> Int { tool == name ? b.steps(of: b.pageChars) : 0 }

    /// What can be read in a chat: a file that a person attached, or a document that an answer wrote.
    struct Source {
        let name: String, unit: String, parts: [String], total: Int
        /// The titles of the parts of a document, for one that is too long for an answer.
        var titles: ((Int) -> String)?
        var pasted = false
        init(_ d: Document) {
            let text = d.newest?.text ?? "", kind = d.kind
            name = d.name; unit = FileText.part; parts = DocParts.texts(text, kind); total = parts.count
            titles = { DocParts.names(DocParts.of(text, kind), $0) }
        }
        init?(_ f: Attached) {
            guard let t = f.text else { return nil }
            self.init(f.name, t)
        }
        init(_ name: String, _ t: FileText) { self.name = name; unit = t.unit; parts = t.parts; total = t.total; pasted = t.pasted }
    }
    static func sources(_ chat: Chat) -> [Source] { chat.files.compactMap(Source.init) + chat.papers.map(Source.init) }

    private static let none = "No file is attached to this chat."
    private static func unknown(_ all: [Source]) -> String { "no file with that name. Attached: \(WordSearch.unique(all.map(\.name)).joined(separator: ", "))." }
    private static func pick(_ all: [Source], _ file: String) -> Source? {
        let f = file.lowercased()
        func front(_ n: String) -> String { n.contains(".") ? String(n[..<n.lastIndex(of: ".")!]) : n }
        return all.last { $0.name.lowercased() == f || DocTurn.same($0.name, file) } ?? all.last { let n = $0.name.lowercased(); return !f.isBlank && (n.contains(f) || f.contains(front(n))) } ?? (all.count == 1 || f.isBlank ? all.last : nil)
    }

    /// All words of a file. `missing` says what is not among them.
    struct Whole: Equatable { var text: String, missing = "" }
    static func whole(_ all: [Source], _ file: String) throws -> Whole {
        guard !all.isEmpty else { throw ToolFault(none) }
        guard let d = pick(all, file) else { throw ToolFault(unknown(all)) }
        let bare = d.parts.indices.filter { d.parts[$0].isBlank }.map { $0 + 1 }
        guard bare.count < d.parts.count else { throw ToolFault("\(d.name) has no words that can be read.") }
        let missing = d.parts.count < d.total ? "text has only the start of this file, which is longer than the iPhone keeps" : bare.isEmpty ? "" : "text is without \(LongText.names(bare, d.unit)) of this file, where no words were found"
        return Whole(text: d.parts.joined(separator: "\n"), missing: missing)
    }

    static func answer(_ all: [Source], file: String, pages: String, search: String, room: Int) -> String {
        guard !all.isEmpty else { return none }
        guard let d = pick(all, file) else { return "Error: " + unknown(all) }
        let room = room - 350 - d.name.count, label = FileMessage.name(d.name)
        func wrap(_ body: String) -> String { FileMessage.wrap(label, d.unit, d.total, body, pasted: d.pasted) }
        func names(_ n: [Int]) -> String { LongText.names(n, d.unit) }
        if !search.isBlank {
            let hits = WordSearch.find(d.parts, search, 12)
            guard !hits.isEmpty else { return "\(d.name): nothing found for these words. Try other words in the language of the file, or read \(d.unit)s. It has \(d.total)." }
            return "\(d.name), found on \(names(hits.map { $0.part + 1 })) of \(d.total).\n" + wrap(fit(hits, room).map { FileMessage.piece(d.unit, $0.part + 1, $0.text) }.joined(separator: "\n"))
        }
        if pages.isBlank, let titles = d.titles, d.parts.count > 1, d.parts.enumerated().reduce(0, { $0 + FileMessage.piece(d.unit, $1.offset + 1, $1.element).count + 1 }) > room {
            return "\(d.name) has \(d.total) parts and is too long for one answer. Read some with pages, or search. The parts: " + titles(room - 200)
        }
        let want = pages.isBlank ? Array(d.parts.indices.map { $0 + 1 }) : LongText.numbers(pages, d.parts.count)
        guard !want.isEmpty else { return "Error: \(d.name) has \(d.unit)s 1 to \(d.parts.count)." }
        var got: [String] = [], used = 0
        for p in want {
            let t = FileMessage.piece(d.unit, p, d.parts[p - 1])
            if used + t.count + 1 > room { if got.isEmpty { got.append("\(t.prefix(max(room - 80, 200)))\n[cut, use search for the rest of this \(d.unit)]") }; break }
            got.append(t); used += t.count + 1
        }
        let left = Array(want.dropFirst(got.count))
        return "\(d.name), \(names(Array(want.prefix(got.count)))) of \(d.total)." + (left.isEmpty ? "" : " Still to read: \(names(left)).") + "\n" + wrap(got.joined(separator: "\n"))
    }
    private static let did = Pattern(#"^(.+?), (found on )?((?:page|part)s? [^\n]*? of \d+)\."#)
    /// What a finished step did: "Read Lease.pdf, pages 3 to 7 of 14". Nil for another tool, and when nothing was read.
    static func title(_ s: Step) -> String? {
        guard s.tool == name, s.state == .done, let m = did.first(s.result) else { return nil }
        return "\(m.groups[2].isEmpty ? "Read" : "Searched") \(m.groups[1]), \(m.groups[3])"
    }
    /// Hits in the order of the file, as many as fit, the best ones first in line.
    nonisolated static func fit(_ hits: [(part: Int, text: String)], _ room: Int) -> [(part: Int, text: String)] {
        var left = room
        return hits.filter { h in let n = h.text.count + 20; guard n <= left else { return false }; left -= n; return true }.sorted { $0.part < $1.part }
    }

    /// The last words of a text, for the model to go on from.
    static func end(_ text: String) -> String { String(text.suffix(400).trimmingCharacters(in: .whitespacesAndNewlines).suffix(160)) }

    /// What the model cannot know from the chat itself, for the newest message only: the document on the screen, a version that the person put
    /// back since the `last` message, one that the last answer did not finish, and the names of those whose text is in none of the calls that
    /// it sees again, and how a document shows a picture of the chat. Empty without any of it.
    static func tail(_ all: [Document], open: UUID?, kept: [KeptTurn], since last: Date, reads: Bool, writes: Bool, pictures: Int) -> String {
        var l: [String] = []
        if let d = all.first(where: { $0.id == open }), let v = d.newest {
            let n = DocParts.of(v.text, d.kind).count
            l.append("On the user's screen: the document \"\(d.name)\", version \(v.number), \(n == 1 ? "1 part" : "\(n) parts").")
        }
        for d in all { if let v = d.newest, v.byUser, v.created > last { l.append("The user went back to an earlier text of \"\(d.name)\"." + (reads ? " Read it with \(name) before you change it." : "")) } }
        if writes { for d in all { if let v = d.newest, !v.whole, !v.byUser, v.created > last { l.append("\"\(d.name)\" is not finished: you were stopped. Its text ends with: \"\(end(v.text))\". To go on, write the rest with \(DocWrite.name), change and only put.") } } }
        let calls = kept.flatMap(\.rounds).flatMap(\.calls).filter { $0.name == DocWrite.name }.compactMap { DocCall.read($0.arguments) }
        let seen = calls.filter { $0.text != nil }.compactMap { DocTurn.find($0.name, all)?.id }, unseen = all.filter { !seen.contains($0.id) }
        if reads, !unseen.isEmpty { l.append("Documents of this chat: \(unseen.suffix(8).map { "\"\($0.name)\"" }.joined(separator: ", ")). \(name) reads them.") }
        if writes, case let hint = DocPictures.hint(pictures), !hint.isEmpty { l.append(hint) }
        return l.isEmpty ? "" : "\n\n[\(l.joined(separator: " "))]"
    }
}

nonisolated extension KeptTurn {
    /// This turn with another result of one call. Nil when the call is not in it.
    func answering(_ id: String, _ words: String) -> KeptTurn? {
        var t = self
        for r in t.rounds.indices { for c in t.rounds[r].calls.indices where t.rounds[r].calls[c].id == id { t.rounds[r].calls[c].result = words } }
        return t == self ? nil : t
    }
    static let deleted = "[The user deleted it.]"
    /// This turn without the text of the document `name`. Nil when it holds nothing of it.
    func without(_ name: String) -> KeptTurn? {
        var t = self
        for r in t.rounds.indices { for c in t.rounds[r].calls.indices {
            let call = t.rounds[r].calls[c]
            guard [DocWrite.name, DocRead.name].contains(call.name), call.result.split(separator: "\n").first?.contains(name) == true || JSON.parse(call.arguments)?.fields?.contains(where: { $0.value.text == name }) == true else { continue }
            if call.name == DocWrite.name { t.rounds[r].calls[c].arguments = DocWrite.shown(call.arguments) }
            t.rounds[r].calls[c].result = Self.deleted
        } }
        return t == self ? nil : t
    }
}
