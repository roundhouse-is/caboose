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
    /// True when `e` counts in a folder with `mails`. A person's entry always counts; a picture's entry follows `PhotoLook.keeps` for its speaker row.
    static func counted(_ e: FolderEntry, _ mails: [FolderMail]) -> Bool {
        if e.said || e.added || e.posted || e.mail <= 0 { return true }
        guard let m = mails.first(where: { $0.id == e.mail }), m.isPaper else { return true }
        return PhotoLook.keeps(speaker(m, mails).photoKind, e)
    }
    static func counted(_ mails: [FolderMail], _ entries: [FolderEntry]) -> [FolderEntry] { entries.filter { counted($0, mails) } }
    struct Hand { let rows: [FolderMail], handed: [Int: Int] }
    static func handOff(_ before: [FolderMail], _ after: [FolderMail]) -> Hand {
        var rows = after, handed: [Int: Int] = [:]
        let nowById = Dictionary(uniqueKeysWithValues: after.map { ($0.id, $0) }), beforeById = Dictionary(uniqueKeysWithValues: before.map { ($0.id, $0) })
        func alive(_ m: FolderMail, _ all: [Int: FolderMail]) -> Bool { m.place == .inside && (!m.isPaper || m.part.map { all[$0]?.place == .inside } ?? true) }
        let leaving = before.filter { old in old.isPaper && alive(old, beforeById) && nowById[old.id].map { !alive($0, nowById) } == true }
        for old in leaving {
            guard let at = rows.firstIndex(where: { $0.id == old.id }) else { continue }
            let current = rows[at]
            guard current.file != nil, !(current.text.isBlank && current.photoKind.isEmpty && current.lookedAt == nil) else { continue }
            let live = Dictionary(uniqueKeysWithValues: rows.map { ($0.id, $0) })
            guard let ri = rows.indices.filter({ let r = rows[$0]; return r.isPaper && alive(r, live) && r.file == current.file && r.id != current.id }).min(by: { rows[$0].id < rows[$1].id }) else { continue }
            var x = rows[ri]
            x.text = current.text; x.reader = current.reader; x.title = current.title; x.photoKind = current.photoKind; x.shows = current.shows; x.lookedAt = current.lookedAt; x.photoBy = current.photoBy
            let filed = [x.filed, current.filed].compactMap(\.self).max()
            let unread = !current.text.isBlank && current.readAt == nil
            let readAt: Date? = unread ? nil : [x.readAt, current.readAt].compactMap(\.self).max()
            x.filed = filed; x.readAt = readAt; x.read = !unread && (x.read || current.read || readAt != nil)
            x.termsAt = [x.termsAt, current.termsAt].filter { $0.timeIntervalSince1970 > 0 }.max() ?? filed ?? .distantPast
            x.termsWhy = current.termsAt >= x.termsAt ? current.termsWhy : x.termsWhy
            rows[ri] = x
            var gone = current
            gone.text = ""; gone.reader = nil; gone.title = nil; gone.photoKind = ""; gone.shows = ""; gone.lookedAt = nil; gone.photoBy = ""
            rows[at] = gone; handed[current.id] = x.id
        }
        return Hand(rows: rows, handed: handed)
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
    /// the person found in a drawer, a day that has passed is history and asks for nothing.
    static func fit(_ p: FolderMail, _ l: [FolderEntry], _ mails: [FolderMail], _ all: [FolderEntry], zone: TimeZone) -> [FolderEntry] {
        if p.added {
            let day = Day(p.at, zone)
            func past(_ e: FolderEntry) -> Bool { (e.kind == .step ? FolderCheck.date(e.due) : e.kind == .deadline ? FolderCheck.date(e.value) : nil).map { $0 < day } ?? false }
            return l.map { e in
                guard past(e) else { return e }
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
        case .step: return a.yours == b.yours && a.due == b.due && (!a.due.isEmpty || a.label == b.label)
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
