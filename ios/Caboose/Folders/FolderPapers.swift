import Foundation

/// How a paper came into a folder. The names are those of Android, so a backup means the same on both.
/// `document` is one of the app's own documents or files in Library, kept as its words. The raw values are those of Android, for a backup.
nonisolated enum FolderPaper: String, Codable, Sendable { case mail, camera, shared, bill, document = "doc" }

/// A paper as it lies on the phone: `name` in the folder of `FolderFiles`, what it is by its first bytes, and its bytes.
nonisolated struct PaperFile: Codable, Equatable, Sendable {
    static let pdf = "application/pdf", pass = "application/vnd.apple.pkpass"
    var name: String, kind: String, size: Int
    var end: String { Self.ends[kind] ?? "" }
    static let ends = [pdf: "pdf", pass: "pkpass", "image/png": "png", "image/jpeg": "jpg", "image/webp": "webp"]
}

/// The same paper, from one or more mails: `rows` newest first.
nonisolated struct PaperGroup: Identifiable, Equatable, Sendable {
    let rows: [FolderMail]
    var first: FolderMail { rows[rows.count - 1] }
    var latest: FolderMail { rows[0] }
    var file: PaperFile? { latest.file }
    /// How many mails it came with. Papers that the person put in count as one each.
    var mails: Int { Set(rows.map { $0.part ?? -$0.id }).count }
    /// The row whose words were read, for **What it says**.
    var speaker: FolderMail { FolderPapers.speaker(rows[0], rows) }
    /// The words of the speaker row only when its picture kind lets them count.
    var words: FolderMail? { let s = speaker; return PhotoLook.usesWords(s.photoKind) && !s.text.isBlank ? s : nil }
    var id: Int { latest.id }
}

nonisolated extension FolderMail {
    var isPaper: Bool { paper != nil }
    /// The person put this paper in. Nobody else has it, so it is never fetched again.
    var added: Bool { isPaper && part == nil }
}

/// The papers of a folder, as rows of `FolderMail`. So their words are read, checked and shown like those of a mail, each entry points to the
/// paper it comes from, and **Not this** works the same. The rules are those of Android, see docs/architecture/folders.md. `FolderFiles` has
/// the files.
nonisolated enum FolderPapers {
    static let mostMB = 25, roomMB = 500, perMail = 20
    static let most = mostMB << 20, room = roomMB << 20

    /// The names of the files that came with a mail, as the model is told them. A picture that only makes up the mail's looks is left out.
    static func attached(_ files: [Parsed.Attachment]) -> [String] {
        var seen = Set<String>()
        return Array(files.filter { !$0.inline || $0.size >= FolderFiles.photo }.map { String(MailText.header($0.name).prefix(120)) }.filter { !$0.isBlank && seen.insert($0).inserted }.prefix(perMail))
    }

    /// Two who write must not share a request, and a paper of the person is each time somebody else.
    static func writer(_ m: FolderMail) -> String { m.added ? "paper \(m.id)" : m.sender }

    /// Whether `m` can be read for entries: a mail always, a paper when its words are there and its mail was read, so nothing is noted twice.
    static func ready(_ m: FolderMail, _ all: [FolderMail]) -> Bool {
        guard m.isPaper else { return true }
        return m.filed != nil && !m.text.isBlank && (m.added || all.contains { $0.id == m.part && $0.place == .inside && $0.read })
    }
    /// A paper that is out, or whose mail is.
    static func gone(_ m: FolderMail, _ all: [FolderMail]) -> Bool {
        m.isPaper && (m.place != .inside || m.part.map { p in !all.contains { $0.id == p && $0.place == .inside } } ?? false)
    }

    /// The row of the file `name` of the mail `m`. With a reason it is not on the phone and has nothing to read.
    static func of(_ m: FolderMail, _ name: String, _ file: PaperFile?, _ why: FolderMail.Why?, now: Date) -> FolderMail {
        var p = FolderMail()
        p.sender = m.sender; p.name = m.name; p.subject = name; p.at = m.at; p.own = m.own; p.failed = m.failed; p.newsletter = m.newsletter; p.found = m.found
        p.place = .inside; p.paper = .mail; p.part = m.id; p.file = file; p.why = why
        if why != nil { p.filed = now; p.read = true; p.readAt = now }
        return p
    }
    /// The row for the file `name` of the mail `m` whose bytes the folder holds already as `file`, done for facts.
    static func twin(_ m: FolderMail, _ name: String, _ file: PaperFile, now: Date) -> FolderMail {
        var p = of(m, name, file, nil, now: now)
        p.filed = now; p.read = true; p.readAt = now
        return p
    }
    static func speaker(_ m: FolderMail, _ papers: [FolderMail]) -> FolderMail {
        guard m.isPaper, let file = m.file else { return m }
        let rows = papers.filter { $0.isPaper && $0.file == file && ($0.id == m.id || $0.place == .inside) }.sorted { $0.id < $1.id }
        return rows.first { $0.lookedAt != nil } ?? rows.first { !$0.text.isBlank } ?? m
    }
    /// The words of `m` as they count: none for a thing or unsure picture, otherwise the speaker row's words.
    static func words(_ m: FolderMail, _ mails: [FolderMail]) -> String {
        let p = speaker(m, mails)
        return PhotoLook.usesWords(p.photoKind) ? p.text : ""
    }
    /// True when `e` counts in a folder with `mails`. A person's entry always counts, but for a planned stop, which only the days of a trip show,
    /// see `TripStops`; a picture's entry follows `PhotoLook.keeps` for its speaker row.
    static func counted(_ e: FolderEntry, _ mails: [FolderMail], order: String = "") -> Bool {
        if StopMark.of(e) != nil { return false }
        if e.said || e.added || e.posted || e.mail <= 0 { return true }
        let m = mails.first { $0.id == e.mail }
        // An earlier version kept the name of an article as a parcel number. It stays kept, and counts nowhere.
        if e.kind == .number, e.label == "tracking", !ParcelNumber.good(e.value, text: m?.text ?? "", order: order) { return false }
        // Only a receipt or the person says that something is there.
        if e.kind == .stage, e.value == "received", m?.isPaper == false { return false }
        guard let m, m.isPaper else { return true }
        return PhotoLook.keeps(speaker(m, mails).photoKind, e)
    }
    static func counted(_ mails: [FolderMail], _ entries: [FolderEntry]) -> [FolderEntry] {
        // `order` is the order number of the same digits as a parcel number, when the folder holds one.
        let orders = Dictionary(entries.filter { $0.kind == .number && $0.label == "order" }.map { (ParcelNumber.flat($0.value), $0.value) }, uniquingKeysWith: { a, _ in a })
        return entries.filter { counted($0, mails, order: $0.kind == .number && $0.label == "tracking" ? orders[ParcelNumber.flat($0.value)] ?? "" : "") }
    }
    /// Rows after words went from one to another. `handed` says from which to which.
    struct Hand { let rows: [FolderMail], handed: [Int: Int] }
    private static func byId(_ rows: [FolderMail]) -> [Int: FolderMail] { Dictionary(rows.map { ($0.id, $0) }) { a, _ in a } }
    /// True when `m` is in the folder, with the mail that it came with.
    private static func here(_ m: FolderMail, _ rows: [Int: FolderMail]) -> Bool { m.place == .inside && (m.part.map { rows[$0]?.place == .inside } ?? true) }
    /// True when `m` has what the reading of its file gave.
    private static func told(_ m: FolderMail) -> Bool { !m.text.isBlank || !m.photoKind.isEmpty || m.lookedAt != nil }
    /// True when the file of `m` is still to be read for words.
    private static func wordless(_ m: FolderMail) -> Bool { !told(m) && m.filed == nil }
    /// `m` as a copy: done, and without words.
    private static func emptied(_ m: FolderMail, filed: Date?) -> FolderMail {
        var o = m
        o.text = ""; o.reader = nil; o.title = nil; o.photoKind = ""; o.shows = ""; o.lookedAt = nil; o.photoBy = ""
        o.filed = filed ?? .distantPast; o.read = true; o.readAt = o.readAt ?? o.filed
        return o
    }
    private static func carried(_ to: FolderMail, from: FolderMail) -> FolderMail {
        var o = to
        o.text = from.text; o.reader = from.reader; o.title = from.title; o.photoKind = from.photoKind; o.shows = from.shows; o.lookedAt = from.lookedAt; o.photoBy = from.photoBy
        o.filed = [to.filed, from.filed].compactMap(\.self).max(); o.read = from.read; o.readAt = from.read ? [to.readAt, from.readAt].compactMap(\.self).max() : nil
        o.termsAt = from.termsAt; o.termsWhy = from.termsWhy; o.hintAt = from.hintAt; o.codes = from.codes ?? to.codes
        return o
    }

    /// Of the `rows` of one file, one that is in the folder has the words and the marks of what was read, whatever way the others went. When
    /// only rows that are out have them, they go to the first that is in, and the row that gave them up is a copy.
    static func handOff(_ rows: [FolderMail]) -> Hand {
        var all = byId(rows), handed: [Int: Int] = [:]
        for g in rows.filter({ $0.isPaper && $0.file != nil }).grouped(by: { $0.file?.name ?? "" }) {
            let l = g.all.sorted { $0.id < $1.id }, inside = l.filter { here($0, all) }, out = l.filter { !here($0, all) }
            guard let to = inside.first, !inside.contains(where: { told($0) || wordless($0) }) else { continue }
            guard let from = out.first(where: { $0.lookedAt != nil }) ?? out.first(where: told) ?? out.first(where: wordless) else { continue }
            if told(from) { all[to.id] = carried(to, from: from); all[from.id] = emptied(from, filed: from.filed) } else {
                var unread = to
                unread.filed = nil; unread.read = false; unread.readAt = nil
                all[to.id] = unread; all[from.id] = emptied(from, filed: to.filed)
            }
            handed[from.id] = to.id
        }
        return Hand(rows: rows.map { all[$0.id] ?? $0 }, handed: handed)
    }

    /// The rows that **Undo** writes to put `old` back into a folder that is `now`. Where a paper is and whose word that is comes back as it
    /// was. What was read since stays read, so nothing is read twice and no better words are lost.
    static func putBack(_ now: [FolderMail], _ old: [FolderMail]) -> Hand {
        let all = byId(now), back = byId(old)
        var out: [FolderMail] = [], handed: [Int: Int] = [:]
        for o in old {
            guard o.isPaper, let cur = all[o.id] else { out.append(o); continue }
            let rows = cur.file == nil ? [cur] : now.filter { $0.isPaper && $0.file == cur.file }.sorted { $0.id < $1.id }
            guard let has = told(cur) ? cur : rows.first(where: { told($0) && here($0, all) }) ?? rows.first(where: told) else { out.append(o); continue }
            let another = rows.contains { r in r.id != o.id && back[r.id].map(told) == true }
            if told(o) || has.id == o.id && !another { out.append(since(o, has)) }
            else if wordless(o) { out.append(emptied(o, filed: has.filed)) }
            else { out.append(o) }
            if told(o), has.id != o.id {
                handed[has.id] = o.id
                if back[has.id] == nil { out.append(emptied(has, filed: has.filed)) }
            }
        }
        return Hand(rows: out, handed: handed)
    }
    private static func since(_ o: FolderMail, _ has: FolderMail) -> FolderMail {
        var row = o
        if o.why == .reading { row.why = has.id == o.id ? has.why : nil }
        if o.text == has.text, o.photoKind == has.photoKind, o.termsAt == has.termsAt, o.read == has.read { return row }
        row.filed = nil; row.readAt = nil
        return carried(row, from: has)
    }

    /// The row `m` of a file whose words another of the `rows` has, with those words and done, for a folder of its own. Any other row as it is.
    static func worded(_ m: FolderMail, _ rows: [FolderMail], now: Date) -> FolderMail {
        guard m.isPaper, m.file != nil, !told(m), !wordless(m) else { return m }
        let has = speaker(m, rows)
        guard has.id != m.id, told(has) else { return m }
        var o = carried(m, from: has)
        o.read = true; o.readAt = [m.readAt, has.readAt].compactMap(\.self).max() ?? now
        return o
    }

    /// The row for which the facts count that were read from the words of `m`: itself, the row that has these words now, or nil when they were
    /// read already or are no longer its words.
    static func reader(_ m: FolderMail, _ rows: [FolderMail]) -> FolderMail? {
        guard let cur = rows.first(where: { $0.id == m.id }) else { return nil }
        guard m.isPaper else { return cur }
        if cur.text == m.text { return cur.read ? nil : cur }
        guard let file = cur.file else { return nil }
        let all = byId(rows)
        return rows.first { $0.isPaper && $0.file == file && $0.id != cur.id && here($0, all) && $0.text == m.text && !$0.read }
    }

    /// The facts of a paper stand on the row that has its words, see `handOff`. One that both rows have stays once, with what the person made of
    /// it. Nil when nothing has to change.
    static func facts(_ entries: [FolderEntry], _ rows: [FolderMail]) -> [FolderEntry]? {
        let all = byId(rows)
        var homes: [Int: Int?] = [:], moved: [Int: Int] = [:], dropped = Set<Int>()
        func home(_ id: Int) -> Int? {
            if let known = homes[id] { return known }
            var to: Int?
            if let m = all[id], m.isPaper, let file = m.file, !(told(m) && here(m, all)) {
                to = rows.filter { $0.isPaper && $0.file == file && $0.id != id && told($0) && here($0, all) }.map(\.id).min()
            }
            homes[id] = .some(to)
            return to
        }
        func heard(_ e: FolderEntry) -> FolderEntry {
            guard let was = e.was, !was.isEmpty else { return e }
            var o = e
            if e.value.isEmpty { o.words = was } else { o.value = was }
            return o
        }
        for e in entries where !e.said && e.mail > 0 {
            guard let to = home(e.mail) else { continue }
            let twin = entries.first { !$0.said && $0.mail == to && !dropped.contains($0.id) && $0.label == e.label && (!e.value.isEmpty || $0.quote == e.quote) && same(heard($0), heard(e)) }
            if let twin {
                if twin.fix != nil || twin.confirmed || e.fix == nil && !e.confirmed { dropped.insert(e.id); continue }
                dropped.insert(twin.id)
            }
            moved[e.id] = to
        }
        if moved.isEmpty, dropped.isEmpty { return nil }
        return entries.filter { !dropped.contains($0.id) }.map { e in var e = e; if let to = moved[e.id] { e.mail = to }; return e }
    }

    /// `papers` with the same file once: the same file on the phone, or for files kept before they were shared, the same name, kind and size.
    /// The order of the newest row stays.
    static func groups(_ papers: [FolderMail]) -> [PaperGroup] {
        let l = papers.sorted { ($0.at, $0.id) > ($1.at, $1.id) }
        var named: [String: String] = [:]
        for p in l { if let f = p.file, named[f.name] == nil { named[f.name] = "\(f.size) \(f.kind) \(p.subject.lowercased())" } }
        return l.grouped { p in p.file.flatMap { named[$0.name] } ?? "row \(p.id)" }.map { PaperGroup(rows: $0.all) }
    }

    /// True when `a` and `b` are the same name with or without an ending.
    static func sameName(_ a: String, _ b: String) -> Bool {
        func stem(_ s: String) -> String { (s.contains(".") ? String(s[..<s.lastIndex(of: ".")!]) : s).trimmingCharacters(in: .whitespaces) }
        return a.trimmingCharacters(in: .whitespaces).lowercased() == b.trimmingCharacters(in: .whitespaces).lowercased() || stem(a).lowercased() == stem(b).lowercased()
    }

    /// The title the reading gave the paper `m`, or nil when it has none or only repeats its raw file name. A picture's look decides first.
    static func title(_ m: FolderMail) -> String? {
        switch m.photoKind {
        case PhotoLook.thing, PhotoLook.unsure:
            let s = m.shows.trimmingCharacters(in: .whitespacesAndNewlines)
            return s.isEmpty ? "Picture" : s
        case PhotoLook.screen:
            return "Picture of a screen"
        case PhotoLook.label:
            let s = m.shows.trimmingCharacters(in: .whitespacesAndNewlines)
            return s.isEmpty ? "Label" : s
        default:
            let title = (m.title ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            return title.isEmpty || sameName(title, m.subject) ? nil : title
        }
    }

    static func columns(_ m: FolderMail) -> Bool { PhotoLook.columns(m.photoKind) }
    static func terms(_ m: FolderMail) -> Bool { m.photoKind != PhotoLook.label && m.photoKind != PhotoLook.thing && m.photoKind != PhotoLook.unsure }

    /// True when `name` says something: without its ending it has four letters or more, and is not a long run of hexadecimal digits and dashes,
    /// as an id is.
    static func named(_ name: String) -> Bool {
        let stem = (name.contains(".") ? String(name[..<name.lastIndex(of: ".")!]) : name).trimmingCharacters(in: .whitespaces)
        return stem.count(where: \.isLetter) >= 4 && !(stem.count >= 12 && stem.allSatisfy { $0.isHexDigit || $0 == "-" || $0 == "_" })
    }

    /// `m` as it is when a new picture has taken its place, or nil when it is no paper that was read poorly. The person decided, so no rule brings it back.
    static func leaving(_ m: FolderMail) -> FolderMail? {
        guard m.isPaper, m.place == .inside, m.reader == .poor else { return nil }
        var o = m; o.place = .out; o.byPerson = true; return o
    }

    /// The row of a paper that the person puts in. It is their word that it belongs.
    static func added(_ how: FolderPaper, _ name: String, _ file: PaperFile?, now: Date, text: String = "") -> FolderMail {
        var p = FolderMail()
        p.subject = name; p.at = now; p.text = text; p.place = .inside; p.byPerson = true; p.paper = how; p.file = file
        if !text.isEmpty { p.filed = now }
        return p
    }

    /// The words of a document of the app as a paper keeps them: what a person reads, without marks or tags.
    static func words(_ kind: DocKind, _ text: String) -> String { MailText.clean(kind == .markdown ? Markdown.plain(text) : kind.words(text)) }
    /// True when a paper with only these words is in the folder already.
    static func has(words: String, in mails: [FolderMail]) -> Bool { mails.contains { $0.added && $0.place == .inside && $0.file == nil && $0.text == words } }

    /// The entries `l` of the paper `p` as they go into the folder. What its mail or another file of it said already is left out. In a paper that
    /// the person found in a drawer, a day that has passed is history and asks for nothing. In Your bills (`bills`) a bill is still owed after its
    /// day, so it stays the bill that it is, see `FolderBill.isOwed`.
    static func fit(_ p: FolderMail, _ l: [FolderEntry], _ mails: [FolderMail], _ all: [FolderEntry], zone: TimeZone, bills: Bool = false) -> [FolderEntry] {
        if p.added {
            let day = Day(p.at, zone)
            func past(_ e: FolderEntry) -> Bool { (e.kind == .step ? FolderCheck.date(e.due) : e.kind == .deadline ? FolderCheck.date(e.value) : nil).map { $0 < day } ?? false }
            return l.map { e in
                guard past(e), !(bills && FolderBill.of(e).map(FolderBill.isOwed) == true) else { return e }
                var e = e
                e.kind = .event; e.value = ""; e.due = ""; e.yours = false; e.label = ""
                return e
            }
        }
        let with = Set(mails.filter { $0.part == p.part }.map(\.id)).union(p.part.map { [$0] } ?? [])
        let known = all.filter { !$0.said && !$0.posted && with.contains($0.mail) && $0.mail != p.id }
        return l.filter { e in !known.contains { same($0, e) } }
    }
    private static func same(_ a: FolderEntry, _ b: FolderEntry) -> Bool {
        guard a.kind == b.kind else { return false }
        func plain(_ s: String) -> String { s.filter { $0.isLetter || $0.isNumber }.lowercased() }
        switch a.kind {
        case .money: return FolderCheck.amount(a.value).map { FolderCheck.amount(b.value) == $0 } ?? false
        case .step: return a.yours == b.yours && a.due == b.due && (!a.due.isEmpty || a.label == b.label) && FolderBill.sameBill(a, b)
        case .event: return a.words.lowercased() == b.words.lowercased()
        case .appointment:
            // The same start: the day, and the time where both have one.
            guard let d = FolderCheck.date(a.value), d == FolderCheck.date(b.value) else { return false }
            guard let x = FolderCheck.time(a.value), let y = FolderCheck.time(b.value) else { return true }
            return x == y
        default: return plain(a.value) == plain(b.value)
        }
    }

    /// A name for pages from the camera, which have none. `taken` are the names there are.
    static func name(_ day: Day, _ taken: Set<String>) -> String {
        let base = "Scan of \(day.long)"
        guard taken.contains(base) else { return base }
        var n = 2
        while taken.contains("\(base), \(n)") { n += 1 }
        return "\(base), \(n)"
    }
}
