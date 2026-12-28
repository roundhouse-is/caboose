import Foundation

/// A folder as one document for somebody else, such as a lawyer, a landlord or an insurance. It says only what the page says, names the mail
/// or paper behind every line by a number, and leaves out what the person has not checked. The text is Markdown, which `DocPaper` draws.
struct FolderBook {
    enum Part: String, CaseIterable, Identifiable {
        case dates, numbers, timeline, mails
        var id: String { rawValue }
        var title: String {
            switch self { case .dates: "What is still to come"; case .numbers: "Numbers and people"; case .timeline: "Timeline"; case .mails: "The mails, word for word" }
        }
        var note: String {
            switch self { case .dates: "Days and who has to act"; case .numbers: "Case and order numbers, names and phones"; case .timeline: "What happened when, and where it says so"; case .mails: "Every mail of this folder as a text" }
        }
    }

    let name: String, said: String, state: FolderState, parts: Set<Part>, now: Date
    /// The mails and papers in the order of their numbers.
    let sources: [FolderMail]
    private let number: [Int: Int]
    /// `FolderState.unknownBills`, made once for all its lines.
    private let unknown: Set<Int>
    /// The chosen papers with their numbers, in the order of the list.
    let chosen: [(n: Int, paper: FolderMail)]

    init(_ name: String, said: String, _ state: FolderState, parts: Set<Part>, papers: Set<Int>, now: Date) {
        self.name = name; self.said = said; self.state = state; self.parts = parts; self.now = now
        sources = (state.inside + state.papers).sorted { ($0.at, $0.isPaper ? 1 : 0, $0.id) < ($1.at, $1.isPaper ? 1 : 0, $1.id) }
        let number = Dictionary(sources.enumerated().map { ($1.id, $0 + 1) }) { a, _ in a }
        self.number = number
        unknown = state.unknownBills
        chosen = sources.filter { papers.contains($0.id) }.map { (number[$0.id] ?? 0, $0) }
    }

    private var today: Day { state.day(now) }
    private func day(_ d: Date) -> String { state.day(d).long }
    private func day(_ value: String) -> String { FolderCheck.date(value).map { $0.long + (FolderCheck.time(value).map { String(format: ", %02d:%02d", $0.hour, $0.minute) } ?? "") } ?? value }
    private func source(_ e: FolderEntry) -> String {
        if e.posted { return "A letter on paper" + (e.mine ? ", corrected by hand" : "") }
        guard !e.said, let n = number[e.mail] else { return "Noted by hand on \(day(e.at))" }
        return e.mine ? "\(n), corrected by hand" : "\(n)"
    }
    private func what(_ e: FolderEntry) -> String {
        switch e.kind {
        case .money: return "\(e.words): \(FolderState.shown(e))"
        case .step: return "\(e.words) (\(FolderBill.of(e).map(BillSide.asks) == true ? "not known if the person sent it" : unknown.contains(e.id) ? "not known if paid" : e.yours ? "to do" : "the others do it")\(FolderCheck.date(e.due).map { ", by \($0.long)" } ?? ""))"
        default: return FolderCheck.date(e.value) != nil ? "\(e.words): \(day(e.value))" : e.words
        }
    }
    /// What is ahead, soonest first: the day, what, and where it says so.
    private func ahead() -> [[String]] {
        var l = state.timeline.filter { $0.sure && $0.current && $0.kind != .step }.compactMap { e in FolderCheck.date(e.value).flatMap { $0 >= today ? (e.value, e.words, source(e)) : nil } }
        if let n = state.next, let e = n.entry, e.sure { l.append((n.by?.iso ?? "", (n.yours ? "To do: " : "The others: ") + n.words, source(e))) }
        return l.sorted { ($0.0.isEmpty ? "9999" : $0.0) < ($1.0.isEmpty ? "9999" : $1.0) }.map { [$0.0.isEmpty ? "Open" : day($0.0), $0.1, $0.2] }
    }
    private func from(_ m: FolderMail) -> String {
        if !m.isPaper { return "Mail \(m.own ? "to \(state.they)" : "from \(m.name.isBlank ? Providers.domain(m.sender) : m.name)"), \(day(m.at)): \(m.subject)" }
        if let p = m.part, let n = number[p] { return "Paper: \(m.subject), came with mail \(n)" }
        return "Paper: \(m.subject), added \(day(m.at))"
    }

    var text: String {
        var out: [String] = []
        let mails = state.inside.count, papers = state.papers.count
        out.append("*Put together with Caboose on \(today.long) from \(mails == 1 ? "1 mail" : "\(mails) mails")\(papers == 0 ? "" : papers == 1 ? " and 1 paper" : " and \(papers) papers"). The sentences are short versions and can be wrong, and \"you\" in them is the person who keeps the folder. What counts are the mails and papers themselves. The numbers under Source lead to the list at the end.*")
        out.append("## Where it stands")
        out.append(Self.plain(said.isBlank ? state.own() : said))
        if parts.contains(.dates), case let l = ahead(), !l.isEmpty { out.append("## \(Part.dates.title)"); out.append(Self.table(["When", "What", "Source"], l)) }
        if parts.contains(.numbers), case let l = state.numbers.filter(\.sure), !l.isEmpty {
            out.append("## \(Part.numbers.title)"); out.append(Self.table(["What", "Number or name", "Source"], l.map { [FolderWords.label($0), $0.value, source($0)] }))
        }
        if parts.contains(.timeline), case let l = state.timeline.filter(\.sure), !l.isEmpty {
            out.append("## \(Part.timeline.title)")
            out.append(Self.table(["Told on", "What", "Source"], l.reversed().map { e in [day(e.at), what(e) + (e.kind != .step && state.changed(e) != nil ? ". Changed later" : ""), source(e)] }))
        }
        let left = state.timeline.count { !$0.sure } + state.numbers.count { !$0.sure }
        if left > 0 { out.append("*\(left == 1 ? "1 entry is" : "\(left) entries are") left out because \(left == 1 ? "it has" : "they have") not been checked yet.*") }
        if !sources.isEmpty { out.append("## Sources"); out.append(Self.table(["No.", "Mail or paper"], sources.enumerated().map { ["\($0 + 1)", from($1)] })) }
        if parts.contains(.mails) {
            out.append("## \(Part.mails.title)")
            for m in state.inside.sorted(by: { $0.at < $1.at }) {
                out.append("### \(number[m.id] ?? 0). \(Self.plain(m.subject.isBlank ? "No subject" : m.subject))")
                out.append("*\(Self.plain(String(from(m).prefix { $0 != ":" })))*")
                out.append(Self.plain(m.text.isBlank ? "This mail has no text." : m.text))
            }
        }
        // A paper that is only words, such as the card of a bill.
        for (n, p) in chosen where p.file == nil && !p.text.isBlank { out.append("### \(n). \(Self.plain(p.subject))"); out.append(Self.plain(p.text)) }
        return "# \(Self.plain(name))\n\n" + out.joined(separator: "\n\n") + "\n"
    }

    /// Words that the Markdown of `DocHtml` shows as they are. It knows no escapes, so a sign that marks something becomes a sign like it.
    static func plain(_ s: String) -> String {
        signs(s).components(separatedBy: "\n").map { l in
            let l = l.trimmingCharacters(in: .whitespaces)
            // What would start a heading, a list, a quote, a table or a block of code.
            return l.first.map { "#>-+=|~_".contains($0) || $0.isNumber } == true ? "\u{200B}" + l : l
        }.joined(separator: "\n")
    }
    private static func signs(_ s: String) -> String { s.replacingOccurrences(of: "*", with: "\u{2217}").replacingOccurrences(of: "`", with: "\u{2018}") }
    private static func table(_ head: [String], _ rows: [[String]]) -> String {
        func row(_ l: [String]) -> String { "| " + l.map { signs($0).replacingOccurrences(of: "\n", with: " ").replacingOccurrences(of: "|", with: "\\|") }.joined(separator: " | ") + " |" }
        return ([row(head), "|" + head.map { _ in " --- |" }.joined()] + rows.map(row)).joined(separator: "\n")
    }
}
