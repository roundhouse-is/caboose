import Foundation
import SwiftData

/// One page for one matter, such as a repair. The texts of its mails are copied, so it can be read without a connection and after a mail is
/// gone. Mails and entries are kept as data inside the folder, so they always go with it.
@Model final class Folder {
    /// `offer`: on a card in a chat, and nobody has said yes yet. `removed`: deleted on its page, where it can still be undone.
    enum State: String { case offer, kept, removed }
    var id = UUID()
    var name = ""
    var stateName = State.offer.rawValue
    var created = Date.now
    /// When the mailbox was last looked at for it.
    var checked = Date.now
    /// The sentences on top as the model wrote them from the entries. Blank when the app has to write them, see `FolderState.own`.
    var said = ""
    /// How many mails are in it, so that a list does not have to read them.
    var inside = 0
    /// The number that the next mail or entry gets, and how often something changed.
    var next = 1
    var turns = 0
    @Attribute(.externalStorage) var mailData = Data()
    @Attribute(.externalStorage) var entryData = Data()

    init(name: String, at: Date) { self.name = name; created = at; checked = at }
    var state: State { get { State(rawValue: stateName) ?? .removed } set { stateName = newValue.rawValue } }

    /// The newest first.
    var mails: [FolderMail] {
        get { ((try? JSONDecoder().decode([FolderMail].self, from: mailData)) ?? []).sorted { ($0.at, $0.id) > ($1.at, $1.id) } }
        set { mailData = (try? JSONEncoder().encode(newValue)) ?? mailData; inside = newValue.count { $0.place == .inside }; turns += 1 }
    }
    var entries: [FolderEntry] {
        get { (try? JSONDecoder().decode([FolderEntry].self, from: entryData)) ?? [] }
        set { entryData = (try? JSONEncoder().encode(newValue)) ?? entryData; turns += 1 }
    }
    func number() -> Int { defer { next += 1 }; return next }
}

/// A copy of one mail.
nonisolated struct FolderMail: Codable, Identifiable, Equatable, Sendable {
    /// Whether it belongs. `waits` is for the person, and `why` says the reason.
    enum Place: String, Codable { case inside = "in", waits, out }
    enum Why: String, Codable { case failed, sender, number, two, unsure }
    enum Fits: String, Codable { case yes, no, unsure }
    var id = 0
    /// Where it is: the number of the mailbox and its own in all mail.
    var box = 0, uid = 0
    var messageId = ""
    /// The Message-IDs that it answers.
    var refs: [String] = []
    var sender = "", name = "", subject = "", at = Date.distantPast, text = ""
    /// Of its links. No link is ever followed.
    var hosts: [String] = []
    /// The person wrote it.
    var own = false
    var newsletter = false
    /// The provider says that the sender is not who the mail names.
    var failed = false
    /// What the model said. Nil when it was not asked.
    var fits: Fits?
    /// The case or order number it is about. It stands in the mail.
    var number = ""
    var place = Place.waits, why: Why?
    /// The person decided `place`, so no rule changes it.
    var byPerson = false
    /// Its entries were made.
    var read = false
}

/// One thing that is known, with the sentence it comes from. Everything on the page is drawn from these. `at` is the time of its mail, which
/// alone decides what is newer.
nonisolated struct FolderEntry: Codable, Identifiable, Hashable, Sendable {
    enum Kind: String, Codable { case event, deadline, appointment, step, number, person, money }
    /// `compare` when it does not agree with its sentence, `new` when a stranger could have asked for it.
    enum Doubt: String, Codable { case compare, new }
    var id = 0
    var kind: Kind, label = "", words = ""
    /// A day or time as 2027-01-11 or 2027-01-11T10:30, an amount as 89.00 EUR, or the number or name itself.
    var value = ""
    /// Of a step: the person has to do it, and not the others.
    var yours = false
    /// The last day of a step.
    var due = ""
    var quote: String
    /// The id of its mail, below 0 for what came from a letter.
    var mail: Int
    /// The card of that letter in a chat.
    var letter: UUID?
    var at: Date
    var doubt: Doubt?
    /// The person looked at a doubtful one and said that it is right.
    var confirmed = false
    /// The entry that holds in place of this one.
    var replaced: Int?

    /// The page and the sentences may rest on it.
    var sure: Bool { doubt == nil || confirmed }
    var current: Bool { sure && replaced == nil }
}

extension Store {
    func folder(_ id: UUID) -> Folder? { try? context.fetch(FetchDescriptor<Folder>(predicate: #Predicate { $0.id == id })).first }
    /// The folders that somebody has said yes to, the newest first.
    var folders: [Folder] {
        let kept = Folder.State.kept.rawValue
        return (try? context.fetch(FetchDescriptor<Folder>(predicate: #Predicate { $0.stateName == kept }, sortBy: [SortDescriptor(\.created, order: .reverse)]))) ?? []
    }
    /// Takes away what was deleted before the app ended, and cards of the day before that nobody said yes to.
    func sweepFolders(_ now: Date = .now) {
        let kept = Folder.State.kept.rawValue
        for f in (try? context.fetch(FetchDescriptor<Folder>(predicate: #Predicate { $0.stateName != kept }))) ?? [] where f.state == .removed || now.timeIntervalSince(f.created) > 86_400 { context.delete(f) }
        try? context.save()
    }
}
