import Foundation

/// What a step under an answer shows of a result. The model reads the result whole, between the marks that tell it the text is data and with
/// their notices. A person sees neither: a mail is who sent it and its subject, and other text is shown without its marks. The rules and their
/// tests are those of the Android app.
nonisolated enum StepText {
    /// Mails a search lists: with its first line, as many lines as a folded step shows on Android.
    static let mails = 2
    private static let name = 40, subject = 60
    /// The tools whose fences hold mails. In the others, such as a folder, a fence holds what the app made from mail.
    private static let messages: Set = [MailTools.search, MailTools.read]

    /// `result` of `tool` as the screen shows it. Doing it twice gives the same.
    static func shown(_ tool: String, _ result: String) -> String {
        tool == MoreTools.name ? "" : older(tool, ContactsText.shown(CalendarText.shown(PastChats.unfenced(FileMessage.unfenced(mail(tool, result))))))
    }

    /// Lines of the calendar that were for the model alone before they carried the mark. A step saved then shows none of them either.
    private static let beforeMark = ["Without a place: ", "The user sees the event on a card"]
    private static func older(_ tool: String, _ s: String) -> String {
        guard tool.hasPrefix("calendar"), beforeMark.contains(where: { s.contains($0) }) else { return s }
        return s.split(separator: "\n", omittingEmptySubsequences: false).filter { l in !beforeMark.contains { l.hasPrefix($0) } }.joined(separator: "\n").trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// Only the mail. It is done when the step is made, because a step keeps only the start of a result and the senders come later.
    static func mail(_ tool: String, _ result: String) -> String {
        let result = WebText.unfenced(result), parts = MailText.fences(result), lines = messages.contains(tool)
        if parts.count == 1 && !lines { return personal(result) }
        var out = "", n = 0
        for (before, f) in parts {
            let before = unnoted(before)
            guard let f else { out += before; continue }
            if !lines { out += before + f.body.trimmingCharacters(in: .whitespacesAndNewlines); continue }
            // Cut off before its headers: a step saved before this way kept only the start of a result.
            if f.from.isBlank && f.subject.isBlank { continue }
            if n < mails { out += before + line(f) }
            n += 1
        }
        return out.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// "Ann Lee: Lunch on Friday". The name of the sender, or the address when there is none.
    static func line(_ f: MailText.Fenced) -> String {
        let before = f.from.split(separator: "<", maxSplits: 1, omittingEmptySubsequences: false).first.map(String.init) ?? ""
        var who = before.trimmingCharacters(in: .whitespaces).trimmingCharacters(in: CharacterSet(charactersIn: "\"")).trimmingCharacters(in: .whitespaces)
        if who.isEmpty, let at = f.from.firstIndex(of: "<") { who = String(f.from[f.from.index(after: at)...].prefix { $0 != ">" }).trimmingCharacters(in: .whitespaces) }
        return short(who.isEmpty ? "Unknown sender" : who, name) + ": " + short(f.subject.isBlank ? "No subject" : f.subject, subject)
    }

    /// What a step says, in place of the notice for the model, when a mail in it asks the assistant to act.
    static let warns = "A mail here tells the assistant what to do. Caboose treated it as text only."
    private static func unnoted(_ s: String) -> String { personal(s.replacingOccurrences(of: MailText.actsSome + "\n", with: warns + "\n").replacingOccurrences(of: MailText.actsOne + "\n", with: warns + "\n")) }

    /// A line of a result that starts with this tells the model what to do next, such as asking the user which folder is meant. A step on the
    /// screen leaves the line out, so a person reads what happened and never an instruction to the model. Mail text inside a fence keeps its lines.
    static let modelMark = "For the assistant: "
    /// `s` as a line of a result for the model only.
    static func forModel(_ s: String) -> String { "\n" + modelMark + s }
    /// All of `text`, when every line of it is for the model only, as the answer of the tool kit is. A line that has the mark stays as it is.
    static func forModelAll(_ text: String) -> String {
        text.split(separator: "\n", omittingEmptySubsequences: false).map { $0.allSatisfy(\.isWhitespace) || $0.hasPrefix(modelMark) ? String($0) : modelMark + String($0) }.joined(separator: "\n")
    }
    private static func personal(_ s: String) -> String {
        s.contains(modelMark) ? s.split(separator: "\n", omittingEmptySubsequences: false).filter { !$0.hasPrefix(modelMark) }.joined(separator: "\n") : s
    }
    /// `shown` split into whether it starts with `warns`, and the rest.
    static func warned(_ shown: String) -> (Bool, String) {
        shown.hasPrefix(warns) ? (true, String(shown.dropFirst(warns.count)).trimmingCharacters(in: .whitespacesAndNewlines)) : (false, shown)
    }

    private static func short(_ s: String, _ most: Int) -> String { s.count <= most ? s : String(s.prefix(most - 1)).trimmingCharacters(in: .whitespaces) + "…" }
}
