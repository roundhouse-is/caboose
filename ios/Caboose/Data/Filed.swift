import Foundation
import SwiftData

/// What the app keeps and a person can open, delete and bring back: a chat, the picture or a file of a message, or a document.
enum Filed: Hashable, Identifiable {
    case chat(Chat), picture(Entry), document(Document), file(Attached)

    var id: UUID { switch self { case .chat(let c): c.id; case .picture(let e): e.id; case .document(let d): d.id; case .file(let f): f.id } }
    /// The chat it came from.
    var chat: Chat? { switch self { case .chat(let c): c; case .picture(let e): e.chat; case .document(let d): d.chat; case .file(let f): f.entry?.chat } }
    var at: Date { switch self { case .chat(let c): c.changed; case .picture(let e): e.created; case .document(let d): d.changed; case .file(let f): f.created } }
    var what: String { switch self { case .chat: "Chat"; case .picture(let e): e.kind == .picture ? "Picture" : "Photo"; case .document: "Document"; case .file: "File" } }
    var name: String { switch self { case .chat(let c): c.title; case .picture(let e): e.kind == .picture && !e.text.isBlank ? e.text : what; case .document(let d): d.name; case .file(let f): f.name } }
    /// What it is about. A photo has the question that it came with.
    var line: String { switch self { case .chat: ""; case .picture(let e): e.kind == .picture ? "" : e.text; case .document(let d): d.about; case .file(let f): f.status } }
    var from: String { Self.fromLine(chat: chat?.title ?? "", name: name, line: line, day: When.dayYear(at)) }
    /// Where it came from. The chat's title is left out where it only repeats the name or the line, and the day where the line has it.
    static func fromLine(chat: String, name: String, line: String, day: String) -> String {
        func same(_ a: String, _ b: String) -> Bool { !a.isBlank && !b.isBlank && (a.localizedStandardContains(b) || b.localizedStandardContains(a)) }
        let c = chat.trimmingCharacters(in: .whitespacesAndNewlines)
        return [same(c, name) || same(c, line) ? "" : c, line.localizedStandardContains(day) ? "" : day].filter { !$0.isEmpty }.joined(separator: ", ")
    }
    /// Where it stands in its chat.
    var place: UUID? {
        switch self {
        case .chat: nil
        case .picture(let e): e.id
        case .file(let f): f.entry?.id
        case .document(let d): d.chat?.ordered.last { DocCard.of($0)?.doc == d.id }?.id
        }
    }

    /// The words around what was looked for, when nothing else on the row has it.
    func near(_ words: String) -> String? {
        let q = words.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty, !name.localizedStandardContains(q), !line.localizedStandardContains(q) else { return nil }
        let words = switch self {
        case .document(let d): d.newest.map { d.kind == .markdown ? Markdown.plain($0.text) : d.kind.words($0.text) }
        case .file(let f): f.text?.parts.joined(separator: "\n")
        case .chat, .picture: String?.none
        }
        guard let words else { return nil }
        let text = words.split(whereSeparator: \.isWhitespace).joined(separator: " ")
        guard let hit = text.localizedStandardRange(of: q) else { return nil }
        let before = text[..<hit.lowerBound].suffix(40), after = text[hit.upperBound...].prefix(80)
        let start = before.startIndex == text.startIndex ? before : before.drop { $0 != " " }, end = after.endIndex == text.endIndex ? after : after[...(after.lastIndex(of: " ") ?? after.startIndex)]
        return (start.startIndex == text.startIndex ? "" : "\u{2026}") + (start + text[hit] + end).trimmingCharacters(in: .whitespaces) + (after.endIndex == text.endIndex ? "" : "\u{2026}")
    }

    /// What the line with Undo says. What goes with a chat is named before it is gone.
    static func deleted(_ all: [Filed]) -> String {
        guard all.count == 1 else { return "Deleted: \(all.count) files" }
        guard case .chat(let c) = all[0], case let n = c.documents.count, n > 0 else { return "\(all[0].what) deleted" }
        return "Chat deleted, with " + (n == 1 ? "1 document." : "\(n) documents.")
    }

    /// Newest first. Many things get a heading for each month, a few have none.
    static func byMonth(_ all: [Filed]) -> [(month: String, files: [Filed])] {
        guard all.count > 12 else { return all.isEmpty ? [] : [("", all)] }
        return all.reduce(into: []) { out, f in
            let m = f.at.formatted(.dateTime.month(.wide).year())
            if out.last?.month == m { out[out.count - 1].files.append(f) } else { out.append((m, [f])) }
        }
    }
}

extension Store {
    func delete(_ f: Filed) { switch f { case .chat(let c): delete(c); case .picture(let e): deletePicture(e); case .document(let d): delete(d); case .file(let f): delete(f) } }

    /// The documents, files and pictures that hold the words, newest first. A private file is found by its name alone, also while the lock is open.
    func files(_ words: String) -> [Filed] {
        let q = words.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty else { return [] }
        let papers = ((try? context.fetch(FetchDescriptor<Document>())) ?? []).filter { d in [d.name, d.about, d.kind.words(d.newest?.text ?? "")].contains { $0.localizedStandardContains(q) } }
        let files = ((try? context.fetch(FetchDescriptor<Attached>(predicate: #Predicate { !$0.gone && $0.entry != nil }))) ?? []).filter { f in f.name.localizedStandardContains(q) || f.text?.parts.contains { $0.localizedStandardContains(q) } == true && !privates.asks(f) }
        let pictures = (try? context.fetch(FetchDescriptor<Entry>(predicate: #Predicate { $0.file != nil && $0.text.localizedStandardContains(q) }))) ?? []
        return (papers.map(Filed.document) + files.map(Filed.file) + pictures.map(Filed.picture)).sorted { $0.at > $1.at }
    }
}
