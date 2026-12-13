import Foundation
import SwiftData

/// A text that somebody wants to keep, written in a chat. It goes with its chat. See docs/architecture/written-documents.md.
@Model final class Document {
    var id = UUID()
    var name = ""
    /// One line for the card.
    var about = ""
    var kindName = DocKind.markdown.rawValue
    var created = Date.now
    /// Not `updated`, see `Chat.changed`.
    var changed = Date.now
    var chat: Chat?
    @Relationship(deleteRule: .cascade, inverse: \DocVersion.document) var versions: [DocVersion] = []
    @Relationship(deleteRule: .cascade, inverse: \Meaning.document) var meanings: [Meaning] = []

    init(name: String, about: String, kind: DocKind) { self.name = name; self.about = about; kindName = kind.rawValue }
    var kind: DocKind { DocKind(rawValue: kindName) ?? .markdown }
    /// The newest first.
    var ordered: [DocVersion] { versions.sorted { $0.number > $1.number } }
    var newest: DocVersion? { versions.max { $0.number < $1.number } }

    /// How many versions stay.
    static let kept = 10
    /// A new text on top.
    @discardableResult func add(_ text: String, whole: Bool, byUser: Bool = false) -> DocVersion {
        let v = DocVersion(number: (newest?.number ?? 0) + 1, text: text, whole: whole, byUser: byUser)
        versions.filter { $0.number <= v.number - Self.kept }.forEach { old in versions.removeAll { $0 === old }; modelContext?.delete(old) }
        modelContext?.insert(v)
        v.document = self
        changed = v.created
        return v
    }
    /// Puts an earlier text on top again. Nothing is taken away, so this can be undone in the same way.
    func back(to number: Int) {
        guard number != newest?.number, let old = versions.first(where: { $0.number == number }) else { return }
        add(old.text, whole: old.whole, byUser: true)
        try? modelContext?.save()
    }
    /// Sets or clears a tick of a checklist. That is no version: it is what the list is for.
    func tick(_ nth: Int) {
        guard let v = newest, let now = Ticks.flip(v.text, nth) else { return }
        v.text = now
        try? modelContext?.save()
    }
}

/// One text of a document, as a whole.
@Model final class DocVersion {
    var number = 1
    var text = ""
    /// False when the answer ended before the text did.
    var whole = true
    /// An earlier text that a person put back.
    var byUser = false
    var created = Date.now
    var document: Document?
    init(number: Int, text: String, whole: Bool, byUser: Bool) { self.number = number; self.text = text; self.whole = whole; self.byUser = byUser }
}

extension Chat {
    /// Its documents, the oldest first.
    var papers: [Document] { documents.sorted { $0.created < $1.created } }
    func paper(_ id: UUID?) -> Document? { documents.first { $0.id == id } }
}

extension Store {
    /// Deletes the document and what later turns would send of its text.
    func delete(_ d: Document) {
        let chat = d.chat
        for e in chat?.entries ?? [] { if let was = e.kept, let now = was.without(d.name) { e.kept = now } }
        chat?.documents.removeAll { $0 === d }
        if let chat { removeLoaded(chat.id, still: chat.documents) }
        context.delete(d)
        try? context.save()
    }
}
