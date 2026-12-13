import Foundation
import SwiftData

/// What a text of the user is about, as numbers that `model` made, see docs/architecture/past-chats.md. `hash` tells whether the text is still
/// the same. The text itself is not here. A row goes with its message, document, file or memory.
@Model final class Meaning {
    var key = ""
    var kindName = ""
    var owner = UUID()
    var chat: UUID?
    var model = ""
    var mark = ""
    var vector = Data()
    var entry: Entry?
    var document: Document?
    var file: Attached?
    var memory: Memory?
    init(_ s: Subject, model: String, mark: String, vector: Data) { key = s.key; kindName = s.kind.rawValue; owner = s.id; chat = s.chat; self.model = model; self.mark = mark; self.vector = vector }
}

/// What a `Meaning` is about: a question with its answers, by its first message, or one other text.
nonisolated struct Subject: Hashable, Sendable {
    enum Kind: String { case talk, document, file, memory }
    var kind: Kind, id: UUID, chat: UUID? = nil
    var key: String { "\(kind.rawValue) \(id.uuidString)" }
}

extension Store {
    private func one<T: PersistentModel>(_ p: Predicate<T>) -> T? { try? context.fetch(FetchDescriptor(predicate: p)).first }

    /// Nothing is written for something that was deleted while the server worked.
    func put(_ s: Subject, model: String, mark: String, vector: Data) {
        let id = s.id, row = Meaning(s, model: model, mark: mark, vector: vector)
        switch s.kind {
        case .talk: guard let e = one(#Predicate<Entry> { $0.id == id }) else { return }; context.insert(row); row.entry = e
        case .document: guard let d = one(#Predicate<Document> { $0.id == id }) else { return }; context.insert(row); row.document = d
        case .file: guard let f = one(#Predicate<Attached> { $0.id == id && !$0.gone }) else { return }; context.insert(row); row.file = f
        case .memory: guard let m = one(#Predicate<Memory> { $0.id == id }) else { return }; context.insert(row); row.memory = m
        }
    }
    /// The question that `e` belongs to holds its words too, so its row goes with it and is made again.
    func forgetTalk(of e: Entry) {
        let talk = e.chat?.entries.filter { $0.role == .user && $0.order <= e.order }.max { $0.order < $1.order }
        talk?.meanings.forEach(context.delete)
    }
}
