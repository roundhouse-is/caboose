import Foundation

/// A mail that somebody forwarded, read by what it was before: its original sender, subject and day. The person who forwarded it is never
/// the sender of what is in it. Shop and folders both use this, the shared cases are in `forwards.json`.
nonisolated enum Forwarded {
    /// `sender` is blank when the forward holds no original part to read. `at` is the time of the original, when its Date line can be read.
    struct Read: Equatable, Sendable {
        var forwarded: Bool, sender = "", name = "", subject = "", at: Date? = nil
    }
    struct Judged: Equatable, Sendable {
        var sender: String, name: String, subject: String, at: Date
    }

    private static func re(_ p: String) -> NSRegularExpression { try! NSRegularExpression(pattern: p, options: [.caseInsensitive, .anchorsMatchLines]) }
    private static let marker = re(#"^\s*(-{2,}\s*(forwarded message|weitergeleitete nachricht|original message|urspr\S* nachricht)\s*-{2,}|begin forwarded message:?|anfang der weitergeleiteten nachricht:?|content-type:\s*message/rfc822.*)\s*$"#)
    private static let prefix = re(#"^\s*(fwd?|wg|tr)\s*:"#)
    private static let fromLine = re(#"^\s*(from|von|de)\s*:\s*(.+)$"#)
    private static let subjectLine = re(#"^\s*(subject|betreff)\s*:\s*(.+)$"#)
    private static let dateLine = re(#"^\s*(date|datum|sent|gesendet)\s*:\s*(.+)$"#)
    private static let address = re(#"([^<>]*?)\s*<([^<>\s]+@[^<>\s]+)>|([^\s<>]+@[^\s<>]+)"#)

    private static func group(_ r: NSRegularExpression, _ s: String, _ i: Int) -> String? {
        guard let m = r.firstMatch(in: s, range: NSRange(s.startIndex..., in: s)), let g = Range(m.range(at: i), in: s) else { return nil }
        return String(s[g]).trimmingCharacters(in: .whitespaces)
    }

    static func read(subject: String, text: String) -> Read {
        let at = marker.firstMatch(in: text, range: NSRange(text.startIndex..., in: text))
        guard at != nil || prefix.firstMatch(in: subject, range: NSRange(subject.startIndex..., in: subject)) != nil else { return Read(forwarded: false) }
        var head = ""
        if let at, let r = Range(at.range, in: text) { head = text[r.upperBound...].split(separator: "\n", omittingEmptySubsequences: false).prefix(14).joined(separator: "\n") }
        let from = group(fromLine, head, 2) ?? ""
        guard let a = address.firstMatch(in: from, range: NSRange(from.startIndex..., in: from)) else { return Read(forwarded: true) }
        let sender = Range(a.range(at: 2), in: from).map { String(from[$0]) } ?? Range(a.range(at: 3), in: from).map { String(from[$0]) } ?? ""
        let name = (Range(a.range(at: 1), in: from).map { String(from[$0]) } ?? "").trimmingCharacters(in: CharacterSet(charactersIn: "\" ").union(.whitespaces))
        let orig = group(subjectLine, head, 2) ?? ""
        return Read(forwarded: true, sender: sender, name: name, subject: orig.isEmpty ? subject : orig, at: time(group(dateLine, head, 2) ?? ""))
    }

    private static let shapes = ["EEE, MMM d, yyyy 'at' h:mm a", "EEE, MMM d, yyyy, h:mm a", "EEEE, d MMMM yyyy HH:mm", "EEE, d MMM yyyy HH:mm"]
    /// The time of a Date line. A line without an offset is taken as UTC.
    static func time(_ s: String) -> Date? {
        let v = s.replacing(#/\s*\(.*\)\s*$/#, with: "").replacingOccurrences(of: "\u{202f}", with: " ").trimmingCharacters(in: .whitespaces)
        if v.isEmpty { return nil }
        if let d = Mime.date(v) { return d }
        if let d = try? Date(v, strategy: .iso8601) { return d }
        for f in shapes {
            let d = DateFormatter()
            d.locale = Locale(identifier: "en_US_POSIX"); d.timeZone = .gmt; d.dateFormat = f
            if let t = d.date(from: v) { return t }
        }
        return nil
    }

    /// What a mail is judged by: the sender, name, subject and time of the original when it is a forward, else of the mail itself.
    static func judge(sender: String, name: String, subject: String, at: Date, text: String) -> Judged {
        let f = read(subject: subject, text: text)
        guard f.forwarded, !f.sender.isEmpty else { return Judged(sender: sender, name: name, subject: subject, at: at) }
        return Judged(sender: f.sender, name: f.name, subject: f.subject, at: f.at.map { $0 <= at ? $0 : at } ?? at)
    }
}
