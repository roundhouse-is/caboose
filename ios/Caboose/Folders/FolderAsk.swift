import Foundation

/// One folder with all it holds, for a question about it.
struct FolderWhole {
    let folder: Folder, state: FolderState
    init(_ f: Folder, zone: TimeZone = .current) { folder = f; state = FolderState(f.mails, f.entries, zone: zone) }
    /// What a chat calls it when the name is not enough.
    var id: String { "f\(folder.code)" }
}

/// What a chat gets to read of the folders. Only what is on the page is in it, with the mail that each entry comes from. The words of mails are
/// in the same fence as in the mail tools, and what the app says about them stands outside of it. The words are those of the Android app.
enum FolderAsk {
    private static let listed = 40, mails = 5, lines = 4

    private static func plain(_ s: String) -> String { s.filter { $0.isLetter || $0.isNumber }.lowercased() }

    /// The folders that `name` stands for: by the id, by the whole name, or by a number that is in them. Nothing is guessed from a part of a
    /// name: then it is nobody, and the model gets the real names to choose from.
    static func pick(_ name: String, _ all: [FolderWhole]) -> [FolderWhole] {
        let key = name.trimmingCharacters(in: .whitespacesAndNewlines)
        if key.isEmpty { return [] }
        if let one = all.first(where: { $0.id == key.lowercased() }) { return [one] }
        let same = all.filter { $0.folder.shown.lowercased() == key.lowercased() || $0.folder.name.lowercased() == key.lowercased() }
        if !same.isEmpty { return same }
        let number = plain(key)
        guard number.count >= 4, number.contains(where: \.isNumber) else { return [] }
        return all.filter { w in !w.folder.isHealth && (w.state.numbers.contains { $0.kind == .number && $0.sure && plain($0.value) == number } || w.state.inside.contains { plain($0.number) == number }) }
    }

    private static func on(_ d: Date, _ w: FolderWhole) -> String { w.state.day(d).long }
    static func fence(_ id: String, from: String, _ subject: String, _ body: String, date: String = "") -> String { MailText.wrap(id: id, from: from, subject: subject, date: date, body: body) }

    /// The names of `l`, for the model to choose from or to ask the person about.
    static func names(_ l: [FolderWhole]) -> String {
        let rows = l.prefix(listed).map { w -> String in
            let numbers = w.state.numbers.filter { $0.kind == .number && $0.sure }.prefix(3).map { MailText.header($0.value) }.joined(separator: ", ")
            var out = "\(w.id): \(MailText.header(w.folder.shown))"
            if w.folder.state == .closed { out += " (closed)" }
            if w.state.inside.contains(where: { !$0.own }) { out += ", with \(MailText.header(w.state.they))" }
            return out + (numbers.isEmpty ? "" : ", \(numbers)")
        }
        return fence("folders", from: "The user's folders", "Their names", rows.joined(separator: "\n") + (l.count > listed ? "\nand \(l.count - listed) more" : ""))
    }

    static func source(_ w: FolderWhole, _ e: FolderEntry) -> String {
        if e.added { return "the user added this on \(on(e.at, w))" }
        if e.said { return "the user said it on \(on(e.at, w))" }
        if e.posted { return "letter on paper, \(on(e.at, w))" }
        let m = w.state.mail(e), from = m.map { $0.name.isBlank ? $0.sender : $0.name } ?? "an unknown sender"
        if let m, m.isPaper { return "paper \"\(MailText.header(m.subject))\" " + (m.added ? "that the user put in on " : "that came with a mail from \(MailText.header(from)), ") + on(m.at, w) }
        let subject = m.flatMap { $0.subject.isBlank ? nil : ", \"\(MailText.header($0.subject))\"" } ?? ""
        return (m?.own == true ? "mail the user wrote on " : "mail from \(MailText.header(from)), ") + on(e.at, w) + subject
    }
    private static func kind(_ e: FolderEntry) -> String {
        switch e.kind {
        case .step: e.yours ? "step, the user" : "step, the others"
        case .deadline: "promised"
        case .person: "contact"
        case .number where !e.label.isEmpty: "number (\(e.label))"
        default: e.kind.rawValue
        }
    }
    static func line(_ w: FolderWhole, _ e: FolderEntry, quotes: Bool) -> String {
        let value = FolderState.shown(e)
        var out = "- \(kind(e)): \(MailText.header(e.words))"
        if !value.isEmpty { out += (e.words.isEmpty ? "" : ": ") + MailText.header(value) }
        if let d = FolderCheck.date(e.due) { out += ", by \(d.full)" }
        out += " [\(source(w, e))] [e\(e.id)]"
        if e.mine, !e.said || !(e.was ?? "").isEmpty { out += " CORRECTED BY THE USER" }
        if e.kind != .step, let old = w.state.before(e) { out += " Before: \(MailText.header(FolderState.shown(old)))." }
        if !e.sure {
            let mark = switch e.doubt {
            case .new: " NOT CHECKED: anybody can ask for this in a mail."
            case .asks: " UNDECIDED: it speaks against what the user said, and they have not decided."
            default: " NOT CONFIRMED: it does not agree with its sentence in the mail."
            }
            out += mark
        }
        if quotes, e.kind != .person { out += " Sentence: \"\(MailText.header(e.quote))\"" }
        return out
    }

    /// Lines of the copied mails that have one of `words`, newest mail first. A line that talks to an assistant is left out.
    static func found(_ w: FolderWhole, _ words: [String], room: Int) -> String {
        let said = words.map { $0.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() }.filter { $0.count > 1 }
        // Short words stand in every line.
        let long = said.filter { $0.count > 3 || $0.contains(where: \.isNumber) }, want = long.isEmpty ? said : long
        guard !want.isEmpty else { return "" }
        var out: [String] = [], left = room
        for m in (w.state.inside + w.state.papers).sorted(by: { $0.at > $1.at }) {
            let hits = FolderRead.fresh(m.text).components(separatedBy: "\n").filter { l in !l.isBlank && want.contains { l.lowercased().contains($0) } && !MailText.suspicious(l) }
            guard !hits.isEmpty else { continue }
            let body = hits.prefix(lines).map { String($0.trimmingCharacters(in: .whitespaces).prefix(400)) }.joined(separator: "\n")
            let s = fence("\(w.id)-\(m.id)", from: m.added ? "a paper of the user" : m.own ? "the user" : "\(m.name) <\(m.sender)>".trimmingCharacters(in: .whitespaces), m.isPaper ? "Paper \(m.subject)" : m.subject, body, date: on(m.at, w))
            if s.count > left || out.count == mails { break }
            out.append(s); left -= s.count + 1
        }
        return out.joined(separator: "\n")
    }

    /// Where it stands, and the next step.
    static func top(_ w: FolderWhole) -> [String] {
        let s = w.state
        var top: [String] = []
        if s.timeline.contains(where: \.current) { top.append("Where it stands: " + MailText.header(FolderBill.line(boxes: w.folder.boxIds, said: w.folder.said, s, today: Day(.now, s.zone)) ?? (w.folder.said.isBlank ? s.own() : w.folder.said))) }
        if let n = s.next {
            let by = n.by.map { ", by \($0.full)" } ?? "", from = n.entry.map { " [\(source(w, $0))]" } ?? ""
            top.append("Whose turn: the \(n.yours ? "user's" : "others'"). \(MailText.header(n.words))\(by), since \(n.since.full)\(from)")
        }
        return top
    }
    private static let cut = "\n[Older entries are left out]"
    /// What the folder holds, in at most `room` characters. The newest and what holds now come first, so a small window loses the oldest.
    static func page(_ w: FolderWhole, room: Int) -> String {
        let s = w.state, top = Self.top(w)
        let list = s.numbers + s.asks + s.timeline.filter { $0.replaced == nil || !$0.sure }
        let old = s.timeline.filter { $0.replaced != nil && $0.sure && $0.kind != .step && s.changed($0) != nil }
        let mailLines = (s.inside + s.papers).sorted { $0.at < $1.at }.map { "m\($0.id): \(MailText.header($0.subject))" }
        func body(_ l: some Sequence<String>, _ o: [String] = []) -> String {
            let l = Array(l), ms = mailLines.isEmpty ? [] : ["Mails: " + mailLines.joined(separator: "; ")]
            return (top + (l.isEmpty ? [] : ["Entries:"]) + l + (o.isEmpty ? [] : ["No longer so:"]) + o + ms).joined(separator: "\n")
        }
        func fenced(_ b: String) -> String { fence(w.id, from: "The folder of the user, made from mails", w.folder.shown, b) }
        let frame = fenced("").count
        func fits(_ b: String) -> Bool { b.count + frame <= room }
        let whole = body(list.map { line(w, $0, quotes: true) }, old.map { line(w, $0, quotes: false) })
        // What the papers say is among the entries. Their names are for a question about a paper itself.
        let papers = s.papers.sorted { $0.at > $1.at }, named = papers.isEmpty ? "" : "\nPapers: " + papers.prefix(listed).map { "\(MailText.header($0.subject)), \(on($0.at, w))" }.joined(separator: "; ") + (papers.count > listed ? " and \(papers.count - listed) more" : "")
        if fits(whole + named) { return fenced(whole + named) }
        if fits(whole) { return fenced(whole) }
        let bare = list.map { line(w, $0, quotes: false) }
        if case let b = body(bare), fits(b) { return fenced(b) }
        var n = bare.count
        while n > 0, !fits(body(bare.prefix(n)) + cut) { n -= 1 }
        return fenced(body(bare.prefix(n)) + cut)
    }

    /// What the app knows about the folder besides its entries. `news`: how the look for new mails just now went.
    static func about(_ w: FolderWhole, news: String, checked: String) -> String {
        let n = w.state.waiting.count
        return [
            w.folder.state == .closed ? "The folder is closed, so it looks for no new mails." : "", w.folder.checked.timeIntervalSince1970 > 0 ? "\(checked)." : "", news,
            n == 0 ? "" : n == 1 ? "1 mail waits until the user says whether it belongs. It is not in here." : "\(n) mails wait until the user says whether they belong. They are not in here.",
        ].filter { !$0.isEmpty }.joined(separator: " ")
    }
}
