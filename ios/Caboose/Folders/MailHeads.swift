import Foundation
import SwiftData

// What the look of Your bills keeps between its steps. It goes with its folder, and is in no backup: the span is looked at again after a restore.
// The same as `MailHeads` of the Android app.

/// How far the look over a mailbox came for Your bills. `doneAt` is the look that finished the span, nil when none did yet, and `open` says that a look began since and did not get to its end.
@Model final class MailBoxSpan {
    var folderId = UUID()
    var boxId = 0
    var uidValidity = 0
    var doneAt: Date?
    var open = true
    /// Headers that a look still had to fetch when it stopped.
    var left = 0
    /// How often the mailbox numbered its mails anew since a look finished the span.
    var moved = 0
    init(_ folderId: UUID, _ boxId: Int) { self.folderId = folderId; self.boxId = boxId }
    var finished: Bool { doneAt != nil && !open }
}

/// The head of one mail of the span. `listed` says it came with a list header, a fact for the model and no reason to leave it out. `done` when it
/// was judged, or has nothing to judge. Its words go then. `asked` when the model saw its subject among those of its sender.
@Model final class MailHead {
    var folderId = UUID()
    var boxId = 0
    var uid = 0
    var sender = ""
    var name = ""
    var subject = ""
    var at = Date.distantPast
    var listed = false
    var done = false
    var asked = false
    init(_ folderId: UUID, _ boxId: Int, _ uid: Int, sender: String, name: String, subject: String, at: Date, listed: Bool = false) {
        self.folderId = folderId; self.boxId = boxId; self.uid = uid
        self.sender = sender; self.name = name; self.subject = subject; self.at = at; self.listed = listed
    }
    /// True while the mail is to be judged, when `chance` is what was said of its sender. A no about the sender counts only for the mails whose subject the model saw.
    func open(_ chance: Double?) -> Bool { !done && !(asked && chance.map { $0 < BillMail.senderMaybe } == true) }
    func close() { done = true; sender = ""; name = ""; subject = "" }
    /// The model saw its subject and sees nothing in it: its words are not needed any more, only from whom it is while the span is open.
    func seen() { asked = true; name = ""; subject = "" }
}

/// What the model said of a sender while the span is looked through: the `chance` that bills or payment notes come from there.
@Model final class MailSenderSaid {
    var folderId = UUID()
    var sender = ""
    var chance = 0.5
    init(_ folderId: UUID, _ sender: String, chance: Double) { self.folderId = folderId; self.sender = sender; self.chance = chance }
}

extension Store {
    func billSpans(_ id: UUID) -> [MailBoxSpan] { (try? context.fetch(FetchDescriptor<MailBoxSpan>(predicate: #Predicate { $0.folderId == id }))) ?? [] }
    func billHeads(_ id: UUID) -> [MailHead] { (try? context.fetch(FetchDescriptor<MailHead>(predicate: #Predicate { $0.folderId == id }))) ?? [] }
    func billSenders(_ id: UUID) -> [MailSenderSaid] { (try? context.fetch(FetchDescriptor<MailSenderSaid>(predicate: #Predicate { $0.folderId == id }))) ?? [] }
    func cursors(_ id: UUID) -> [MailCursor] { (try? context.fetch(FetchDescriptor<MailCursor>(predicate: #Predicate { $0.folderId == id }))) ?? [] }
    /// Deletes a folder with what a look through its mailboxes kept of it.
    func erase(_ f: Folder) {
        let id = f.id
        forgetPaperIndex([id])
        billSpans(id).forEach(context.delete); billHeads(id).forEach(context.delete); billSenders(id).forEach(context.delete); cursors(id).forEach(context.delete)
        context.delete(f)
    }
}
