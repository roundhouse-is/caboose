import Foundation

/// A mail that the person added to a message. It rides as a file does, see `FileMessage`, with its own files after it. So what is sent is stored
/// with the message and never changes, and what does not fit is read with `document_read`. The cases for both phones are in `mail-pick.json`.
nonisolated enum ChatMail {
    static let from = "Mail from ", came = "With the mail. ", file = "File with it: "
    static let long = "Long. The start goes along, the rest when the answer needs it."
    static let leftOut = "The user left it out."
    /// Cards that stand one by one. More become a single one.
    static let cards = 3

    static func isMail(_ status: String) -> Bool { status.hasPrefix(from) }
    static func isWith(_ status: String) -> Bool { status.hasPrefix(came) }

    static func subject(_ m: Mail) -> String { let s = MailText.header(m.subject); return s.isBlank ? "No subject" : s }
    /// The mail as the model gets it. `id` is what the mail tools know it by. `files` go along and `left` stay behind, each with why. The mails
    /// before it come last, so they are the first to be cut.
    static func text(_ m: Mail, id: String, files: [String], left: [(String, String)], _ zone: TimeZone) -> FileText {
        let name = MailText.header(m.name), split = MailBody.split(MailText.clean(m.parsed.text)), f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = zone; f.dateFormat = "EEE d MMM yyyy, HH:mm"
        var front = ["From: " + (name.isBlank ? m.from : "\(name) <\(m.from)>")]
        if !m.to.isBlank { front.append("To: \(MailText.header(m.to))") }
        if let d = m.date { front.append("Date: \(f.string(from: d))") }
        front += ["Subject: \(subject(m))", "Id: \(id)"] + files.map { file + $0 } + left.map { "Not with this message: \($0.0). \($0.1)" }
        var t = FileText(lines: front.joined(separator: "\n") + "\n\n" + (split.own.isBlank ? "(no text)" : split.own) + (split.quoted.isBlank ? "" : "\n\nEarlier mails in it:\n\(split.quoted)"))
        t.mail = .mail
        return t
    }
    static func id(_ t: FileText) -> String? { t.parts.first?.split(separator: "\n").first { $0.hasPrefix("Id: ") }.map { String($0.dropFirst(4)) } }
    /// A page of `t` as a person reads it: without the number that the mail tools know a mail by, and speaking to them.
    static func shown(_ t: FileText, _ page: Int) -> String {
        let p = t.parts[page]
        guard t.mail == .mail, page == 0 else { return p }
        let end = p.range(of: "\n\n")?.lowerBound ?? p.endIndex
        return p[..<end].split(separator: "\n").filter { !$0.hasPrefix("Id: ") }.map { $0.replacing(leftOut, with: "You left it out.") }.joined(separator: "\n") + p[end...]
    }
    /// The names of the files that the text of a mail says go with it, also of pictures, which are no files of their own.
    static func named(_ t: FileText?) -> [String] { (t?.parts.first ?? "").components(separatedBy: "\n\n")[0].split(separator: "\n").filter { $0.hasPrefix(file) }.map { String($0.dropFirst(file.count)) } }

    /// One mail of a message with what came with it, for a card. `at` is its place among the files.
    struct Card: Equatable, Identifiable { let at: Int, subject: String, sender: String; var files: [String]; let long: Bool; var id: Int { at } }
    /// The mails among the files of a message, given as name, state and whether all of it goes along.
    static func cards(_ all: [(name: String, status: String, whole: Bool)]) -> [Card] {
        all.indices.filter { isMail(all[$0].status) }.map { i in
            Card(at: i, subject: all[i].name, sender: String(all[i].status.dropFirst(from.count)), files: all[(i + 1)...].prefix { isWith($0.status) }.map(\.name), long: !all[i].whole)
        }
    }
    /// What stands on a card of the files with a mail.
    static func with(_ files: [String]) -> String {
        switch files.count { case 0: ""; case 1: "With \(files[0])"; case 2: "With \(files[0]) and \(files[1])"; default: "With \(files[0]) and \(files.count - 1) more files" }
    }
    static func many(_ cards: [Card]) -> (title: String, who: String) {
        let files = cards.reduce(0) { $0 + $1.files.count }, who = cards.map(\.sender).reduce(into: [String]()) { if !$0.contains($1) { $0.append($1) } }
        return ("\(cards.count) mails" + (files == 0 ? "" : files == 1 ? ", 1 file" : ", \(files) files"),
                who.count < 2 ? who.first ?? "" : who.count == 2 ? "\(who[0]) and \(who[1])" : "\(who[0]), \(who[1]) and \(who.count - 2) more")
    }
    /// True when the mailbox was searched for this answer and no search found a mail.
    static func nothingFound(_ steps: [Step]) -> Bool {
        let l = steps.filter { $0.tool == "email_search" && $0.state == .done }
        return !l.isEmpty && l.allSatisfy { $0.result.contains("No messages found.") }
    }
}
