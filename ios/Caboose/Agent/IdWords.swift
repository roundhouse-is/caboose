import Foundation

/// Ids of folders and mails are for the model, which needs them to call a tool and at times writes them into what it says. On the screen a
/// folder is its name and a mail is its subject. The cases are in `id_words.json`, which the Android app runs too.
nonisolated enum IdWords {
    private static let mailId = #"\d{1,6}-[ias]\d{1,18}"#, folderId = #"f\d{1,9}"#
    private static let shape = try! NSRegularExpression(pattern: #"\b(?:\#(mailId)|\#(folderId))\b"#)
    /// "(f17)", "(id f17)" and "(mail 1-i12345)" after a name that is already there.
    private static let aside = try! NSRegularExpression(pattern: #"\s*\(\s*(?:(?:mail|message|email|folder)\s+)?(?:id\s*:?\s*)?(\#(mailId)|\#(folderId))\s*\)"#, options: .caseInsensitive)
    /// A mail by its id, with the words that name it as one.
    private static let mail = try! NSRegularExpression(pattern: #"\b(?:(?:the\s+)?(?:mail|message|e-?mail)\s+)?(?:id\s+)?(\#(mailId))\b"#, options: .caseInsensitive)
    private static let folder = try! NSRegularExpression(pattern: #"\b(?:id\s+)?(\#(folderId))\b"#, options: .caseInsensitive)
    private static let fence = try! NSRegularExpression(pattern: #"<email_data id="([^"]+)"[^>]*>[\s\S]*?\nsubject: ([^\n]*)"#)

    /// Whether `text` may hold an id, so that names are looked up only then.
    static func any(_ text: String) -> Bool { shape.firstMatch(in: text, range: NSRange(text.startIndex..., in: text)) != nil }

    /// The subjects of the mails in tool results, by their ids.
    static func subjects(_ results: [String]) -> [String: String] {
        var out: [String: String] = [:]
        for r in results {
            for m in fence.matches(in: r, range: NSRange(r.startIndex..., in: r)) {
                let id = group(m, 1, r), subject = group(m, 2, r).trimmingCharacters(in: .whitespaces)
                if !subject.isEmpty { out[id] = subject }
            }
        }
        return out
    }

    /// `text` with ids in words. `names` gives a folder's name for "f17" and a mail's subject for "1-i12345". A folder id with no name is left
    /// alone, as it may be anything; a mail id has a shape that nothing else has, so one with no subject is "the mail". In `values` a bare mail id is
    /// its subject alone.
    static func plain(_ text: String, _ names: [String: String], values: Bool = false) -> String {
        guard any(text) else { return text }
        func known(_ id: String) -> Bool { !id.lowercased().hasPrefix("f") || names[id.lowercased()] != nil }
        var t = replace(aside, text) { m, s in known(group(m, 1, s)) ? "" : nil }
        t = replace(mail, t) { m, s in
            // In the values of a step, "Mail: 1-i12345" reads as "Mail: \"Your ticket\"".
            let all = group(m, 0, s), bare = values && all == group(m, 1, s)
            let words = names[group(m, 1, s).lowercased()].map { bare ? "\"\($0)\"" : "the mail \"\($0)\"" } ?? (bare ? "a mail" : "the mail")
            return all.first?.isUppercase == true ? words.prefix(1).uppercased() + words.dropFirst() : words
        }
        return replace(folder, t) { m, s in names[group(m, 1, s).lowercased()] }
    }

    private static func group(_ m: NSTextCheckingResult, _ i: Int, _ s: String) -> String { Range(m.range(at: i), in: s).map { String(s[$0]) } ?? "" }

    /// Each match of `r` in `s` with what `with` gives, or as it was where that is nil.
    private static func replace(_ r: NSRegularExpression, _ s: String, _ with: (NSTextCheckingResult, String) -> String?) -> String {
        var out = "", last = s.startIndex
        for m in r.matches(in: s, range: NSRange(s.startIndex..., in: s)) {
            guard let range = Range(m.range, in: s) else { continue }
            out += s[last..<range.lowerBound]
            out += with(m, s) ?? String(s[range])
            last = range.upperBound
        }
        return out + s[last...]
    }
}
