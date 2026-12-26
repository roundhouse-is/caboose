import Foundation

/// The card of the mails that `email_search` found, and the way from a row of it back to the mail.
enum MailFound {
    /// `hits` with the id that the mail tools know each by. Nil when there is none.
    static func card(_ hits: [(id: String, mail: Mail)], zone: TimeZone = .current, now: Date = .now) -> FactCard? {
        guard !hits.isEmpty else { return nil }
        var c = FactCard(FactCard.mails, at: now)
        c.more = max(0, hits.count - FactCards.most)
        c.rows = hits.prefix(FactCards.most).map { id, m in
            let who = MailText.header(m.name), subject = MailText.header(m.subject)
            return FactRow(subject.isBlank ? "No subject" : subject, sub: who.isBlank ? m.from : who, start: m.date.map { Day($0, zone).iso } ?? "", kind: "mail", ref: id)
        }
        return c
    }

    /// True when the mailbox of `ref` is on this iPhone and may be read. After a restore on another one it may not be.
    static func here(_ ref: String, _ boxes: [Mailbox]) -> Bool { (try? MailId(ref)).map { id in boxes.contains { $0.id == id.box && $0.read } } ?? false }
}
