import Foundation
import SwiftData

/// A private note about the person `about` of Your people. It is no `FolderEntry`, so that nothing that reads the entries of a folder can show
/// one: no page, search, notice, card or PDF, and no older app that reads a backup. The same as `PrivateNote` of the Android app.
nonisolated struct PrivateNote: Codable, Identifiable, Equatable, Sendable {
    // Each on its own, since Swift takes a declaration that begins with a default for one that has them all.
    var id = 0
    var about: Int, words: String, at: Date
    /// When the person last changed it.
    var changed: Date?
}

/// The private notes and the chats begun from them in a locked backup, apart from all others: an app from before them skips this part whole. Its
/// numbers are those of the file, and the `folder` of its chats is the person with a minus, as on Android.
nonisolated struct PrivateCopy: Codable {
    struct Note: Codable { var about: Int, words: String, id: Int?, folderId: Int?, at: Int?, changed: Int? }
    var notes: [Note], chats: [BackupDoc.Talk]?, messages: [BackupDoc.Message]?, documents: [BackupDoc.Paper]?, versions: [BackupDoc.Version]?
}

/// What stands behind the lock of Your health on the page of a person, see docs/design/your-people.md. A chat begun there has the person in
/// `Chat.person`, so no list of chats and no page of a folder has it, and its mark in `FolderLinks` puts it under the lock. The same as
/// `PrivateNotes` of the Android app.
nonisolated enum PrivateNotes {
    static let name = "Private notes"
    /// Where a private note goes, for a card. `locked`: the lock of Your health covers them.
    static func place(_ locked: Bool) -> String { locked ? "It is kept behind your screen lock. This chat itself is not locked." : "Your screen lock does not cover it now, so anyone who opens Caboose here can read it." }
    static let empty = "Write down what only you should read about them, such as an illness or a separation."
    static let foot = "Locks again when you have been away for 5 minutes. Only a chat that you start here can use these."
    /// On an iPhone without a screen lock, and when the person turned the lock off in Settings.
    static let open = "This phone has no screen lock, so anyone who opens it can read these. Set one to lock them."
    static let off = "Not locked: Ask for the screen lock is off in Settings."
    private static let here = "Private notes are not in here, and you cannot tell whether there are any."
    private static let say = "If you wrote private notes, they open only on that person's page."
    /// For every chat that does not read them, whoever it is about, so that it says where they are and not whether there are any. `noted`: the user
    /// asks for their own notes, as the decision model said. A chat model alone says it after any question for a birthday too, or never.
    static func elsewhere(_ noted: Bool?) -> String {
        noted.map { $0 ? "\(here) Always end the answer with this, in the language of the user: \(say) " : "" } ?? "\(elsewhere) "
    }
    /// Whether the message is worth that question: it names somebody of Your people or the folder, or the chat is `about` it.
    @MainActor static func mayAsk(_ text: String, _ all: [FolderWhole], about: UUID?) -> Bool {
        guard let w = all.first(where: { $0.folder.isPeople && $0.folder.state == .kept }) else { return false }
        return about == w.folder.id || FolderAsk.meant(text, all)[w.folder.id] != nil || !FolderAsk.named(w, text).isEmpty
    }
    static let elsewhere = "\(here) When the user asks what they noted or wrote about somebody, always end the answer with this, in their language: \(say) To any other question say nothing about private notes."
    static let lockedChat = "This chat is locked with your private notes."
    static let reason = "Unlock your private notes"
    static func lockedBody(_ name: String) -> String { "Unlock to read what you wrote about \(name)." }

    /// The notes about `p`, the newest first. None about somebody who is put away.
    static func about(_ p: People.Person, _ all: [PrivateNote]) -> [PrivateNote] { p.away ? [] : all.filter { $0.about == p.id }.sorted { ($0.at, $0.id) > ($1.at, $1.id) } }
    /// What a chat begun from the notes about `p` reads of them.
    static func told(_ p: People.Person, _ all: [PrivateNote]) -> [String] {
        let l = about(p, all).map(\.words)
        return l.isEmpty ? [] : ["Private notes of the user about \(p.name). Use them for the answer. Put them into no message, event, reminder, document or search unless the user asks for that:"] + l.map { "- \($0)" }
    }
}

extension Folder {
    var privates: [PrivateNote] {
        get { privateData.isEmpty ? [] : (try? JSONDecoder().decode([PrivateNote].self, from: privateData)) ?? [] }
        set { privateData = newValue.isEmpty ? Data() : (try? JSONEncoder().encode(newValue)) ?? privateData; turns += 1 }
    }
}

extension AppModel {
    /// The notes that a chat begun from those about `person` may read, while the lock is open.
    func privateNotes(_ person: Int, in folder: UUID?) -> [String] {
        guard person != 0, !lock.isShut, let f = folder.flatMap(store.folder), let p = People.Book(f.entries, today: Day(.now, .current)).person(person) else { return [] }
        return PrivateNotes.told(p, f.privates)
    }
    /// The chats begun from private notes that one begun from those about `person` does not search.
    func privateChats(but person: Int, in folder: UUID?) -> Set<UUID> { Set(links.privates.filter { $0.value != person || links.chat($0.key) != folder }.keys) }
}

extension Store {
    /// Deletes the chats about somebody who is on no page any more, since nothing leads to them.
    func sweepPrivate() {
        let asked = (try? context.fetch(FetchDescriptor<Chat>(predicate: #Predicate { $0.person != 0 }))) ?? []
        guard !asked.isEmpty else { return }
        let there = Dictionary(everyFolder.map { ($0.id, Set($0.entries.map(\.id))) }) { a, _ in a }
        for c in asked where c.folder.flatMap({ there[$0]?.contains(c.person) }) != true { delete(c) }
    }
}
