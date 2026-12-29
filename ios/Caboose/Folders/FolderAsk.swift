import Foundation

/// One folder with all it holds, for a question about it.
struct FolderWhole {
    let folder: Folder, state: FolderState, entries: [FolderEntry]
    /// `FolderState.unknownBills`, made once for all its lines.
    let unknown: Set<Int>
    /// `FolderState.heldAccounts`, the same.
    let held: Set<Int>
    init(_ f: Folder, zone: TimeZone = .current) {
        folder = f
        let visible = FolderPapers.counted(f.mails, f.entries)
        entries = visible
        state = FolderState(f.mails, visible, zone: zone, cancels: f.told.cancels, owed: f.told.owed)
        unknown = state.unknownBills
        held = state.heldAccounts
    }
    /// The places that the person plans to go to, which are no bookings and not among `entries`.
    var planned: [PlannedStop] { TripStops.planned(state.dayTrip, folder.entries) }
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
        let byLabel = all.filter { label($0).lowercased() == key.lowercased() }
        if !byLabel.isEmpty { return byLabel }
        let same = all.filter { $0.folder.shown.lowercased() == key.lowercased() || $0.folder.name.lowercased() == key.lowercased() }
        if !same.isEmpty { return same }
        let number = plain(key)
        guard number.count >= 4, number.contains(where: \.isNumber) else { return [] }
        return all.filter { w in !w.folder.isHealth && (w.state.numbers.contains { $0.kind == .number && $0.sure && plain($0.value) == number } || w.state.inside.contains { plain($0.number) == number }) }
    }

    private static func on(_ d: Date, _ w: FolderWhole) -> String { w.state.day(d).long }
    static func fence(_ id: String, from: String, _ subject: String, _ body: String, date: String = "") -> String { MailText.wrap(id: id, from: from, subject: subject, date: date, body: body) }

    /// The name with what tells two folders apart: open or closed, and the day of the last mail. The tool takes this label.
    static func label(_ w: FolderWhole) -> String {
        if w.folder.isPeople { return MailText.header(w.folder.shown) + ", people the user wrote about" + (w.folder.state == .closed ? " (closed)" : "") }
        let numbers = w.state.numbers.filter { $0.kind == .number && $0.sure && !w.held.contains($0.id) }.prefix(3).map { MailText.header($0.value) }.joined(separator: ", ")
        let day = w.state.inside.map(\.at).max().map { on($0, w) }
        var out = MailText.header(w.folder.shown)
        if w.state.inside.contains(where: { !$0.own }) { out += ", with \(MailText.header(w.state.they))" }
        if !numbers.isEmpty { out += ", \(numbers)" }
        out += w.folder.state == .closed ? " (closed)" : " (open)"
        return out + (day.map { ", last mail \($0)" } ?? ", no mail")
    }
    /// The names of `l`, for the model to choose from or to ask the person about.
    static func names(_ l: [FolderWhole]) -> String {
        let rows = l.prefix(listed).map { label($0) }
        return fence("folders", from: "The user's folders", "Their names", rows.joined(separator: "\n") + (l.count > listed ? "\nand \(l.count - listed) more" : ""))
    }
    /// A fence id that never collides: the model picks a folder by its name or label, never by this key.
    static func tag(_ w: FolderWhole) -> String { "folder-\(w.folder.code)" }

    static func source(_ w: FolderWhole, _ e: FolderEntry) -> String {
        if e.added || e.said { return SourceLabel.edit(e.at, zone: w.state.zone) }
        if e.posted { return "letter on paper, \(on(e.at, w))" }
        if let m = w.state.mail(e) { return SourceLabel.of(m, zone: w.state.zone) }
        return "an unknown sender, \(on(e.at, w))"
    }

    /// The merged terms of `w`, checked against their papers.
    static func terms(_ w: FolderWhole) -> AgreementTerms.Result { AgreementTerms.of(w.entries, mails: w.folder.mails, zone: w.state.zone, told: w.folder.told.cancels) }

    static func plannedLines(_ w: FolderWhole) -> [String] {
        w.planned.map { s in
            let place = MailText.header([s.name, s.address].filter { !$0.isEmpty }.joined(separator: ", "))
            return "- planned by the user, not booked: \(s.day.full), \(s.about == nil ? "no time" : "about \(s.mark.about)"): \(place) [e\(s.id)]"
        }
    }

    static func termCardLines(_ w: FolderWhole) -> [String] {
        let res = terms(w)
        var out: [String] = []
        for a in res.agreements {
            if !a.effective.isEmpty {
                let facts = a.effective.map { "\($0.fact.plainLabel): \($0.fact.summary) [\($0.source.name), \($0.source.date)]" }.joined(separator: "; ")
                out.append("Terms: \(facts)" + (a.cancelled ? " (cancelled)" : ""))
            }
            for c in a.conflicts { out.append("Compare \(c.first.fact.plainLabel): \(c.first.fact.summary) vs \(c.second.fact.summary) [\(c.first.source.name), \(c.first.source.date); \(c.second.source.name), \(c.second.source.date)]") }
            for line in a.asks { out.append("Asks: \(line.fact.plainLabel): \(line.fact.summary) [\(line.source.name), \(line.source.date)]") }
            if !a.termsLink.isEmpty { out.append("More rules on \(SourceLabel.host(a.termsLink))") }
            if !a.failedReads.isEmpty { out.append("Failed reads: " + a.failedReads.map { "\($0.name), \($0.date): \($0.reason)" }.joined(separator: "; ")) }
            if !a.sources.isEmpty { out.append("Checked sources: " + a.sources.map { "\($0.name), \($0.date)" }.joined(separator: "; ")) }
        }
        for line in res.unlinked { out.append("Unlinked term: \(line.fact.plainLabel): \(line.fact.summary) [\(line.source.name), \(line.source.date)]") }
        return out
    }

    private static func termPageLines(_ w: FolderWhole) -> [String] {
        let res = terms(w)
        var out: [String] = []
        for a in res.agreements {
            if !a.effective.isEmpty { out.append("- terms \(a.kind)" + (a.cancelled ? " (cancelled)" : "") + ":") }
            for line in a.effective {
                let f = line.fact
                var text = "  \(f.plainLabel): \(f.summary) [\(line.source.name), \(line.source.date)]"
                if !line.before.isEmpty { text += " Before: " + line.before.map(\.fact.summary).joined(separator: ", ") + "." }
                if !f.quote.isEmpty { text += " Quote: \"\(MailText.header(f.quote))\"" }
                out.append(text)
            }
            for c in a.conflicts { out.append("  Compare \(c.first.fact.plainLabel): \(c.first.fact.summary) [\(c.first.source.name), \(c.first.source.date)] vs \(c.second.fact.summary) [\(c.second.source.name), \(c.second.source.date)]. Quotes: \"\(MailText.header(c.first.fact.quote))\" and \"\(MailText.header(c.second.fact.quote))\"") }
            for line in a.asks { out.append("  Asks: \(line.fact.plainLabel): \(line.fact.summary) [\(line.source.name), \(line.source.date)]") }
            for line in a.removed { out.append("  Removed: \(line.fact.plainLabel): \(line.fact.summary) [\(line.source.name), \(line.source.date)]") }
            if !a.termsLink.isEmpty { out.append("  More rules on \(SourceLabel.host(a.termsLink)), not read") }
            if !a.failedReads.isEmpty { out.append("  Failed reads: " + a.failedReads.map { "\($0.name), \($0.date): \($0.reason)" }.joined(separator: "; ")) }
            if !a.sources.isEmpty { out.append("  Checked sources: " + a.sources.map { "\($0.name), \($0.date)" }.joined(separator: "; ")) }
        }
        for line in res.unlinked { out.append("  Unlinked term: \(line.fact.plainLabel): \(line.fact.summary) [\(line.source.name), \(line.source.date)]") }
        return out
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
    /// Where a car goes back when that is another branch.
    private static func back(_ l: Leg) -> String {
        let b = l.branch(true)
        guard l.type == Leg.car, b != l.from else { return "" }
        return "returned at " + [b.shown, b.address, b.phone].reduce(into: [String]()) { if !$1.isEmpty, !$0.contains($1) { $0.append($1) } }.joined(separator: ", ")
    }
    static func line(_ w: FolderWhole, _ given: FolderEntry, quotes: Bool) -> String {
        let e = w.state.whole(given)
        let value = FolderState.shown(e)
        var out = "- \(kind(e)): \(MailText.header(e.words))"
        if !value.isEmpty { out += (e.words.isEmpty ? "" : ": ") + MailText.header(value) }
        if let l = Leg.of(e) {
            let who = l.people.map { "\($0.name) \($0.seat)".trimmingCharacters(in: .whitespaces) }.joined(separator: "; ")
            for x in [l.from.address, l.from.phone, back(l), who] where !x.isEmpty { out += ", " + MailText.header(x) }
        }
        if let d = FolderCheck.date(e.due) { out += ", by \(d.full)" }
        if FolderBill.of(e).map(BillSide.asks) == true { out += " (nobody knows whether the person sent this invoice or has to pay it: not open, not late)" }
        else if e.kind == .step, w.unknown.contains(e.id) { out += " (nobody knows whether it is paid: not open, not late)" }
        out += " [\(source(w, e))] [e\(e.id)]"
        if e.mine, !e.said || !(e.was ?? "").isEmpty { out += " CORRECTED BY THE USER" }
        if e.kind != .step, let old = w.state.before(e) { out += " Before: \(MailText.header(FolderState.shown(old)))." }
        if !e.sure {
            let why = FolderWords.compare(w.state.from(e), dayless: w.state.dayless(e))
            let mark = switch e.doubt {
            case .new: " NOT CHECKED: anybody can ask for this in a mail."
            case .asks: " UNDECIDED: it speaks against what the user said, and they have not decided."
            default: " NOT CONFIRMED: " + why.prefix(1).lowercased() + why.dropFirst()
            }
            out += mark
        }
        if w.held.contains(e.id) { out += " \(BillsPage.waits)" }
        if quotes, e.kind != .person { out += " Sentence: \"\(MailText.header(e.quote))\"" }
        return out
    }

    private static func speakers(_ papers: [FolderMail], _ all: [FolderMail]) -> [FolderMail] {
        var seen = Set<Int>()
        return papers.map { $0.isPaper ? FolderPapers.speaker($0, all) : $0 }.filter { seen.insert($0.id).inserted }.sorted { $0.at > $1.at }
    }

    /// Lines of the copied mails that have one of `words`, newest mail first. A line that talks to an assistant is left out.
    static func found(_ w: FolderWhole, _ words: [String], room: Int) -> String {
        let said = words.map { $0.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() }.filter { $0.count > 1 }
        // Short words stand in every line.
        let long = said.filter { $0.count > 3 || $0.contains(where: \.isNumber) }, want = long.isEmpty ? said : long
        guard !want.isEmpty else { return "" }
        var out: [String] = [], left = room
        for m in speakers(w.state.inside + w.state.papers, w.state.mails) {
            guard !m.isPaper || PhotoLook.usesWords(m.photoKind) else { continue }
            let hits = FolderRead.fresh(m.text).components(separatedBy: "\n").filter { l in !l.isBlank && want.contains { l.lowercased().contains($0) } && !MailText.suspicious(l) }
            guard !hits.isEmpty else { continue }
            let body = hits.prefix(lines).map { String($0.trimmingCharacters(in: .whitespaces).prefix(400)) }.joined(separator: "\n")
            let from = m.own ? "the user" : m.added ? "a paper of the user" : SourceLabel.name(m)
            let s = fence("\(tag(w))-\(m.id)", from: from, m.isPaper ? "Paper \(m.subject)" : m.subject, body, date: on(m.at, w))
            if s.count > left || out.count == mails { break }
            out.append(s); left -= s.count + 1
        }
        return out.joined(separator: "\n")
    }

    static let stands = "Where it stands: ", more = "\n[The folder has more bookings]"
    /// Where it stands, and the next step.
    static func top(_ w: FolderWhole) -> [String] {
        let s = w.state
        var top: [String] = []
        if s.timeline.contains(where: \.current) { top.append(stands + MailText.header(FolderBill.line(boxes: w.folder.boxIds, said: w.folder.said, s, today: Day(.now, s.zone)) ?? (w.folder.said.isBlank ? s.own() : w.folder.said))) }
        if let n = s.next {
            let by = n.by.map { ", by \($0.full)" } ?? "", from = n.entry.map { " [\(source(w, $0))]" } ?? ""
            top.append("Whose turn: the \(n.yours ? "user's" : "others'"). \(MailText.header(n.words))\(by), since \(n.since.full)\(from)")
        }
        return top
    }
    private static let cut = "\n[Older entries are left out]"
    /// What the folder holds, in at most `room` characters. The newest and what holds now come first, so a small window loses the oldest.
    static func page(_ w: FolderWhole, room: Int, /** Whom to look for, in Your people. */ search: String = "", /** What the chat reads of `PrivateNotes`. */ privates: [String] = []) -> String {
        if w.folder.isPeople { return people(w, room: room, asked: search, privates: privates) }
        let s = w.state, top = Self.top(w) + HealthFacts.lines(w, room: room * 2 / 3), termLines = termPageLines(w)
        let unbooked = TripTickets.missing(terms(w), s).map { "Not booked yet: \(TripTickets.line($0))" } + plannedLines(w)
        let list = s.numbers + s.asks + s.timeline.filter { $0.replaced == nil || !$0.sure }
        let old = s.timeline.filter { $0.replaced != nil && $0.sure && $0.kind != .step && s.changed($0) != nil }
        let mailLines = (s.inside + s.papers).sorted { $0.at < $1.at }.map { "m\($0.id): \(MailText.header($0.subject))" }
        func body(_ l: some Sequence<String>, _ o: [String] = [], _ t: [String] = termLines) -> String {
            let l = Array(l), ms = mailLines.isEmpty ? [] : ["Mails: " + mailLines.joined(separator: "; ")]
            return (top + (t.isEmpty ? [] : ["Terms:"]) + t + unbooked + (l.isEmpty ? [] : ["Entries:"]) + l + (o.isEmpty ? [] : ["No longer so:"]) + o + ms).joined(separator: "\n")
        }
        func fenced(_ b: String) -> String { fence(tag(w), from: "The folder of the user, made from mails", w.folder.shown, b) }
        let frame = fenced("").count
        func fits(_ b: String) -> Bool { b.count + frame <= room }
        let whole = body(list.map { line(w, $0, quotes: true) }, old.map { line(w, $0, quotes: false) })
        // What the papers say is among the entries. Their names are for a question about a paper itself; what a picture seems to show
        // is only what the look said, never a fact of the folder. One speaker row per paper is told.
        let papers = speakers(s.papers, s.mails), named = papers.isEmpty ? "" : "\nPapers: " + papers.prefix(listed).map { p in
            let shown = p.shows.isBlank ? "" : ", what the picture seems to show (not a fact of the folder): \"\(MailText.header(p.shows))\""
            return "\(MailText.header(p.subject)), \(on(p.at, w))\(shown)"
        }.joined(separator: "; ") + (papers.count > listed ? " and \(papers.count - listed) more" : "")
        if fits(whole + named) { return fenced(whole + named) }
        if fits(whole) { return fenced(whole) }
        let bare = list.map { line(w, $0, quotes: false) }
        if case let b = body(bare), fits(b) { return fenced(b) }
        var n = bare.count
        while n > 0, !fits(body(bare.prefix(n)) + cut) { n -= 1 }
        let withTerms = body(bare.prefix(n), [], termLines)
        if fits(withTerms + cut) { return fenced(withTerms + cut) }
        var t = termLines.count
        while t > 0, !fits(body(bare.prefix(n), [], Array(termLines.prefix(t))) + cut) { t -= 1 }
        return fenced(body(bare.prefix(n), [], Array(termLines.prefix(t))) + cut)
    }

    /// What the app knows about the folder besides its entries. `news`: how the look for new mails just now went.
    static func about(_ w: FolderWhole, news: String, checked: String) -> String {
        let n = w.state.waiting.count
        return [
            w.folder.state == .closed && !w.folder.isPeople ? "The folder is closed, so it looks for no new mails." : "", w.folder.checked.timeIntervalSince1970 > 0 && !w.folder.isPeople ? "\(checked)." : "", news,
            n == 0 ? "" : n == 1 ? "1 mail waits until the user says whether it belongs. It is not in here." : "\(n) mails wait until the user says whether they belong. They are not in here.",
        ].filter { !$0.isEmpty }.joined(separator: " ")
    }
}

/// Whether a message is about a folder whose name stands in it, and whether a mail of today matters to it. Both are asked of the decision model
/// together with the questions of `Sensor`: "Lisbon" may be the trip, a vase, a street or a friend. See "Which folder is meant" in
/// docs/architecture/folders.md for how it was measured. The words and the limits are those of the Android app.
enum FolderMeant {
    private static let most = 3
    /// Low, as a wrong no costs the card and a wrong yes only some lines: of 120 tries that meant it 119 came above.
    static let aboutAt = 0.25
    /// Of the tried ones all that needed a new mail came above.
    static let newsAt = 0.25

    /// What the decision model said. Nil where it was not asked or gave no answer.
    struct Said: Equatable { var about: Bool? = nil, news: Bool? = nil }
    /// What is asked about the folder `id`: whether it is meant, when only its name says so, and whether a mail of today matters. `what`: its name, kind and days.
    struct Ask { let id: UUID, what: String, about: Bool, news: Bool, file: Bool }

    /// The kind of `w` and its days, for the two questions.
    static func what(_ w: FolderWhole) -> String {
        "\"\(MailText.header(w.folder.shown))\", with " + kind(w)
    }
    private static func kind(_ w: FolderWhole) -> String {
        if w.folder.isPeople { return "their notes about people they know" }
        if w.folder.isBills { return "their bills" }
        let isTrip = w.folder.kindName == Folder.tripKind
        let stops = w.state.journey(trip: isTrip, not: w.folder.trip.not)?.stops ?? []
        if let first = stops.map(\.day).min(), let last = stops.map({ $0.endDay ?? $0.day }).max() { return "the mails about a trip of theirs from \(first.long) to \(last.long)" }
        if isTrip { return "the mails about a trip of theirs" }
        return "the mails about a matter of theirs" + (w.state.inside.map(\.at).max().map { ", last mail on \(w.state.day($0).long)" } ?? "")
    }

    /// What to ask about `text`, the typed words alone: what only a file says is not judged. `own`: the chat was begun about it. `due`: new mails
    /// would be looked for now. `file`: the message has a picture or file of its own. Your health is meant by its name and by its own question.
    static func asks(_ text: String, _ all: [FolderWhole], own: UUID?, file: Bool, due: (Folder) -> Bool) -> [Ask] {
        let t = String(text.prefix(Sensor.reads)), named = FolderAsk.meant(t, all).filter(\.value)
        let there = all.filter { $0.folder.id == own } + all.filter { $0.folder.id != own && named[$0.folder.id] != nil && !$0.folder.isHealth }
        return there.prefix(most).map { w in Ask(id: w.folder.id, what: what(w), about: w.folder.id != own && !FolderAsk.numbered(w, t), news: due(w.folder), file: file) }.filter { $0.about || $0.news }
    }

    private static func about(_ id: UUID) -> String { "folder:\(id.uuidString)" }
    private static func news(_ id: UUID) -> String { "folder_news:\(id.uuidString)" }
    static func questions(_ l: [Ask]) -> [Question] {
        l.flatMap { a -> [Question] in
            let file = a.file ? " The message came with a picture or file of its own." : ""
            return (a.about ? [Question(name: about(a.id), words: "The user keeps a folder named \(a.what). Can the message be about this matter of the user, such as their own bookings, times, costs or news of it? Something else that only has the same word in its name is not this matter.\(file)")] : [])
                + (a.news ? [Question(name: news(a.id), words: "The user keeps a folder named \(a.what). Does the user ask here for a time, a booking, a price, a reply or news of this matter, which a new mail could have changed?\(file)")] : [])
        }
    }
    static func said(_ answers: Scored, _ l: [Ask]) -> [UUID: Said] {
        Dictionary(uniqueKeysWithValues: l.map { ($0.id, Said(about: answers.chance(about($0.id)).map { $0 >= aboutAt }, news: answers.chance(news($0.id)).map { $0 >= newsAt })) }).filter { $0.value != Said() }
    }
}
