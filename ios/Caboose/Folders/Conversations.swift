import Foundation

/// One conversation of a folder: `mails` oldest first. The rules are in "Mails as conversations" of docs/design/folder-many.md.
nonisolated struct Conversation: Identifiable, Equatable, Sendable {
    let mails: [FolderMail]
    /// Those that a person wrote, without the automatic replies.
    var people: [FolderMail] { mails.filter { !$0.auto } }
    var auto: Int { mails.count(where: \.auto) }
    /// The newest mail that a person wrote, or the newest of all when there is none.
    var latest: FolderMail { people.last ?? mails[mails.count - 1] }
    var at: Date { mails.map(\.at).max() ?? .distantPast }
    var subject: String { ([people.first].compactMap(\.self) + mails).lazy.map { Conversations.title($0.subject) }.first { !$0.isEmpty } ?? "" }
    var id: Int { mails[0].id }
}

/// The mails of a folder as conversations, by their own headers, as on Android. What is cleaned here is only for showing: the stored subject
/// and what the model reads stay as they came.
nonisolated enum Conversations {
    /// The marks that mail programs put before the subject of a reply or a forward, also numbered as `Re[2]:`.
    private static let mark = Finder(#"(?i)^\s*(?:(?:re|fwd?|aw|wg|sv|vs|antw|tr|rv|enc|res|r|ynt|odp|vl|vb|rif|doorst)\s*(?:\[\d+\]|\(\d+\))?\s*[:：]\s*)+"#)
    private static let space = Finder(#"\s+"#)

    /// `s` without the reply and forward marks in front. The subject as it came when nothing is left.
    static func subject(_ s: String) -> String {
        let out = space.replacing(mark.replacing(s) { _ in "" }) { _ in " " }.trimmingCharacters(in: .whitespacesAndNewlines)
        return out.isEmpty ? s.trimmingCharacters(in: .whitespacesAndNewlines) : out
    }
    /// The `subject` of `s`, blank when it is nothing but marks.
    static func title(_ s: String) -> String { let out = subject(s); return mark.replacing(out) { _ in "" }.isBlank ? "" : out }
    /// What `m` is called: its own subject, else that of the conversation it is in among `mails`. Blank when none of them has one.
    static func title(_ m: FolderMail, _ mails: [FolderMail]) -> String {
        let own = title(m.subject), ids = Set(FolderFit.ids(m))
        if !own.isEmpty { return own }
        return mails.filter { !$0.isPaper && $0.id != m.id && FolderFit.ids($0).contains(where: ids.contains) }.sorted { $0.at < $1.at }.lazy.map { title($0.subject) }.first { !$0.isEmpty } ?? ""
    }
    /// True when `s` begins with a reply or forward mark.
    static func replied(_ s: String) -> Bool { mark.hit(s) }

    /// `mails` as conversations, the newest first. Two mails are in one when they share a Message-ID through In-Reply-To or References, also
    /// the id of a parent that is not in the folder. A mail without those, whose subject has a reply mark, joins the one with its subject.
    static func of(_ mails: [FolderMail]) -> [Conversation] {
        let l = mails.sorted { ($0.at, $0.id) < ($1.at, $1.id) }
        var up = Array(l.indices)
        func root(_ i: Int) -> Int { var x = i; while up[x] != x { up[x] = up[up[x]]; x = up[x] }; return x }
        func join(_ a: Int, _ b: Int) { let x = root(a), y = root(b); if x != y { up[max(x, y)] = min(x, y) } }
        var byId: [String: Int] = [:]
        for (i, m) in l.enumerated() {
            for id in ([m.messageId] + m.refs).map({ $0.trimmingCharacters(in: .whitespaces).lowercased() }) where !id.isEmpty {
                if let j = byId[id] { join(j, i) } else { byId[id] = i }
            }
        }
        var bySubject: [String: Int] = [:]
        for (i, m) in l.enumerated() where !m.refs.isEmpty || !replied(m.subject) {
            let k = subject(m.subject).lowercased()
            if bySubject[k] == nil { bySubject[k] = root(i) }
        }
        for (i, m) in l.enumerated() where m.refs.isEmpty && replied(m.subject) {
            let k = subject(m.subject).lowercased()
            if let j = bySubject[k] { join(j, i) } else { bySubject[k] = root(i) }
        }
        return Dictionary(grouping: l.indices, by: root).values.map { Conversation(mails: $0.sorted().map { l[$0] }) }.sorted { ($0.at, $0.id) > ($1.at, $1.id) }
    }

    /// True for an answer that a program sent by itself (RFC 3834), from the headers of the mail by their lower case names.
    static func auto(_ header: (String) -> String) -> Bool {
        let a = header("auto-submitted").trimmingCharacters(in: .whitespaces).lowercased()
        return !a.isEmpty && !a.hasPrefix("no") || !header("x-autoreply").isBlank
    }
}
