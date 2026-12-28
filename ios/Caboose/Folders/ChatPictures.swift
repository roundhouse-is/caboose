import Foundation
import SwiftData

/// The pictures that the person sent into a chat, for the folder that the chat is about. A picture has no name there, so a model that wants to put
/// "boarding pass" into a folder means the one that was just sent. The Android app does the same.
enum ChatPictures {
    /// The name that a call and the tail use for them.
    nonisolated static let name = "picture"
    /// What the newest message gets beside the card of a folder when it came with a picture.
    nonisolated static let tail = "\n\n[A picture came with this message. When it belongs to the matter of a folder above, such as a ticket, a boarding pass or a letter, first put it in there: call \(MailTools.folder) with action add and paper \"\(name)\". Only then say that the folder has it.]"
    private nonisolated static let back = 3
    private nonisolated static let generic: Set<String> = ["photo", "picture", "image", "receipt", "the photo", "the picture", "the image", "foto", "bild"]
    private nonisolated static let file = Finder(#"(?i)\.(?!jpe?g$|png$|webp$|heic$|gif$)[a-z][a-z0-9]{1,4}$"#)

    /// The messages of the person with a picture, oldest first. A message with several is an entry of the kind `photo` for each but the last.
    private static func messages(_ entries: [Entry]) -> [[Entry]] {
        var out: [[Entry]] = [], group: [Entry] = []
        for e in entries where e.role == .user { group.append(e); if e.kind != .photo { out.append(group); group = [] } }
        return out.map { $0.filter { $0.file != nil && !$0.gone } }
    }
    /// Those of the newest message of the person.
    static func newest(_ entries: [Entry]) -> [Entry] { messages(entries).last ?? [] }
    /// Those that a call for a paper called `name` can mean: of one of the last messages of the person, and none when `name` is that of a document.
    static func meant(_ name: String, _ entries: [Entry]) -> [Entry] {
        file.hit(name.trimmingCharacters(in: .whitespaces)) ? [] : messages(entries).suffix(back).last { !$0.isEmpty } ?? []
    }
    /// The title of the paper, blank for the one that its folder gives it.
    nonisolated static func title(_ name: String) -> String { let t = name.trimmingCharacters(in: .whitespaces); return generic.contains(t.lowercased()) ? "" : t }

    /// The pictures of the message that the card of `f` answered, for when the person keeps it.
    static func offered(_ store: Store, _ f: Folder) -> [Entry] {
        let kind = Entry.Kind.folder.rawValue
        let cards = (try? store.context.fetch(FetchDescriptor<Entry>(predicate: #Predicate { $0.kindName == kind }, sortBy: [SortDescriptor(\.created)]))) ?? []
        guard let card = cards.last(where: { FolderSlip($0.text)?.folder == f.id }), let chat = card.chat else { return [] }
        return newest(chat.entries.filter { $0.order < card.order }.sorted { $0.order < $1.order })
    }
}
