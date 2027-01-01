import Foundation
import SwiftData

/// The words of a file that came with a message. The file itself is not kept, except a PDF with pages that were read from a picture: that one stays
/// in the app's own storage, so that it can be read again, and goes with the message.
@Model final class Attached {
    var id = UUID()
    var order = 0
    var created = Date.now
    var name = ""
    var status = ""
    /// See `FileText.data`.
    @Attribute(.externalStorage) var words = Data()
    /// What went out with the message, and goes out with it again. Empty until then.
    var sent = ""
    /// The files of the pages that go as pictures, in their order.
    var shots: [String] = []
    /// The PDF whose pages were read from a picture, kept so that it can be read again. Empty for any other file.
    var original = ""
    /// `sent` has all of it.
    var whole = false
    /// Its words were deleted, and the message says so.
    var gone = false
    /// The payment codes on its pages. They are never sent, see `BillDesk`.
    var codes: [String] = []
    var entry: Entry?
    var waiting: Waiting?
    @Relationship(deleteRule: .cascade, inverse: \Meaning.file) var meanings: [Meaning] = []

    init(order: Int, name: String, text: FileText) { self.order = order; self.name = name; status = text.status; words = text.data }
    var text: FileText? { gone ? nil : FileText(words) }
}

nonisolated extension Array where Element == Attached {
    var inOrder: [Attached] { sorted { $0.order < $1.order } }
}

extension Entry {
    /// The words pasted into this message, never a whole attached file.
    var pastedWords: String {
        guard role == .user else { return "" }
        return files.filter { !$0.gone && ($0.text?.pasted ?? false) }.compactMap(\.text).map { $0.parts.joined(separator: "\n") }.joined(separator: "\n")
    }
    /// What the person wrote and pasted into this message.
    var personWords: String { [text, pastedWords].filter { !$0.isBlank }.joined(separator: "\n") }
}

extension Chat {
    /// Every file that can still be read, the newest last.
    var files: [Attached] { ordered.flatMap(\.files).filter { !$0.gone } }
}

extension Store {
    /// The message stays and says that the file was deleted. What later turns would send of its words goes.
    func delete(_ f: Attached) {
        let candidates = privates.hashes(of: [f])
        forgetPaperIndex([f.id])
        for e in f.entry?.chat?.entries ?? [] { if let was = e.kept, let now = was.without(f.name) { e.kept = now } }
        f.gone = true; f.words = Data(); f.codes = []
        // The question says its name.
        f.meanings.forEach(context.delete)
        if let e = f.entry { forgetTalk(of: e) }
        removeMedia(f.shots + [f.original].filter { !$0.isEmpty }); f.shots = []; f.original = ""
        if !f.sent.isEmpty { f.sent = FileMessage.gone(f.name) }
        try? context.save()
        privates.prune(candidates)
    }
}
